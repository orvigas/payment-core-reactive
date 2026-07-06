package com.payment.controllers;

import com.payment.contracts.CreatePaymentRequest;
import com.payment.contracts.PaymentResponse;
import com.payment.models.PaymentStatus;
import com.payment.errors.InvalidPaymentException;
import com.payment.errors.PaymentAccessDeniedException;
import com.payment.errors.PaymentNotFoundException;
import com.payment.services.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import java.math.BigDecimal;
import java.time.LocalDateTime;

import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import reactor.util.context.Context;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link PaymentController}.
 *
 * <p>The controller resolves the caller's user ID from {@link ReactiveSecurityContextHolder}
 * rather than a method parameter, so every returned {@code Mono} here is subscribed to with
 * {@link #withAuthentication} supplying that context - the same way Spring Security's own
 * filter chain would populate it for a real request.
 *
 * @author orvigas@gmail.com
 */
@ExtendWith(MockitoExtension.class)
class PaymentControllerTest {

  @Mock
  private PaymentService paymentService;

  @InjectMocks
  private PaymentController paymentController;

  private CreatePaymentRequest createPaymentRequest;
  private PaymentResponse paymentResponse;

  @BeforeEach
  void setUp() {
    createPaymentRequest = new CreatePaymentRequest(
        new BigDecimal("1000.00"),
        "USD",
        "merchant-name",
        "Test payment"
    );

    paymentResponse = new PaymentResponse(
        "pay_123",
        "user123",
        new BigDecimal("1000.00"),
        "USD",
        "merchant-name",
        PaymentStatus.PENDING,
        "Test payment",
        LocalDateTime.now(),
        LocalDateTime.now(),
        null
    );
  }

  private static Context withAuthentication(String userId) {
    Authentication authentication = new UsernamePasswordAuthenticationToken(userId, null);
    return ReactiveSecurityContextHolder.withAuthentication(authentication);
  }

  @Test
  void testCreatePaymentSuccess() {
    when(paymentService.createPayment(any(CreatePaymentRequest.class), anyString()))
        .thenReturn(Mono.just(paymentResponse));

    StepVerifier.create(paymentController.createPayment(createPaymentRequest).contextWrite(withAuthentication("user123")))
        .assertNext(response -> {
          org.junit.jupiter.api.Assertions.assertEquals(HttpStatus.CREATED, response.getStatusCode());
          org.junit.jupiter.api.Assertions.assertEquals("pay_123", response.getBody().paymentId());
          org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.PENDING, response.getBody().status());
        })
        .verifyComplete();

    verify(paymentService).createPayment(any(CreatePaymentRequest.class), anyString());
  }

  @Test
  void testCreatePaymentPassesAuthenticatedOwner() {
    when(paymentService.createPayment(any(CreatePaymentRequest.class), anyString()))
        .thenReturn(Mono.just(paymentResponse));

    paymentController.createPayment(createPaymentRequest)
        .contextWrite(withAuthentication("user123"))
        .block();

    verify(paymentService).createPayment(createPaymentRequest, "user123");
  }

  @Test
  void testCreatePaymentWithValidation() {
    when(paymentService.createPayment(any(CreatePaymentRequest.class), anyString()))
        .thenReturn(Mono.error(new InvalidPaymentException("Invalid amount")));

    StepVerifier.create(paymentController.createPayment(createPaymentRequest).contextWrite(withAuthentication("user123")))
        .expectError(InvalidPaymentException.class)
        .verify();
  }

  @Test
  void testGetPaymentSuccess() {
    when(paymentService.getPayment(anyString(), anyString()))
        .thenReturn(Mono.just(paymentResponse));

    StepVerifier.create(paymentController.getPayment("pay_123").contextWrite(withAuthentication("user123")))
        .assertNext(response -> {
          org.junit.jupiter.api.Assertions.assertEquals(HttpStatus.OK, response.getStatusCode());
          org.junit.jupiter.api.Assertions.assertEquals("pay_123", response.getBody().paymentId());
        })
        .verifyComplete();

    verify(paymentService).getPayment("pay_123", "user123");
  }

  @Test
  void testGetPaymentNotFound() {
    when(paymentService.getPayment(anyString(), anyString()))
        .thenReturn(Mono.error(new PaymentNotFoundException("Payment not found: pay_999")));

    StepVerifier.create(paymentController.getPayment("pay_999").contextWrite(withAuthentication("user123")))
        .expectError(PaymentNotFoundException.class)
        .verify();
  }

  @Test
  void testGetPaymentDeniedForDifferentUser() {
    when(paymentService.getPayment(anyString(), anyString()))
        .thenReturn(Mono.error(new PaymentAccessDeniedException("Payment does not belong to the authenticated user")));

    StepVerifier.create(paymentController.getPayment("pay_123").contextWrite(withAuthentication("user123")))
        .expectError(PaymentAccessDeniedException.class)
        .verify();
  }

  @Test
  void testConfirmPaymentSuccess() {
    PaymentResponse confirmedResponse = new PaymentResponse(
        "pay_123",
        "user123",
        new BigDecimal("1000.00"),
        "USD",
        "merchant-name",
        PaymentStatus.COMPLETED,
        "Test payment",
        LocalDateTime.now(),
        LocalDateTime.now(),
        LocalDateTime.now()
    );

    when(paymentService.confirmPayment(anyString(), anyString()))
        .thenReturn(Mono.just(confirmedResponse));

    StepVerifier.create(paymentController.confirmPayment("pay_123").contextWrite(withAuthentication("user123")))
        .assertNext(response -> {
          org.junit.jupiter.api.Assertions.assertEquals(HttpStatus.OK, response.getStatusCode());
          org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.COMPLETED, response.getBody().status());
        })
        .verifyComplete();

    verify(paymentService).confirmPayment("pay_123", "user123");
  }

  @Test
  void testConfirmPaymentInvalidStatus() {
    when(paymentService.confirmPayment(anyString(), anyString()))
        .thenReturn(Mono.error(new InvalidPaymentException("Only PENDING payments can be confirmed")));

    StepVerifier.create(paymentController.confirmPayment("pay_123").contextWrite(withAuthentication("user123")))
        .expectError(InvalidPaymentException.class)
        .verify();
  }

  @Test
  void testConfirmPaymentNotFound() {
    when(paymentService.confirmPayment(anyString(), anyString()))
        .thenReturn(Mono.error(new PaymentNotFoundException("Payment not found: pay_999")));

    StepVerifier.create(paymentController.confirmPayment("pay_999").contextWrite(withAuthentication("user123")))
        .expectError(PaymentNotFoundException.class)
        .verify();
  }

  @Test
  void testConfirmPaymentDeniedForDifferentUser() {
    when(paymentService.confirmPayment(anyString(), anyString()))
        .thenReturn(Mono.error(new PaymentAccessDeniedException("Payment does not belong to the authenticated user")));

    StepVerifier.create(paymentController.confirmPayment("pay_123").contextWrite(withAuthentication("user123")))
        .expectError(PaymentAccessDeniedException.class)
        .verify();
  }

  @Test
  void testRefundPaymentSuccess() {
    PaymentResponse refundedResponse = new PaymentResponse(
        "pay_123",
        "user123",
        new BigDecimal("1000.00"),
        "USD",
        "merchant-name",
        PaymentStatus.REFUNDED,
        "Test payment",
        LocalDateTime.now(),
        LocalDateTime.now(),
        LocalDateTime.now()
    );

    when(paymentService.refundPayment(anyString(), anyString()))
        .thenReturn(Mono.just(refundedResponse));

    StepVerifier.create(paymentController.refundPayment("pay_123").contextWrite(withAuthentication("user123")))
        .assertNext(response -> {
          org.junit.jupiter.api.Assertions.assertEquals(HttpStatus.OK, response.getStatusCode());
          org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.REFUNDED, response.getBody().status());
        })
        .verifyComplete();

    verify(paymentService).refundPayment("pay_123", "user123");
  }

  @Test
  void testRefundPaymentInvalidStatus() {
    when(paymentService.refundPayment(anyString(), anyString()))
        .thenReturn(Mono.error(new InvalidPaymentException("Only COMPLETED payments can be refunded")));

    StepVerifier.create(paymentController.refundPayment("pay_123").contextWrite(withAuthentication("user123")))
        .expectError(InvalidPaymentException.class)
        .verify();
  }

  @Test
  void testRefundPaymentNotFound() {
    when(paymentService.refundPayment(anyString(), anyString()))
        .thenReturn(Mono.error(new PaymentNotFoundException("Payment not found: pay_999")));

    StepVerifier.create(paymentController.refundPayment("pay_999").contextWrite(withAuthentication("user123")))
        .expectError(PaymentNotFoundException.class)
        .verify();
  }

  @Test
  void testRefundPaymentDeniedForDifferentUser() {
    when(paymentService.refundPayment(anyString(), anyString()))
        .thenReturn(Mono.error(new PaymentAccessDeniedException("Payment does not belong to the authenticated user")));

    StepVerifier.create(paymentController.refundPayment("pay_123").contextWrite(withAuthentication("user123")))
        .expectError(PaymentAccessDeniedException.class)
        .verify();
  }

  @Test
  void testCreatePaymentWithDifferentAuthenticatedUser() {
    PaymentResponse response = new PaymentResponse(
        "pay_456",
        "different_user",
        new BigDecimal("500.00"),
        "USD",
        "merchant-name",
        PaymentStatus.PENDING,
        "Different user payment",
        LocalDateTime.now(),
        LocalDateTime.now(),
        null
    );

    when(paymentService.createPayment(any(CreatePaymentRequest.class), anyString()))
        .thenReturn(Mono.just(response));

    StepVerifier.create(paymentController.createPayment(createPaymentRequest).contextWrite(withAuthentication("different_user")))
        .assertNext(result -> {
          org.junit.jupiter.api.Assertions.assertEquals("different_user", result.getBody().userId());
          org.junit.jupiter.api.Assertions.assertEquals("pay_456", result.getBody().paymentId());
        })
        .verifyComplete();

    verify(paymentService).createPayment(createPaymentRequest, "different_user");
  }

  @Test
  void testCreatePaymentWithLargeAmount() {
    CreatePaymentRequest request = new CreatePaymentRequest(
        new BigDecimal("999999.99"),
        "USD",
        "merchant-name",
        "Large payment"
    );

    PaymentResponse response = new PaymentResponse(
        "pay_999",
        "user123",
        new BigDecimal("999999.99"),
        "USD",
        "merchant-name",
        PaymentStatus.PENDING,
        "Large payment",
        LocalDateTime.now(),
        LocalDateTime.now(),
        null
    );

    when(paymentService.createPayment(any(CreatePaymentRequest.class), anyString()))
        .thenReturn(Mono.just(response));

    StepVerifier.create(paymentController.createPayment(request).contextWrite(withAuthentication("user123")))
        .assertNext(result -> org.junit.jupiter.api.Assertions.assertEquals(new BigDecimal("999999.99"), result.getBody().amount()))
        .verifyComplete();
  }
}
