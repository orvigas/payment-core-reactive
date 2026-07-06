package com.payment.services;

import com.payment.contracts.CreatePaymentRequest;
import com.payment.events.PaymentInitiatedEvent;
import com.payment.kafka.PaymentProducer;
import com.payment.models.Payment;
import com.payment.models.PaymentStatus;
import com.payment.errors.InvalidPaymentException;
import com.payment.errors.PaymentAccessDeniedException;
import com.payment.errors.PaymentNotFoundException;
import com.payment.observability.CustomMetrics;
import com.payment.repositories.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.math.BigDecimal;

import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link PaymentService}.
 *
 * @author orvigas@gmail.com
 */
@ExtendWith(MockitoExtension.class)
public class PaymentServiceTest {

  @Mock
  private PaymentRepository paymentRepository;

  @Mock
  private PaymentValidator paymentValidator;

  @Mock
  private PaymentProducer paymentProducer;

  @Mock
  private CustomMetrics customMetrics;

  @InjectMocks
  private PaymentService paymentService;

  private CreatePaymentRequest validRequest;

  @BeforeEach
  void setUp() {
    validRequest = new CreatePaymentRequest(
        new BigDecimal("5000.00"),
        "MXN",
        "jersey-mikes",
        null);
  }

  @Test
  void testCreatePaymentSuccess() {
    // Arrange
    Payment savedPayment = new Payment();
    savedPayment.setPaymentId("pay_123");
    savedPayment.setStatus(PaymentStatus.PENDING);

    when(paymentRepository.save(any())).thenReturn(Mono.just(savedPayment));

    // Act & Assert
    StepVerifier.create(paymentService.createPayment(validRequest, "user123"))
        .assertNext(response -> {
          org.junit.jupiter.api.Assertions.assertEquals("pay_123", response.paymentId());
          org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.PENDING, response.status());
        })
        .verifyComplete();

