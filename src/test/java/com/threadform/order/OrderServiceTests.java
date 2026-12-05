package com.threadform.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

class OrderServiceTests {

	private static final String OWNER_ID = "f7fa46b7-e4d6-4e8d-a5a2-63e47d741a25";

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

	private OrderService service(OrderRepository orders) {
		return new OrderService(
				orders,
				"http://cart",
				"http://inventory",
				"http://payment",
				"http://notifications");
	}
}
