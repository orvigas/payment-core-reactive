package com.payment.services;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.payment.contracts.CreatePaymentRequest;
import com.payment.contracts.PaymentResponse;
import com.payment.errors.InvalidPaymentException;
import com.payment.errors.PaymentAccessDeniedException;
import com.payment.errors.PaymentNotFoundException;
import com.payment.events.PaymentInitiatedEvent;
import com.payment.kafka.PaymentProducer;
import com.payment.models.Payment;
import com.payment.models.PaymentStatus;
import com.payment.observability.CustomMetrics;
import com.payment.repositories.PaymentRepository;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

/**
 * Service layer for payment operations.
 *
 * <p>Orchestrates business logic for payment processing, including creation, retrieval,
 * confirmation, and refunding, non-blocking end to end over the reactive {@link
 * PaymentRepository}.
 *
 * @author Orlando Villegas (orvigas@gmail.com)
 * @version 1.0.0
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentService {

  private final PaymentRepository paymentRepository;
  private final PaymentValidator paymentValidator;
  private final PaymentProducer paymentProducer;
  private final CustomMetrics customMetrics;

  /**
   * Creates a new payment transaction.
   *
   * <p>Validates the request, creates a new Payment entity with PENDING status, persists it to
   * the database, and returns the response. The payment owner is the authenticated caller, not a
   * client-supplied value, so a user can never create a payment attributed to someone else.
   *
   * @param request the payment creation request
   * @param ownerId the authenticated caller's user ID, taken from the JWT
   * @return a Mono emitting the created payment response
   * @throws InvalidPaymentException if the request fails validation
   */
  public Mono<PaymentResponse> createPayment(CreatePaymentRequest request, String ownerId) {
    log.info("Creating payment for user: {}, amount: {}", ownerId, request.amount());

    // No I/O here - fails fast before a Mono is even built, same as the pre-reactive version.
    paymentValidator.validateCreatePaymentRequest(request);

    Payment payment = new Payment();
    payment.setUserId(ownerId);
    payment.setAmount(request.amount());
    payment.setCurrency(request.currency());
    payment.setMerchant(request.merchant());
    payment.setDescription(request.description());
    payment.setStatus(PaymentStatus.PENDING);

    Timer.Sample sample = customMetrics.startPaymentProcessing();

    return paymentRepository.save(payment)
        .doOnNext(saved -> {
          customMetrics.incrementPaymentCreated();
          log.info("Payment created: {}", saved.getPaymentId());
        })
        // Publishing here, after save() has completed, gives the same "never visible to a
        // consumer before it's durably written" guarantee @TransactionalEventListener's
        // AFTER_COMMIT phase gave under JPA - without relying on it. That annotation hooks the
        // classic thread-bound TransactionSynchronizationManager, which reactive R2DBC
        // transactions never populate, so it would silently stop firing under WebFlux.
        .doOnNext(this::publishPaymentInitiated)
        .map(this::mapToResponse)
        .doFinally(signal -> customMetrics.recordPaymentProcessing(sample));
  }

  /**
   * Retrieves a payment by its unique identifier.
   *
   * @param paymentId the payment ID
   * @param requesterId the authenticated caller's user ID, taken from the JWT
   * @return a Mono emitting the payment response
   * @throws PaymentNotFoundException if the payment does not exist
   * @throws PaymentAccessDeniedException if the payment belongs to a different user
   */
  @Transactional(readOnly = true)
  public Mono<PaymentResponse> getPayment(String paymentId, String requesterId) {
    log.debug("Fetching payment: {}", paymentId);

    return findOwnedPayment(paymentId, requesterId)
        .map(this::mapToResponse);
  }

  /**
   * Confirms a pending payment.
   *
   * <p>Transitions the payment status from PENDING &rarr; PROCESSING &rarr; COMPLETED and sets
   * the completion timestamp. Both saves commit as one reactive transaction so a crash between
   * them can never leave the payment stuck in PROCESSING.
   *
   * @param paymentId the payment ID
   * @param requesterId the authenticated caller's user ID, taken from the JWT
   * @return a Mono emitting the confirmed payment response
   * @throws PaymentNotFoundException if the payment does not exist
   * @throws PaymentAccessDeniedException if the payment belongs to a different user
   * @throws InvalidPaymentException if the payment is not in PENDING status
   */
  @Transactional
  public Mono<PaymentResponse> confirmPayment(String paymentId, String requesterId) {
    log.info("Confirming payment: {}", paymentId);

    return findOwnedPayment(paymentId, requesterId)
        .flatMap(payment -> {
          if (payment.getStatus() != PaymentStatus.PENDING) {
            return Mono.error(new InvalidPaymentException("Only PENDING payments can be confirmed"));
          }
          payment.setStatus(PaymentStatus.PROCESSING);
          return paymentRepository.save(payment);
        })
        .flatMap(payment -> {
          payment.setStatus(PaymentStatus.COMPLETED);
          payment.setCompletedAt(LocalDateTime.now());
          return paymentRepository.save(payment);
        })
        .doOnNext(payment -> log.info("Payment confirmed: {}", paymentId))
        .map(this::mapToResponse);
  }

  /**
   * Refunds a completed payment.
   *
   * <p>Transitions the payment status from COMPLETED to REFUNDED.
   *
   * @param paymentId the payment ID
   * @param requesterId the authenticated caller's user ID, taken from the JWT
   * @return a Mono emitting the refunded payment response
   * @throws PaymentNotFoundException if the payment does not exist
   * @throws PaymentAccessDeniedException if the payment belongs to a different user
   * @throws InvalidPaymentException if the payment is not in COMPLETED status
   */
  @Transactional
  public Mono<PaymentResponse> refundPayment(String paymentId, String requesterId) {
    log.info("Refunding payment: {}", paymentId);

    return findOwnedPayment(paymentId, requesterId)
        .flatMap(payment -> {
          if (payment.getStatus() != PaymentStatus.COMPLETED) {
            return Mono.error(new InvalidPaymentException("Only COMPLETED payments can be refunded"));
          }
          payment.setStatus(PaymentStatus.REFUNDED);
          return paymentRepository.save(payment);
        })
        .doOnNext(payment -> log.info("Payment refunded: {}", paymentId))
        .map(this::mapToResponse);
  }

  /**
   * Charges a payment asynchronously through the external processor.
   *
   * <p>Guarded by a circuit breaker, retry, and time limiter - all three annotations decorate
   * this Mono directly via resilience4j-reactor, the same way they decorated the old
   * CompletableFuture. When the circuit opens or retries are exhausted,
   * {@link #chargerFallback(String, Exception)} returns the payment in its current state so the
   * charge can be retried later.
   *
   * @param paymentId the payment identifier
   * @return a Mono emitting the charged payment, or erroring if the charge is rejected or the
   *         payment does not exist
   */
  @CircuitBreaker(name = "charger-service", fallbackMethod = "chargerFallback")
  @Retry(name = "charger-retry")
  @TimeLimiter(name = "charger-timeout")
  public Mono<PaymentResponse> chargePaymentAsync(String paymentId) {
    log.info("Charging payment: {} (with resilience patterns)", paymentId);

    return paymentRepository.findByPaymentId(paymentId)
        .switchIfEmpty(Mono.error(new PaymentNotFoundException("Payment not found")))
        .flatMap(payment -> {
          Timer.Sample sample = customMetrics.startChargeProcessing();

          return callExternalProcessor(payment)
              .flatMap(success -> {
                if (!success) {
                  customMetrics.incrementChargeFailure();
                  return Mono.<Payment>error(new RuntimeException("Charge failed"));
                }
                customMetrics.incrementChargeSuccess();
                payment.setStatus(PaymentStatus.COMPLETED);
                return paymentRepository.save(payment);
              })
              .doFinally(signal -> customMetrics.recordChargeProcessing(sample));
        })
        .map(this::mapToResponse);
  }

  /**
   * Fallback for {@link #chargePaymentAsync(String)} when the circuit breaker is open or the
   * charge attempt fails.
   *
   * <p>Returns the payment in its current state instead of failing the request; the charge is
   * expected to be retried later.
   *
   * @param paymentId the payment identifier
   * @param ex the failure that triggered the fallback
   * @return a Mono emitting the payment in its current state
   * @throws PaymentNotFoundException if the payment does not exist
   */
  public Mono<PaymentResponse> chargerFallback(String paymentId, Exception ex) {
    log.warn("Charger fallback triggered for payment: {}. Error: {}", paymentId, ex.getMessage());
    customMetrics.incrementChargeFailure();

    return paymentRepository.findByPaymentId(paymentId)
        .switchIfEmpty(Mono.error(new PaymentNotFoundException("Payment not found")))
        .map(this::mapToResponse);
  }

  /**
   * Calls the external payment processor.
   *
   * <p>Simulated with a 90% success rate. Package-private so tests can stub the outcome
   * deterministically.
   *
   * @param payment the payment to charge
   * @return a Mono emitting true if the charge succeeded
   */
  Mono<Boolean> callExternalProcessor(Payment payment) {
    return Mono.fromSupplier(() -> Math.random() < 0.9);
  }

  /**
   * Publishes the payment-initiated event once the save that created the row has completed.
   *
   * @param saved the newly persisted payment
   */
  private void publishPaymentInitiated(Payment saved) {
    PaymentInitiatedEvent event = PaymentInitiatedEvent.builder()
        .paymentId(saved.getPaymentId())
        .userId(saved.getUserId())
        .amount(saved.getAmount())
        .currency(saved.getCurrency())
        .merchant(saved.getMerchant())
        .description(saved.getDescription())
        .createdAt(saved.getCreatedAt())
        .build();

    paymentProducer.publishPaymentInitiated(event);
  }

  /**
   * Fetches a payment and verifies the requester owns it.
   *
   * @param paymentId the payment ID
   * @param requesterId the authenticated caller's user ID, taken from the JWT
   * @return a Mono emitting the payment, erroring if it doesn't exist or belongs to someone else
   * @throws PaymentNotFoundException if the payment does not exist
   * @throws PaymentAccessDeniedException if the payment belongs to a different user
   */
  private Mono<Payment> findOwnedPayment(String paymentId, String requesterId) {
    return paymentRepository.findByPaymentId(paymentId)
        .switchIfEmpty(Mono.error(new PaymentNotFoundException("Payment not found: " + paymentId)))
        .doOnNext(payment -> requireOwner(payment, requesterId));
  }

  /**
   * Rejects access to a payment owned by someone other than the requester.
   *
   * @param payment the payment being accessed
   * @param requesterId the authenticated caller's user ID, taken from the JWT
   * @throws PaymentAccessDeniedException if the payment does not belong to the requester
   */
  private void requireOwner(Payment payment, String requesterId) {
    if (!payment.getUserId().equals(requesterId)) {
      throw new PaymentAccessDeniedException("Payment does not belong to the authenticated user");
    }
  }

  /**
   * Maps a Payment entity to a PaymentResponse DTO.
   *
   * @param payment the payment entity
   * @return the payment response
   */
  private PaymentResponse mapToResponse(Payment payment) {
    return new PaymentResponse(
        payment.getPaymentId(),
        payment.getUserId(),
        payment.getAmount(),
        payment.getCurrency(),
        payment.getMerchant(),
        payment.getStatus(),
        payment.getDescription(),
        payment.getCreatedAt(),
        payment.getUpdatedAt(),
        payment.getCompletedAt());
  }
}