    verify(paymentRepository, times(1)).save(any());
    // Published only once the save() Mono completes - see PaymentService.publishPaymentInitiated.
    verify(paymentProducer).publishPaymentInitiated(any(PaymentInitiatedEvent.class));
  }

  @Test
  void testCreatePaymentUsesAuthenticatedOwner() {
    // Arrange
    when(paymentRepository.save(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

    // Act
    paymentService.createPayment(validRequest, "authenticated-user").block();

    // Assert - the owner comes from the authenticated caller, never the request body
    verify(paymentRepository).save(argThat(payment -> "authenticated-user".equals(payment.getUserId())));
  }

  @Test
  void testGetPaymentNotFound() {
    // Arrange
    when(paymentRepository.findByPaymentId("invalid")).thenReturn(Mono.empty());

    // Act & Assert
    StepVerifier.create(paymentService.getPayment("invalid", "user123"))
        .expectError(PaymentNotFoundException.class)
        .verify();
  }

  @Test
  void testGetPaymentDeniedForDifferentUser() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("owner");
    payment.setStatus(PaymentStatus.COMPLETED);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.getPayment("pay_123", "someone-else"))
        .expectError(PaymentAccessDeniedException.class)
        .verify();
  }

  @Test
  void testConfirmPaymentSuccess() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("user123");
    payment.setStatus(PaymentStatus.PENDING);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));
    when(paymentRepository.save(any())).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.confirmPayment("pay_123", "user123"))
        .assertNext(response -> org.junit.jupiter.api.Assertions.assertEquals("pay_123", response.paymentId()))
        .verifyComplete();

    verify(paymentRepository, times(2)).save(any());
  }

  @Test
  void testConfirmPaymentNotFound() {
    // Arrange
    when(paymentRepository.findByPaymentId("invalid")).thenReturn(Mono.empty());

    // Act & Assert
    StepVerifier.create(paymentService.confirmPayment("invalid", "user123"))
        .expectError(PaymentNotFoundException.class)
        .verify();
  }

  @Test
  void testConfirmPaymentDeniedForDifferentUser() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("owner");
    payment.setStatus(PaymentStatus.PENDING);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.confirmPayment("pay_123", "someone-else"))
        .expectError(PaymentAccessDeniedException.class)
        .verify();
    verify(paymentRepository, never()).save(any());
  }

  @Test
  void testConfirmPaymentAlreadyCompleted() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("user123");
    payment.setStatus(PaymentStatus.COMPLETED);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.confirmPayment("pay_123", "user123"))
        .expectError(InvalidPaymentException.class)
        .verify();
  }

  @Test
  void testConfirmPaymentAlreadyRefunded() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("user123");
    payment.setStatus(PaymentStatus.REFUNDED);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.confirmPayment("pay_123", "user123"))
        .expectError(InvalidPaymentException.class)
        .verify();
  }

  @Test
  void testRefundPaymentSuccess() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("user123");
    payment.setStatus(PaymentStatus.COMPLETED);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));
    when(paymentRepository.save(any())).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.refundPayment("pay_123", "user123"))
        .assertNext(response -> org.junit.jupiter.api.Assertions.assertEquals("pay_123", response.paymentId()))
        .verifyComplete();

    verify(paymentRepository, times(1)).save(any());
  }

  @Test
  void testRefundPaymentNotFound() {
    // Arrange
    when(paymentRepository.findByPaymentId("invalid")).thenReturn(Mono.empty());

    // Act & Assert
    StepVerifier.create(paymentService.refundPayment("invalid", "user123"))
        .expectError(PaymentNotFoundException.class)
        .verify();
  }

  @Test
  void testRefundPaymentDeniedForDifferentUser() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("owner");
    payment.setStatus(PaymentStatus.COMPLETED);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.refundPayment("pay_123", "someone-else"))
        .expectError(PaymentAccessDeniedException.class)
        .verify();
    verify(paymentRepository, never()).save(any());
  }

  @Test
  void testRefundPaymentNotCompleted() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("user123");
    payment.setStatus(PaymentStatus.PENDING);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.refundPayment("pay_123", "user123"))
        .expectError(InvalidPaymentException.class)
        .verify();
  }

  @Test
  void testRefundPaymentProcessing() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("user123");
    payment.setStatus(PaymentStatus.PROCESSING);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.refundPayment("pay_123", "user123"))
        .expectError(InvalidPaymentException.class)
        .verify();
  }

  @Test
  void testRefundPaymentAlreadyRefunded() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("user123");
    payment.setStatus(PaymentStatus.REFUNDED);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.refundPayment("pay_123", "user123"))
        .expectError(InvalidPaymentException.class)
        .verify();
  }

  @Test
  void testCreatePaymentValidationFails() {
    // Arrange
    CreatePaymentRequest invalidRequest = new CreatePaymentRequest(
        new BigDecimal("-100.00"),
        "USD",
        "merchant",
        null);

    doThrow(new InvalidPaymentException("Amount must be positive"))
        .when(paymentValidator).validateCreatePaymentRequest(any());

    // Act & Assert - validation runs synchronously before any Mono is built, so the exception
    // surfaces immediately rather than as an error signal.
    org.junit.jupiter.api.Assertions.assertThrows(InvalidPaymentException.class,
        () -> paymentService.createPayment(invalidRequest, "user123"));
  }

  @Test
  void testGetPaymentFound() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setUserId("user123");
    payment.setStatus(PaymentStatus.COMPLETED);
    payment.setAmount(new BigDecimal("1000.00"));

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    // Act & Assert
    StepVerifier.create(paymentService.getPayment("pay_123", "user123"))
        .assertNext(response -> {
          org.junit.jupiter.api.Assertions.assertEquals("pay_123", response.paymentId());
          org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.COMPLETED, response.status());
        })
        .verifyComplete();

    verify(paymentRepository, times(1)).findByPaymentId("pay_123");
  }

  @Test
  void testCreatePaymentWithAllFields() {
    // Arrange
    CreatePaymentRequest request = new CreatePaymentRequest(
        new BigDecimal("2500.50"),
        "EUR",
        "new-merchant",
        "Purchase order #1234");

    Payment savedPayment = new Payment();
    savedPayment.setPaymentId("pay_456");
    savedPayment.setStatus(PaymentStatus.PENDING);
    savedPayment.setUserId("user456");
    savedPayment.setAmount(new BigDecimal("2500.50"));

    when(paymentRepository.save(any())).thenReturn(Mono.just(savedPayment));

    // Act & Assert
    StepVerifier.create(paymentService.createPayment(request, "user456"))
        .assertNext(response -> {
          org.junit.jupiter.api.Assertions.assertEquals("pay_456", response.paymentId());
          org.junit.jupiter.api.Assertions.assertEquals("user456", response.userId());
          org.junit.jupiter.api.Assertions.assertEquals(new BigDecimal("2500.50"), response.amount());
        })
        .verifyComplete();
  }

  @Test
  void testChargePaymentAsyncSuccess() {
    // Arrange - stub the simulated processor so the outcome is deterministic
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setStatus(PaymentStatus.PENDING);
    payment.setAmount(new BigDecimal("1000.00"));

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));
    when(paymentRepository.save(any())).thenReturn(Mono.just(payment));

    PaymentService spyService = spy(paymentService);
    doReturn(Mono.just(true)).when(spyService).callExternalProcessor(any());

    // Act & Assert
    StepVerifier.create(spyService.chargePaymentAsync("pay_123"))
        .assertNext(response -> org.junit.jupiter.api.Assertions.assertNotNull(response))
        .verifyComplete();

    org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.COMPLETED, payment.getStatus());
    verify(customMetrics, times(1)).startChargeProcessing();
    verify(customMetrics, times(1)).incrementChargeSuccess();
    verify(customMetrics, times(1)).recordChargeProcessing(any());
  }

  @Test
  void testChargePaymentAsyncChargeFailure() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setStatus(PaymentStatus.PENDING);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    PaymentService spyService = spy(paymentService);
    doReturn(Mono.just(false)).when(spyService).callExternalProcessor(any());

    // Act & Assert
    StepVerifier.create(spyService.chargePaymentAsync("pay_123"))
        .expectError(RuntimeException.class)
        .verify();

    verify(customMetrics, times(1)).incrementChargeFailure();
    verify(customMetrics, times(1)).recordChargeProcessing(any());
    verify(paymentRepository, never()).save(any());
  }

  @Test
  void testChargePaymentAsyncNotFound() {
    // Arrange
    when(paymentRepository.findByPaymentId("invalid")).thenReturn(Mono.empty());

    // Act & Assert
    StepVerifier.create(paymentService.chargePaymentAsync("invalid"))
        .expectError(PaymentNotFoundException.class)
        .verify();
  }

  @Test
  void testChargerFallbackReturnsCurrentPaymentState() {
    // Arrange
    Payment payment = new Payment();
    payment.setPaymentId("pay_123");
    payment.setStatus(PaymentStatus.PENDING);

    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));

    // Act & Assert - payment is returned unchanged so the charge can be retried later
    StepVerifier.create(paymentService.chargerFallback("pay_123", new RuntimeException("circuit breaker open")))
        .assertNext(response -> {
          org.junit.jupiter.api.Assertions.assertEquals("pay_123", response.paymentId());
          org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.PENDING, response.status());
        })
        .verifyComplete();

    verify(customMetrics, times(1)).incrementChargeFailure();
  }

  @Test
  void testChargerFallbackPaymentNotFound() {
    // Arrange
    when(paymentRepository.findByPaymentId("invalid")).thenReturn(Mono.empty());

    // Act & Assert
    StepVerifier.create(paymentService.chargerFallback("invalid", new RuntimeException("circuit breaker open")))
        .expectError(PaymentNotFoundException.class)
        .verify();
  }

}
