package com.tableflow.payment.application;

import com.tableflow.payment.domain.Payment;
import java.util.Optional;
import java.util.UUID;

/** Payments, always read within one restaurant. */
public interface PaymentRepository {

  Payment save(Payment payment);

  Optional<Payment> findByOrder(UUID restaurantId, UUID orderId);
}
