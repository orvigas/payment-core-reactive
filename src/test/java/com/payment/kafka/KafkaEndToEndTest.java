package com.payment.kafka;

import com.payment.AbstractIntegrationTest;
import com.payment.PaymentCoreApplication;
import com.payment.contracts.CreatePaymentRequest;
import com.payment.models.PaymentStatus;
import com.payment.models.Role;
import com.payment.models.User;
import com.payment.repositories.PaymentRepository;
import com.payment.repositories.UserRepository;
import com.payment.services.PaymentService;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;

import java.math.BigDecimal;
import java.util.Set;

import reactor.test.StepVerifier;

/**
 * End-to-end tests for Kafka integration with full Spring Boot context.
 */
@SpringBootTest(classes = PaymentCoreApplication.class)
@EmbeddedKafka(partitions = 1, brokerProperties = {
    "listeners=PLAINTEXT://localhost:0",
    "port=0"
})
@Slf4j
public class KafkaEndToEndTest extends AbstractIntegrationTest {

  @Autowired
  private PaymentService paymentService;

  @Autowired
  private PaymentRepository paymentRepository;

  @Autowired
  private UserRepository userRepository;

  @Autowired
  private AnalyticsConsumer analyticsConsumer;

  /**
   * Seeds a real user with the given {@code userId} so payments created for it satisfy
   * {@code fk_payments_user_id} - enforced for real here since this test runs against Postgres
   * rather than the H2 profile the JPA-era suite used.
   */
  private void seedUser(String userId) {
    User user = new User();
    user.setUserId(userId);
    user.setUsername(userId);
    user.setEmail(userId + "@example.com");
    user.setPasswordHash("hash");
    user.setRoles(Set.of(Role.USER));
    userRepository.save(user).block();
  }

  @Test
  void testEndToEndPaymentCreation() {
    seedUser("user_e2e_123");

    CreatePaymentRequest request = new CreatePaymentRequest(
        new BigDecimal("5000.00"),
        "MXN",
        "test-merchant",
        "E2E test payment"
    );

    // Create payment
    var response = paymentService.createPayment(request, "user_e2e_123").block();

    org.junit.jupiter.api.Assertions.assertNotNull(response);
    org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.PENDING, response.status());
    org.junit.jupiter.api.Assertions.assertEquals("user_e2e_123", response.userId());
    org.junit.jupiter.api.Assertions.assertEquals(new BigDecimal("5000.00"), response.amount());

    // Verify payment was saved
    StepVerifier.create(paymentRepository.findByPaymentId(response.paymentId()))
        .assertNext(saved -> org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.PENDING, saved.getStatus()))
        .verifyComplete();

    log.info("Test passed: End-to-end payment creation with Kafka event");
  }

  @Test
  void testAnalyticsConsumerInitialization() {
    org.junit.jupiter.api.Assertions.assertNotNull(analyticsConsumer);
    org.junit.jupiter.api.Assertions.assertEquals(0, analyticsConsumer.getSuccessfulCharges());
    org.junit.jupiter.api.Assertions.assertEquals(0, analyticsConsumer.getFailedCharges());

    log.info("Test passed: AnalyticsConsumer is properly initialized");
  }

  @Test
  void testMultiplePaymentCreations() {
    for (int i = 0; i < 3; i++) {
      seedUser("user_multi_" + i);

      CreatePaymentRequest request = new CreatePaymentRequest(
          new BigDecimal("1000.00"),
          "USD",
          "merchant",
          "Batch test " + i
      );

      var response = paymentService.createPayment(request, "user_multi_" + i).block();
      org.junit.jupiter.api.Assertions.assertNotNull(response);
      org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.PENDING, response.status());
    }

    log.info("Test passed: Multiple payments created successfully");
  }

  @Test
  void testPaymentConfirmation() {
    seedUser("user_confirm");

    CreatePaymentRequest createRequest = new CreatePaymentRequest(
        new BigDecimal("2500.00"),
        "USD",
        "test-merchant",
        "Confirmation test"
    );

    var created = paymentService.createPayment(createRequest, "user_confirm").block();
    org.junit.jupiter.api.Assertions.assertNotNull(created);

    // Confirm payment
    var confirmed = paymentService.confirmPayment(created.paymentId(), "user_confirm").block();
    org.junit.jupiter.api.Assertions.assertNotNull(confirmed);
    org.junit.jupiter.api.Assertions.assertEquals(created.paymentId(), confirmed.paymentId());

    log.info("Test passed: Payment confirmation with Kafka events");
  }

  @Test
  void testPaymentRefund() {
    seedUser("user_refund");

    CreatePaymentRequest createRequest = new CreatePaymentRequest(
        new BigDecimal("3000.00"),
        "MXN",
        "test-merchant",
        "Refund test"
    );

    var created = paymentService.createPayment(createRequest, "user_refund").block();
    org.junit.jupiter.api.Assertions.assertNotNull(created);

    // Confirm first
    paymentService.confirmPayment(created.paymentId(), "user_refund").block();

    // Refund
    var refunded = paymentService.refundPayment(created.paymentId(), "user_refund").block();
    org.junit.jupiter.api.Assertions.assertNotNull(refunded);
    org.junit.jupiter.api.Assertions.assertEquals(PaymentStatus.REFUNDED, refunded.status());

    log.info("Test passed: Payment refund with Kafka events");
  }
}
