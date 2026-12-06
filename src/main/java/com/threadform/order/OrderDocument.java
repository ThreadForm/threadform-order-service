package com.threadform.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("orders")
public record OrderDocument(
		@Id String id,
		String guestId,
		List<Item> items,
		BigDecimal total,
		String currency,
		String status,
		String paymentTransactionId,
		String paymentStatus,
		String notificationStatus,
		String cartStatus,
		Instant createdAt) {

	public record Item(
			String productId,
			String name,
			BigDecimal price,
			String currency,
			String imageUrl,
			String size,
			int quantity) {
	}
}
