package com.payment.kafka;

import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.reactive.TransactionalOperator;

import com.payment.events.PaymentChargedEvent;
import com.payment.events.PaymentInitiatedEvent;
import com.payment.models.Payment;
import com.payment.models.PaymentStatus;
import com.payment.repositories.PaymentRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

/**
 * Consumer for processing payment charging events.
 *
 * <p>
 * Subscribes to {@link com.payment.kafka.KafkaTopics#PAYMENT_INITIATED} events
 * and orchestrates
 * the payment charging process. Updates payment status to PROCESSING, simulates
 * the charge operation,
 * and publishes the result to the payment-charged topic.
 *
 * @author orvigas@gmail.com
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChargingConsumer {

  private final PaymentRepository paymentRepository;
  private final PaymentProducer paymentProducer;
  private final TransactionalOperator transactionalOperator;

  /**
   * Consumes payment initiated events and processes the charge.
   *
   * <p>
   * Retrieves the payment from the database, updates status to PROCESSING,
   * simulates
   * the charge operation (90% success rate), and updates the final status to
   * COMPLETED
   * or FAILED. Publishes a payment charged event with the result.
   *
   * <p>The two saves (PROCESSING, then COMPLETED/FAILED) have to commit together - a crash
   * between them must never leave a payment stuck in PROCESSING. {@code @KafkaListener} methods
   * have to stay {@code void}/synchronous, and a reactive-only transaction manager can't back a
   * non-{@code Publisher} return type, so {@code @Transactional} doesn't work here the way it did
   * under JPA; the chain is composed by hand instead and wrapped with the injected
   * {@link TransactionalOperator} before blocking on it. Blocking is safe on this thread - it's a
   * dedicated Kafka consumer thread, not a shared Netty event-loop thread.
   *
   * @param event         the payment initiation event containing payment details
   * @param correlationId optional correlation ID for request tracing
   * @throws RuntimeException if payment is not found or an error occurs during
   *                          processing
   */
  @KafkaListener(topics = KafkaTopics.PAYMENT_INITIATED, groupId = KafkaTopics.CHARGING_GROUP, containerFactory = "kafkaListenerContainerFactory")
  public void consumePaymentInitiated(
      @Payload PaymentInitiatedEvent event,
      @Header(name = "correlation_id", required = false) String correlationId) {

    log.info("ChargingConsumer: Processing PaymentInitiatedEvent for payment: {}", event.getPaymentId());

    Mono<Payment> chargeChain = paymentRepository.findByPaymentId(event.getPaymentId())
        .switchIfEmpty(Mono.error(new RuntimeException("Payment not found: " + event.getPaymentId())))
        .flatMap(payment -> {
          payment.setStatus(PaymentStatus.PROCESSING);
          return paymentRepository.save(payment);
        })
        .doOnNext(payment -> log.debug("Payment marked as PROCESSING: {}", event.getPaymentId()))
        .flatMap(payment -> {
          boolean chargeSuccessful = processCharge(event);
          payment.setStatus(chargeSuccessful ? PaymentStatus.COMPLETED : PaymentStatus.FAILED);
          return paymentRepository.save(payment);
        })
        .doOnNext(payment -> log.debug("Payment status updated to {}: {}", payment.getStatus(), event.getPaymentId()));

    Payment charged = transactionalOperator.transactional(chargeChain)
        .doOnError(e -> log.error("ChargingConsumer: Error processing payment: {}", event.getPaymentId(), e))
        .block();

    PaymentChargedEvent chargedEvent = PaymentChargedEvent.builder()
        .paymentId(event.getPaymentId())
        .transactionId(UUID.randomUUID().toString())
        .chargedAt(LocalDateTime.now())
        .success(charged.getStatus() == PaymentStatus.COMPLETED)
        .correlationId(event.getCorrelationId())
        .errorMessage(charged.getStatus() == PaymentStatus.COMPLETED ? null : "Simulated charge failure")
        .build();

    paymentProducer.publishPaymentCharged(chargedEvent);

    log.info("ChargingConsumer: Completed for payment: {}", event.getPaymentId());
  }

  /**
   * Simulates the payment charge operation.
   *
   * <p>
   * In a production system, this would call an external payment processor
   * (e.g., Stripe, Adyen). Currently returns success with 90% probability.
   *
   * @param event the payment initiation event
   * @return true if charge succeeds, false if charge fails
   */
  private boolean processCharge(PaymentInitiatedEvent event) {
    // Simulate charge processing
    // In real scenario: call Stripe, Adyen, etc.

    // 90% success rate
    boolean success = Math.random() < 0.9;

    if (success) {
      log.debug("Charge successful for payment: {}", event.getPaymentId());
    } else {
      log.warn("Charge failed for payment: {}", event.getPaymentId());
    }

    return success;
  }
}
