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
@RequestMapping("/api/account/orders")
public class AccountOrderController {

	private final OrderService orders;

	public AccountOrderController(OrderService orders) {
		this.orders = orders;
	}

	@PostMapping("/{accountId}")
	public ResponseEntity<OrderDocument> checkout(
			@PathVariable String accountId,
			@Valid @RequestBody CheckoutRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED).body(orders.checkoutAccount(accountId, request));
	}

	@PostMapping("/{accountId}/{orderId}/payment")
	public OrderDocument pay(
			@PathVariable String accountId,
			@PathVariable String orderId,
			@Valid @RequestBody MockPaymentDetailsRequest request) {
		return orders.payAccountOrder(accountId, orderId, request);
	}

	@GetMapping("/{accountId}")
	public List<OrderDocument> getOrders(@PathVariable String accountId) {
		return orders.getAccountOrders(accountId);
	}
}
