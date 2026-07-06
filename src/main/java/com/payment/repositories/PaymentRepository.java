package com.payment.repositories;

import java.time.LocalDateTime;

import org.springframework.data.repository.reactive.ReactiveCrudRepository;

import com.payment.models.Payment;
import com.payment.models.PaymentStatus;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Spring Data R2DBC repository for Payment entity.
 *
 * <p>Provides CRUD operations and custom query methods for accessing payment data from the
 * database, non-blocking end to end. All methods are automatically implemented by Spring Data
 * R2DBC.
 *
 * @author Orlando Villegas (orvigas@gmail.com)
 * @version 1.0.0
 */
public interface PaymentRepository extends ReactiveCrudRepository<Payment, String> {

  /**
   * Finds a payment by its unique identifier.
   *
   * @param paymentId the payment ID
   * @return a Mono emitting the payment if found, or empty
   */
  Mono<Payment> findByPaymentId(String paymentId);

  /**
   * Finds all payments for a specific user.
   *
   * @param userId the user ID
   * @return a Flux of payments belonging to the user
   */
  Flux<Payment> findByUserId(String userId);

  /**
   * Finds all payments for a user with a specific status.
   *
   * @param userId the user ID
   * @param status the payment status
   * @return a Flux of payments matching the criteria
   */
  Flux<Payment> findByUserIdAndStatus(String userId, PaymentStatus status);

  /**
   * Finds all payments with a specific status created within a date range.
   *
   * @param status the payment status
   * @param startDate the start date (inclusive)
   * @param endDate the end date (inclusive)
   * @return a Flux of payments matching the criteria
   */
  Flux<Payment> findByStatusAndCreatedAtBetween(
      PaymentStatus status,
      LocalDateTime startDate,
      LocalDateTime endDate);

  /**
   * Counts the number of payments with a specific status.
   *
   * @param status the payment status
   * @return a Mono emitting the count of payments with the specified status
   */
  Mono<Long> countByStatus(PaymentStatus status);
}
