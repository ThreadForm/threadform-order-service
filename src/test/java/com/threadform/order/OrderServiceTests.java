package com.threadform.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OrderServiceTests {

	private static final String OWNER_ID = "f7fa46b7-e4d6-4e8d-a5a2-63e47d741a25";
	private HttpServer server;
	private AtomicInteger inventoryReservationCalls;
	private AtomicInteger inventoryReleaseCalls;
	private AtomicInteger inventoryCommitCalls;
	private AtomicInteger paymentCalls;
	private AtomicInteger cartClearCalls;
	private AtomicInteger notificationCalls;
	private AtomicReference<String> paymentRequestBody;
	private AtomicReference<String> paymentResponseStatus;

	@BeforeEach
	void startServiceStubs() throws IOException {
		inventoryReservationCalls = new AtomicInteger();
		inventoryReleaseCalls = new AtomicInteger();
		inventoryCommitCalls = new AtomicInteger();
		paymentCalls = new AtomicInteger();
		cartClearCalls = new AtomicInteger();
		notificationCalls = new AtomicInteger();
		paymentRequestBody = new AtomicReference<>();
		paymentResponseStatus = new AtomicReference<>("MOCK_DECLINED");
		server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		server.createContext("/api/cart", exchange -> {
			if ("GET".equals(exchange.getRequestMethod())) {
				respond(
						exchange,
						200,
						"{\"guestId\":\"" + OWNER_ID
								+ "\",\"items\":[{\"id\":\"item-1\",\"productId\":\"product-1\","
								+ "\"name\":\"Shirt\",\"price\":25.00,\"currency\":\"USD\","
								+ "\"imageUrl\":\"https://example.com/shirt.jpg\","
								+ "\"size\":\"M\",\"quantity\":1}]}");
			} else {
				cartClearCalls.incrementAndGet();
				respond(exchange, 204, "");
			}
		});
		server.createContext("/api/inventory/reservations", exchange -> {
			if ("POST".equals(exchange.getRequestMethod())) {
				inventoryReservationCalls.incrementAndGet();
			} else if (exchange.getRequestURI().getPath().endsWith("/release")) {
				inventoryReleaseCalls.incrementAndGet();
			} else {
				inventoryCommitCalls.incrementAndGet();
			}
			respond(exchange, 204, "");
		});
		server.createContext("/api/payments", exchange -> {
			paymentCalls.incrementAndGet();
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			paymentRequestBody.set(body);
			Matcher orderId = Pattern.compile("\"orderId\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
			String responseOrderId = orderId.find() ? orderId.group(1) : "invalid-order";
			respond(
					exchange,
					200,
					"{\"orderId\":\"" + responseOrderId
							+ "\",\"transactionId\":\"mock-transaction\","
							+ "\"status\":\"" + paymentResponseStatus.get() + "\"}");
		});
		server.createContext("/api/notifications", exchange -> {
			notificationCalls.incrementAndGet();
			respond(exchange, 204, "");
		});
		server.start();
	}

	@AfterEach
	void stopServiceStubs() {
		server.stop(0);
	}

	@Test
	void guestOrderHistoryUsesGuestNamespace() {
		OrderRepository orders = mock(OrderRepository.class);
		when(orders.findAllByGuestIdOrderByCreatedAtDesc("guest:" + OWNER_ID)).thenReturn(List.of());
		OrderService service = service(orders);

		assertEquals(List.of(), service.getOrders(OWNER_ID));

		verify(orders).findAllByGuestIdOrderByCreatedAtDesc("guest:" + OWNER_ID);
	}

	@Test
	void accountOrderHistoryUsesAccountNamespace() {
		OrderRepository orders = mock(OrderRepository.class);
		when(orders.findAllByGuestIdOrderByCreatedAtDesc("account:" + OWNER_ID)).thenReturn(List.of());
		OrderService service = service(orders);

		assertEquals(List.of(), service.getAccountOrders(OWNER_ID));

		verify(orders).findAllByGuestIdOrderByCreatedAtDesc("account:" + OWNER_ID);
	}

	@Test
	void checkoutCreatesPendingOrderWithoutChargingOrReservingStock() {
		OrderRepository orders = mock(OrderRepository.class);
		String orderId = UUID.randomUUID().toString();
		when(orders.findById(orderId)).thenReturn(Optional.empty());
		when(orders.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
		OrderService service = service(orders);

		OrderDocument order = service.checkoutGuest(OWNER_ID, new CheckoutRequest(orderId));

		assertEquals("PENDING_PAYMENT", order.status());
		assertEquals("NOT_ATTEMPTED", order.paymentStatus());
		assertEquals(0, inventoryReservationCalls.get());
		assertEquals(0, paymentCalls.get());
	}

	@Test
	void declinedPaymentReleasesInventoryAndSendsOnlyMaskedCardData() {
		OrderRepository orders = mock(OrderRepository.class);
		String orderId = UUID.randomUUID().toString();
		OrderDocument pendingOrder = pendingOrder(orderId);
		when(orders.findById(orderId)).thenReturn(Optional.of(pendingOrder));
		when(orders.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
		OrderService service = service(orders);

		OrderDocument updatedOrder = service.payGuestOrder(OWNER_ID, orderId, paymentDetails(MockPaymentOutcome.DECLINE));

		assertEquals("PENDING_PAYMENT", updatedOrder.status());
		assertEquals("MOCK_DECLINED", updatedOrder.paymentStatus());
		assertEquals("mock-transaction", updatedOrder.paymentTransactionId());
		assertEquals(1, inventoryReservationCalls.get());
		assertEquals(1, inventoryReleaseCalls.get());
		assertEquals(1, paymentCalls.get());
		assertTrue(paymentRequestBody.get().contains("\"mockOutcome\":\"DECLINE\""));
		assertTrue(paymentRequestBody.get().contains("\"lastFour\":\"4242\""));
		assertFalse(paymentRequestBody.get().contains("cardNumber"));
		assertFalse(paymentRequestBody.get().contains("cvv"));
		verify(orders).save(org.mockito.ArgumentMatchers.argThat(order ->
				order.status().equals("PENDING_PAYMENT")
						&& order.paymentStatus().equals("MOCK_DECLINED")
						&& order.paymentTransactionId().equals("mock-transaction")));
	}

	@Test
	void approvedPaymentConfirmsOrderAndCompletesFollowUpWork() {
		paymentResponseStatus.set("MOCK_APPROVED");
		OrderRepository orders = mock(OrderRepository.class);
		String orderId = UUID.randomUUID().toString();
		when(orders.findById(orderId)).thenReturn(Optional.of(pendingOrder(orderId)));
		when(orders.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
		OrderService service = service(orders);

		OrderDocument updatedOrder = service.payGuestOrder(OWNER_ID, orderId, paymentDetails(MockPaymentOutcome.APPROVE));

		assertEquals("CONFIRMED", updatedOrder.status());
		assertEquals("MOCK_APPROVED", updatedOrder.paymentStatus());
		assertEquals(1, inventoryCommitCalls.get());
		assertEquals(1, cartClearCalls.get());
		assertEquals(1, notificationCalls.get());
	}

	private OrderDocument pendingOrder(String orderId) {
		return new OrderDocument(
				orderId,
				"guest:" + OWNER_ID,
				List.of(new OrderDocument.Item(
						"product-1",
						"Shirt",
						new BigDecimal("25.00"),
						"USD",
						"https://example.com/shirt.jpg",
						"M",
						1)),
				new BigDecimal("25.00"),
				"USD",
				"PENDING_PAYMENT",
				null,
				"NOT_ATTEMPTED",
				"PENDING",
				"PENDING",
				Instant.now());
	}

	private MockPaymentDetailsRequest paymentDetails(MockPaymentOutcome outcome) {
		YearMonth expiry = YearMonth.now().plusMonths(3);
		return new MockPaymentDetailsRequest(
				outcome,
				"VISA",
				"4242",
				expiry.getMonthValue(),
				expiry.getYear());
	}

	private OrderService service(OrderRepository orders) {
		String serviceUrl = "http://localhost:" + server.getAddress().getPort();
		return new OrderService(orders, serviceUrl, serviceUrl, serviceUrl, serviceUrl);
	}

	private void respond(HttpExchange exchange, int status, String body) throws IOException {
		byte[] response = body.getBytes(StandardCharsets.UTF_8);
		if (!body.isEmpty()) {
			exchange.getResponseHeaders().set("Content-Type", "application/json");
		}
		exchange.sendResponseHeaders(status, response.length == 0 ? -1 : response.length);
		if (response.length > 0) {
			try (var output = exchange.getResponseBody()) {
				output.write(response);
			}
		}
	}
}
