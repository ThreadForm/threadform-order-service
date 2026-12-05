package com.threadform.order;

import java.util.List;

import org.springframework.data.mongodb.repository.MongoRepository;

public interface OrderRepository extends MongoRepository<OrderDocument, String> {

	List<OrderDocument> findAllByGuestIdOrderByCreatedAtDesc(String guestId);
}
