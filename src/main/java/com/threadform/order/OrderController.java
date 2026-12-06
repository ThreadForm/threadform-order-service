package com.threadform.order;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

	private final OrderService orders;

	public OrderController(OrderService orders) {
		this.orders = orders;
	}

	@PostMapping("/{guestId}")
	public ResponseEntity<OrderDocument> checkout(
			@PathVariable String guestId,
			@Valid @RequestBody CheckoutRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED).body(orders.checkoutGuest(guestId, request));
	}

	@PostMapping("/{guestId}/{orderId}/payment")
	public OrderDocument pay(
			@PathVariable String guestId,
			@PathVariable String orderId,
			@Valid @RequestBody MockPaymentDetailsRequest request) {
		return orders.payGuestOrder(guestId, orderId, request);
	}

	@GetMapping("/{guestId}")
	public List<OrderDocument> getOrders(@PathVariable String guestId) {
		return orders.getOrders(guestId);
	}
}
