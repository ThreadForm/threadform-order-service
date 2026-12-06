package com.threadform.order;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record MockPaymentDetailsRequest(
		@NotNull MockPaymentOutcome mockOutcome,
		@NotBlank @Pattern(regexp = "^(VISA|MASTERCARD|AMEX|DISCOVER|OTHER)$") String cardBrand,
		@NotBlank @Pattern(regexp = "^[0-9]{4}$") String lastFour,
		@Min(1) @Max(12) int expiryMonth,
		@Min(2000) @Max(2200) int expiryYear) {
}
