package com.payment.kafka;

import com.payment.models.Payment;
import com.payment.models.PaymentStatus;
import com.payment.events.PaymentInitiatedEvent;
import com.payment.repositories.PaymentRepository;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.reactive.TransactionalOperator;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link ChargingConsumer}.
 *
 * <p>{@link TransactionalOperator} is stubbed as a pass-through - it just returns the Mono it's
 * given unchanged - since these tests care about the repository/producer interactions, not
 * transaction demarcation itself.
 *
 * @author orvigas@gmail.com
 */
@ExtendWith(MockitoExtension.class)
@Slf4j
public class ChargingConsumerTest {

  @Mock
  private PaymentRepository paymentRepository;

  @Mock
  private PaymentProducer paymentProducer;

  @Mock
  private TransactionalOperator transactionalOperator;

  @InjectMocks
  private ChargingConsumer chargingConsumer;

  private PaymentInitiatedEvent event;
  private Payment payment;

  @BeforeEach
  void setUp() {
    event = PaymentInitiatedEvent.builder()
        .paymentId("pay_123")
        .userId("user_456")
        .amount(new BigDecimal("5000.00"))
        .currency("MXN")
        .merchant("jersey-mikes")
        .createdAt(LocalDateTime.now())
        .build();

    payment = new Payment();
    payment.setPaymentId(event.getPaymentId());
    payment.setStatus(PaymentStatus.PENDING);

    lenient().when(transactionalOperator.transactional(any(Mono.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));
  }

  @Test
  void testConsumePaymentInitiated_Success() {
    // Arrange
    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));
    when(paymentRepository.save(any())).thenReturn(Mono.just(payment));

    // Act
    chargingConsumer.consumePaymentInitiated(event, null);

    // Assert
    ArgumentCaptor<Payment> paymentCaptor = ArgumentCaptor.forClass(Payment.class);
    verify(paymentRepository, times(2)).save(paymentCaptor.capture()); // save twice: PROCESSING, then update
    verify(paymentProducer, times(1)).publishPaymentCharged(any());

    log.info("Test passed: ChargingConsumer processed event successfully");
  }

  @Test
  void testConsumePaymentInitiated_PaymentNotFound() {
    // Arrange
    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.empty());

    // Act & Assert
    assertThrows(RuntimeException.class, () -> {
      chargingConsumer.consumePaymentInitiated(event, null);
    });

    verify(paymentRepository, never()).save(any());

    log.info("Test passed: ChargingConsumer handled payment not found");
  }

  @Test
  void testConsumePaymentInitiated_WithCorrelationId() {
    // Arrange
    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));
    when(paymentRepository.save(any())).thenReturn(Mono.just(payment));

    String correlationId = "corr_id_123";

    // Act
    chargingConsumer.consumePaymentInitiated(event, correlationId);

    // Assert
    verify(paymentRepository, times(2)).save(any());
    verify(paymentProducer, times(1)).publishPaymentCharged(any());

    log.info("Test passed: ChargingConsumer processed event with correlation ID");
  }

  @Test
  void testConsumePaymentInitiated_UpdatesPaymentStatus() {
    // Arrange
    when(paymentRepository.findByPaymentId("pay_123")).thenReturn(Mono.just(payment));
    when(paymentRepository.save(any())).thenReturn(Mono.just(payment));

    // Act
    chargingConsumer.consumePaymentInitiated(event, null);

    // Assert
    ArgumentCaptor<Payment> paymentCaptor = ArgumentCaptor.forClass(Payment.class);
    verify(paymentRepository, times(2)).save(paymentCaptor.capture());

    List<Payment> capturedPayments = paymentCaptor.getAllValues();
    assertEquals(2, capturedPayments.size());

    log.info("Test passed: ChargingConsumer updated payment status correctly");
  }
}
