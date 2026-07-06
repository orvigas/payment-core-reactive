package com.payment.controllers;

import com.payment.contracts.CreatePaymentRequest;
import com.payment.contracts.PaymentResponse;
import com.payment.errors.RateLimitExceededException;
import com.payment.services.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.Parameter;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import io.github.resilience4j.ratelimiter.annotation.RateLimiter;

import reactor.core.publisher.Mono;

/**
 * REST Controller for payment operations.
 *
 * <p>
 * Provides endpoints for creating, retrieving, confirming, and refunding
 * payments. All
 * endpoints are versioned under /api/v1 and operate on Payment resources.
 *
 * @author Orlando Villegas (orvigas@gmail.com)
 * @version 1.0.0
 */
@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Payments", description = "Payment creation, retrieval, confirmation, and refund operations")
public class PaymentController {

  private final PaymentService paymentService;

  /**
   * Creates a new payment.
   *
   * @param request the payment creation request containing amount, currency, merchant, and
   *                description
   * @return a Mono emitting HTTP 201 (Created) with the created payment response
   */
  @PostMapping
  @Operation(summary = "Create a new payment", description = "Initiates a new payment transaction with the provided details. The payment is created in PENDING status and will be processed asynchronously.")
  @RateLimiter(name = "payment-creation", fallbackMethod = "createPaymentFallback")
  @ApiResponse(responseCode = "201", description = "Payment created successfully")
  @ApiResponse(responseCode = "400", description = "Invalid request payload (validation error)")
  @ApiResponse(responseCode = "500", description = "Internal server error")
  public Mono<ResponseEntity<PaymentResponse>> createPayment(@Valid @RequestBody CreatePaymentRequest request) {
    log.info("POST /api/v1/payments - Creating payment");
    return currentUserId()
        .flatMap(ownerId -> paymentService.createPayment(request, ownerId))
        .map(response -> ResponseEntity.status(HttpStatus.CREATED).body(response));
  }

  /**
   * Retrieves a payment by its ID.
   *
   * @param paymentId the unique identifier of the payment
   * @return a Mono emitting HTTP 200 (OK) with the payment details
   */
  @GetMapping("/{paymentId}")
  @Operation(summary = "Retrieve a payment", description = "Fetches the details of a specific payment transaction by its unique identifier.")
  @ApiResponse(responseCode = "200", description = "Payment retrieved successfully")
  @ApiResponse(responseCode = "403", description = "Payment belongs to a different user")
  @ApiResponse(responseCode = "404", description = "Payment not found")
  @ApiResponse(responseCode = "500", description = "Internal server error")
  public Mono<ResponseEntity<PaymentResponse>> getPayment(
      @Parameter(description = "Unique identifier of the payment (UUID)") @PathVariable String paymentId) {
    log.info("GET /api/v1/payments/{} - Fetching payment", paymentId);
    return currentUserId()
        .flatMap(requesterId -> paymentService.getPayment(paymentId, requesterId))
        .map(ResponseEntity::ok);
  }

  /**
   * Confirms a pending payment.
   *
   * @param paymentId the unique identifier of the payment to confirm
   * @return a Mono emitting HTTP 200 (OK) with the updated payment details
   */
  @PostMapping("/{paymentId}/confirm")
  @Operation(summary = "Confirm a payment", description = "Transitions a PENDING payment to PROCESSING status. The payment will then be charged and processed asynchronously.")
  @ApiResponse(responseCode = "200", description = "Payment confirmed successfully")
  @ApiResponse(responseCode = "403", description = "Payment belongs to a different user")
  @ApiResponse(responseCode = "404", description = "Payment not found")
  @ApiResponse(responseCode = "400", description = "Payment cannot be confirmed (invalid status)")
  @ApiResponse(responseCode = "500", description = "Internal server error")
  public Mono<ResponseEntity<PaymentResponse>> confirmPayment(
      @Parameter(description = "Unique identifier of the payment (UUID)") @PathVariable String paymentId) {
    log.info("POST /api/v1/payments/{}/confirm - Confirming payment", paymentId);
    return currentUserId()
        .flatMap(requesterId -> paymentService.confirmPayment(paymentId, requesterId))
        .map(ResponseEntity::ok);
  }

  /**
   * Refunds a confirmed payment.
   *
   * @param paymentId the unique identifier of the payment to refund
   * @return a Mono emitting HTTP 200 (OK) with the updated payment details
   */
  @PostMapping("/{paymentId}/refund")
  @Operation(summary = "Refund a payment", description = "Initiates a refund for a COMPLETED payment. The refund will be processed asynchronously and the payment status will transition to REFUNDED.")
  @ApiResponse(responseCode = "200", description = "Refund initiated successfully")
  @ApiResponse(responseCode = "403", description = "Payment belongs to a different user")
  @ApiResponse(responseCode = "404", description = "Payment not found")
  @ApiResponse(responseCode = "400", description = "Payment cannot be refunded (invalid status)")
  @ApiResponse(responseCode = "500", description = "Internal server error")
  public Mono<ResponseEntity<PaymentResponse>> refundPayment(
      @Parameter(description = "Unique identifier of the payment (UUID)") @PathVariable String paymentId) {
    log.info("POST /api/v1/payments/{}/refund - Refunding payment", paymentId);
    return currentUserId()
        .flatMap(requesterId -> paymentService.refundPayment(paymentId, requesterId))
        .map(ResponseEntity::ok);
  }

  /**
   * Fallback for createPayment when the rate limit is exceeded.
   *
   * <p>Only matches {@link RequestNotPermitted}, the exception Resilience4j throws when a
   * permit can't be acquired - not {@code Exception} in general, otherwise unrelated failures
   * from {@code createPayment} (e.g. a database error) would get reported to callers as a
   * false 429 instead of surfacing as the real error.
   *
   * @param request the payment creation request
   * @param ex the rate limit exception
   * @return a Mono that errors with {@link RateLimitExceededException}
   */
  public Mono<ResponseEntity<PaymentResponse>> createPaymentFallback(
      CreatePaymentRequest request, RequestNotPermitted ex) {
    log.warn("Payment creation rate limit exceeded");
    return Mono.error(new RateLimitExceededException("Payment creation rate limit exceeded. Please try again later."));
  }

  /**
   * Resolves the authenticated caller's user ID from the reactive security context. Its name is
   * the JWT subject and becomes the resource owner/requester for every operation in this
   * controller.
   *
   * @return a Mono emitting the current user's ID
   */
  private Mono<String> currentUserId() {
    return ReactiveSecurityContextHolder.getContext()
        .map(context -> context.getAuthentication().getName());
  }
}
