package com.tableflow.payment.infrastructure.persistence;

import com.tableflow.payment.application.PaymentRepository;
import com.tableflow.payment.domain.Payment;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The Spring Data implementation of the payment port. Nothing is read across restaurants. */
interface SpringDataPaymentRepository extends PaymentRepository, Repository<Payment, UUID> {

  @Override
  @Query("select p from Payment p where p.restaurantId = :restaurantId and p.orderId = :orderId")
  Optional<Payment> findByOrder(
      @Param("restaurantId") UUID restaurantId, @Param("orderId") UUID orderId);

  @Override
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from Payment p where p.restaurantId = :restaurantId and p.orderId = :orderId")
  Optional<Payment> lockByOrder(
      @Param("restaurantId") UUID restaurantId, @Param("orderId") UUID orderId);
}
