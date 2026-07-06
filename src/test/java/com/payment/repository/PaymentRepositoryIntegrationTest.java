package com.payment.repository;

import com.payment.AbstractIntegrationTest;
import com.payment.models.Payment;
import com.payment.models.PaymentStatus;
import com.payment.models.Role;
import com.payment.models.User;
import com.payment.repositories.PaymentRepository;
import com.payment.repositories.UserRepository;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.Set;

import reactor.test.StepVerifier;

/**
 * Integration tests for {@link PaymentRepository} against a real Postgres instance.
 *
 * <p>Uses a full application context (not a {@code @DataR2dbcTest} slice) because the two things
 * this covers - {@link Payment}'s {@code Persistable} implementation actually inserting rather
 * than silently no-op updating a fresh payment with an application-assigned UUID id, and the
 * native {@code payment_status} Postgres enum round-tripping through the {@code EnumCodec} - both
 * depend on {@code R2dbcConnectionFactoryConfig} and the Flyway-managed schema, neither of which
 * a slice test is guaranteed to load.
 *
 * @author orvigas@gmail.com
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class PaymentRepositoryIntegrationTest extends AbstractIntegrationTest {

  @Autowired
  private PaymentRepository paymentRepository;

  @Autowired
  private UserRepository userRepository;

  /**
   * Seeds a real user and returns a payment owned by it. {@code payments.user_id} has a foreign
   * key to {@code users.user_id} (see {@code V008__add_payments_user_fk.sql}), enforced here for
   * real since this test runs against Postgres rather than the H2 profile the JPA-era suite used.
   */
  private Payment newPayment() {
    User user = new User();
    user.setUsername("payment_test_" + System.nanoTime());
    user.setEmail(user.getUsername() + "@example.com");
    user.setPasswordHash("hash");
    user.setRoles(Set.of(Role.USER));
    User savedUser = userRepository.save(user).block();
    Assertions.assertNotNull(savedUser);

    Payment payment = new Payment();
    payment.setUserId(savedUser.getUserId());
    payment.setAmount(new BigDecimal("42.50"));
    payment.setCurrency("USD");
    payment.setMerchant("test-merchant");
    payment.setDescription("repository test");
    return payment;
  }

  @Test
  void savingANewPaymentInsertsRatherThanUpdates() {
    Payment payment = newPayment();

    StepVerifier.create(paymentRepository.save(payment))
        .assertNext(saved -> {
          Assertions.assertEquals(payment.getPaymentId(), saved.getPaymentId());
          Assertions.assertNotNull(saved.getCreatedAt());
          Assertions.assertNotNull(saved.getUpdatedAt());
        })
        .verifyComplete();

    StepVerifier.create(paymentRepository.findByPaymentId(payment.getPaymentId()))
        .assertNext(found -> Assertions.assertEquals(PaymentStatus.PENDING, found.getStatus()))
        .verifyComplete();
  }

  @Test
  void savingAPaymentLoadedFromTheDatabaseUpdatesTheExistingRow() {
    Payment payment = newPayment();
    Payment saved = paymentRepository.save(payment).block();
    Assertions.assertNotNull(saved);

    Payment loaded = paymentRepository.findByPaymentId(saved.getPaymentId()).block();
    Assertions.assertNotNull(loaded);
    loaded.setStatus(PaymentStatus.COMPLETED);

    StepVerifier.create(paymentRepository.save(loaded))
        .assertNext(updated -> Assertions.assertEquals(PaymentStatus.COMPLETED, updated.getStatus()))
        .verifyComplete();

    // Still exactly one row for this payment ID - a broken isNew() would have inserted a
    // second one instead of updating.
    StepVerifier.create(paymentRepository.findByPaymentId(saved.getPaymentId()))
        .assertNext(found -> Assertions.assertEquals(PaymentStatus.COMPLETED, found.getStatus()))
        .verifyComplete();
  }

  @Test
  void everyPaymentStatusRoundTripsThroughTheNativeEnumColumn() {
    for (PaymentStatus status : PaymentStatus.values()) {
      Payment payment = newPayment();
      payment.setStatus(status);

      StepVerifier.create(paymentRepository.save(payment)
              .then(paymentRepository.findByPaymentId(payment.getPaymentId())))
          .assertNext(found -> Assertions.assertEquals(status, found.getStatus()))
          .verifyComplete();
    }
  }
}
