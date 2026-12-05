package com.threadform.order;

import jakarta.validation.constraints.NotBlank;

public record CheckoutRequest(
		@NotBlank String guestId,
		@NotBlank String checkoutId) {
}
