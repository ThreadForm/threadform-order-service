package com.threadform.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderService {

	private static final Logger logger = LoggerFactory.getLogger(OrderService.class);

	private final OrderRepository orders;
	private final RestClient cartClient;
	private final RestClient inventoryClient;
	private final RestClient paymentClient;
	private final RestClient notificationClient;

	public OrderService(
			OrderRepository orders,
			@Value("${threadform.services.cart-url}") String cartUrl,
			@Value("${threadform.services.inventory-url}") String inventoryUrl,
			@Value("${threadform.services.payment-url}") String paymentUrl,
			@Value("${threadform.services.notification-url}") String notificationUrl) {
		this.orders = orders;
		this.cartClient = RestClient.create(cartUrl);
		this.inventoryClient = RestClient.create(inventoryUrl);
		this.paymentClient = RestClient.create(paymentUrl);
		this.notificationClient = RestClient.create(notificationUrl);
	}

	public OrderDocument checkoutGuest(String guestIdValue, CheckoutRequest request) {
		String guestId = validateUuid(guestIdValue, "Guest ID");
		return checkout(guestStorageId(guestId), guestId, false, request);
	}

	public OrderDocument checkoutAccount(String accountIdValue, CheckoutRequest request) {
		String accountId = validateUuid(accountIdValue, "Account ID");
		return checkout(accountCartId(accountId), accountId, true, request);
	}

	private OrderDocument checkout(
			String orderOwnerId,
			String cartPathId,
			boolean accountCart,
			CheckoutRequest request) {
		String checkoutId = validateUuid(request.checkoutId(), "Checkout ID");
		OrderDocument existing = orders.findById(checkoutId).orElse(null);
		if (existing != null) {
			if (!existing.guestId().equals(orderOwnerId)) {
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found.");
			}
			return existing;
		}

		CartSnapshot cart = getCart(cartPathId, accountCart);
		if (cart == null || cart.items() == null || cart.items().isEmpty()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Your bag is empty.");
		}
		List<OrderDocument.Item> items = cart.items().stream()
				.map(item -> new OrderDocument.Item(
						item.productId(),
						item.name(),
						item.price(),
						item.currency(),
						item.imageUrl(),
						item.size(),
						item.quantity()))
				.toList();
		String currency = items.get(0).currency();
		if (items.stream().anyMatch(item -> !currency.equals(item.currency()))) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A checkout must use one currency.");
		}
		BigDecimal total = items.stream()
				.map(item -> item.price().multiply(BigDecimal.valueOf(item.quantity())))
				.reduce(BigDecimal.ZERO, BigDecimal::add);

		OrderDocument order = new OrderDocument(
				checkoutId,
				orderOwnerId,
				items,
				total,
				currency,
				"PENDING_PAYMENT",
				null,
				"NOT_ATTEMPTED",
				"PENDING",
				"PENDING",
				Instant.now());
		return orders.save(order);
	}

	public OrderDocument payGuestOrder(
			String guestIdValue,
			String orderIdValue,
			MockPaymentDetailsRequest request) {
		String guestId = validateUuid(guestIdValue, "Guest ID");
		return payOrder(guestStorageId(guestId), guestId, false, orderIdValue, request);
	}

	public OrderDocument payAccountOrder(
			String accountIdValue,
			String orderIdValue,
			MockPaymentDetailsRequest request) {
		String accountId = validateUuid(accountIdValue, "Account ID");
		return payOrder(accountCartId(accountId), accountId, true, orderIdValue, request);
	}

	private OrderDocument payOrder(
			String orderOwnerId,
			String cartPathId,
			boolean accountCart,
			String orderIdValue,
			MockPaymentDetailsRequest request) {
		String orderId = validateUuid(orderIdValue, "Order ID");
		OrderDocument order = orders.findById(orderId)
				.filter(candidate -> candidate.guestId().equals(orderOwnerId))
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found."));
		if ("CONFIRMED".equals(order.status()) && "MOCK_APPROVED".equals(order.paymentStatus())) {
			return order;
		}
		if (!"PENDING_PAYMENT".equals(order.status())) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "This order is not awaiting payment.");
		}
		YearMonth expiry = YearMonth.of(request.expiryYear(), request.expiryMonth());
		if (expiry.isBefore(YearMonth.now())) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The mock card has expired.");
		}

		String reservationId = UUID.randomUUID().toString();
		String transactionId = order.paymentTransactionId();
		String paymentStatus = "PENDING";
		boolean reserved = false;
		try {
			inventoryClient.post()
					.uri("/api/inventory/reservations")
					.body(new ReserveInventoryRequest(
							reservationId,
							order.items().stream()
									.map(item -> new InventoryItem(item.productId(), item.quantity()))
									.toList()))
					.retrieve()
					.toBodilessEntity();
			reserved = true;

			PaymentResponse payment = paymentClient.post()
					.uri("/api/payments")
					.body(new PaymentRequest(
							order.id(),
							order.total(),
							order.currency(),
							request.mockOutcome(),
							request.cardBrand(),
							request.lastFour(),
							request.expiryMonth(),
							request.expiryYear()))
					.retrieve()
					.body(PaymentResponse.class);
			if (payment == null
					|| !order.id().equals(payment.orderId())
					|| payment.transactionId() == null
					|| payment.status() == null) {
				releaseReservation(reservationId);
				reserved = false;
				throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Payment service returned an invalid result.");
			}
			transactionId = payment.transactionId();
			paymentStatus = payment.status();
			if ("MOCK_DECLINED".equals(paymentStatus)) {
				releaseReservation(reservationId);
				reserved = false;
				return saveWithStatus(
						order,
						"PENDING_PAYMENT",
						transactionId,
						paymentStatus,
						order.notificationStatus(),
						order.cartStatus());
			}
			if (!"MOCK_APPROVED".equals(paymentStatus)) {
				releaseReservation(reservationId);
				reserved = false;
				throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Payment service returned an unknown status.");
			}

			inventoryClient.put()
					.uri("/api/inventory/reservations/{orderId}/commit", reservationId)
					.retrieve()
					.toBodilessEntity();
			reserved = false;
		}
		catch (RestClientException exception) {
			if (reserved) {
				try {
					releaseReservation(reservationId);
				}
				catch (RestClientException releaseException) {
					logger.error("Could not release inventory for failed order {}", orderId, releaseException);
					saveWithStatus(
							order,
							"COMPENSATION_REQUIRED",
							transactionId,
							paymentStatus,
							order.notificationStatus(),
							order.cartStatus());
					throw new ResponseStatusException(
							HttpStatus.SERVICE_UNAVAILABLE,
							"Checkout failed and inventory release needs attention. Order ID: " + orderId,
							releaseException);
				}
			}
			String orderStatus = "MOCK_APPROVED".equals(paymentStatus)
					? "COMPENSATION_REQUIRED"
					: "PENDING_PAYMENT";
			saveWithStatus(
					order,
					orderStatus,
					transactionId,
					paymentStatus,
					order.notificationStatus(),
					order.cartStatus());
			throw checkoutError(exception);
		}
		catch (ResponseStatusException exception) {
			saveWithStatus(
					order,
					"PENDING_PAYMENT",
					transactionId,
					paymentStatus,
					order.notificationStatus(),
					order.cartStatus());
			throw exception;
		}

		OrderDocument paidOrder = saveWithStatus(
				order,
				"CONFIRMED",
				transactionId,
				paymentStatus,
				order.notificationStatus(),
				order.cartStatus());
		return completeOrder(paidOrder, orderOwnerId, cartPathId, accountCart);
	}

	private OrderDocument completeOrder(
			OrderDocument order,
			String orderOwnerId,
			String cartPathId,
			boolean accountCart) {
		try {
			cartClient.delete()
					.uri(accountCart ? "/api/account/cart/{accountId}" : "/api/cart/{guestId}", cartPathId)
					.retrieve()
					.toBodilessEntity();
			order = saveWithStatus(
					order,
					"CONFIRMED",
					order.paymentTransactionId(),
					order.paymentStatus(),
					"PENDING",
					"CLEARED");
		}
		catch (RestClientException exception) {
			logger.warn("Order {} was confirmed, but its cart could not be cleared.", order.id(), exception);
			order = saveWithStatus(
					order,
					"CONFIRMED",
					order.paymentTransactionId(),
					order.paymentStatus(),
					"PENDING",
					"FAILED");
		}

		try {
			notificationClient.post()
					.uri("/api/notifications")
					.body(new NotificationRequest(order.id(), orderOwnerId))
					.retrieve()
					.toBodilessEntity();
			order = saveWithStatus(
					order,
					"CONFIRMED",
					order.paymentTransactionId(),
					order.paymentStatus(),
					"CREATED",
					order.cartStatus());
		}
		catch (RestClientException exception) {
			logger.warn("Order {} was confirmed, but its notification could not be created.", order.id(), exception);
			order = saveWithStatus(
					order,
					"CONFIRMED",
					order.paymentTransactionId(),
					order.paymentStatus(),
					"FAILED",
					order.cartStatus());
		}
		return order;
	}

	public List<OrderDocument> getOrders(String guestId) {
		String id = validateUuid(guestId, "Guest ID");
		return orders.findAllByGuestIdOrderByCreatedAtDesc(guestStorageId(id));
	}

	public List<OrderDocument> getAccountOrders(String accountIdValue) {
		String accountId = validateUuid(accountIdValue, "Account ID");
		return orders.findAllByGuestIdOrderByCreatedAtDesc(accountCartId(accountId));
	}

	private CartSnapshot getCart(String cartPathId, boolean accountCart) {
		try {
			return cartClient.get()
					.uri(accountCart ? "/api/account/cart/{accountId}" : "/api/cart/{guestId}", cartPathId)
					.retrieve()
					.body(CartSnapshot.class);
		}
		catch (RestClientException exception) {
			throw checkoutError(exception);
		}
	}

	private void releaseReservation(String orderId) {
		inventoryClient.put()
				.uri("/api/inventory/reservations/{orderId}/release", orderId)
				.retrieve()
				.toBodilessEntity();
	}

	private OrderDocument saveWithStatus(
			OrderDocument order,
			String status,
			String transactionId,
			String paymentStatus,
			String notificationStatus,
			String cartStatus) {
		return orders.save(new OrderDocument(
				order.id(),
				order.guestId(),
				order.items(),
				order.total(),
				order.currency(),
				status,
				transactionId,
				paymentStatus,
				notificationStatus,
				cartStatus,
				order.createdAt()));
	}

	private ResponseStatusException checkoutError(RestClientException exception) {
		if (exception instanceof RestClientResponseException responseException) {
			int status = responseException.getStatusCode().value();
			if (status == HttpStatus.CONFLICT.value()) {
				return new ResponseStatusException(
						HttpStatus.CONFLICT,
						"Some items are no longer available. Review your bag and try again.",
						exception);
			}
			if (status == HttpStatus.BAD_REQUEST.value()) {
				return new ResponseStatusException(
						HttpStatus.BAD_REQUEST,
						"Checkout details were rejected by a service.",
						exception);
			}
		}
		if (exception instanceof ResourceAccessException) {
			return new ResponseStatusException(
					HttpStatus.SERVICE_UNAVAILABLE,
					"A checkout service could not be reached. Please try again.",
					exception);
		}
		return new ResponseStatusException(
				HttpStatus.BAD_GATEWAY,
				"A checkout service returned an error. Please try again.",
				exception);
	}

	private String validateUuid(String value, String label) {
		try {
			UUID parsed = UUID.fromString(value);
			if (!parsed.toString().equalsIgnoreCase(value)) {
				throw new IllegalArgumentException();
			}
			return parsed.toString();
		}
		catch (IllegalArgumentException exception) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, label + " must be a UUID.");
		}
	}

	private String accountCartId(String accountId) {
		return "account:" + accountId;
	}

	private String guestStorageId(String guestId) {
		return "guest:" + guestId;
	}

	public record CartSnapshot(String guestId, List<CartItem> items) {
	}

	public record CartItem(
			String id,
			String productId,
			String name,
			BigDecimal price,
			String currency,
			String imageUrl,
			String size,
			int quantity) {
	}

	public record ReserveInventoryRequest(String orderId, List<InventoryItem> items) {
	}

	public record InventoryItem(String productId, int quantity) {
	}

	public record PaymentRequest(
			String orderId,
			BigDecimal amount,
			String currency,
			MockPaymentOutcome mockOutcome,
			String cardBrand,
			String lastFour,
			int expiryMonth,
			int expiryYear) {
	}

	public record PaymentResponse(String orderId, String transactionId, String status) {
	}

	public record NotificationRequest(String orderId, String guestId) {
	}
}
