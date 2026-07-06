package com.payment.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * R2DBC entity representing a payment transaction, mapped to the {@code payments} table.
 *
 * <p>A payment transitions through the following statuses: PENDING &rarr; PROCESSING &rarr;
 * COMPLETED, with optional REFUNDED or FAILED states for terminal conditions.
 *
 * <p>{@code status} maps to a plain {@code VARCHAR} column with a {@code CHECK} constraint (see
 * {@code V010__convert_payment_status_to_varchar.sql}), not a native Postgres enum type -
 * Spring Data R2DBC pre-declares each bind parameter's wire type independently of any
 * driver-level codec, so a native enum column's codec is never actually consulted and every
 * insert/update fails. VARCHAR with a CHECK constraint gives the same "invalid values rejected by
 * the database" guarantee without fighting that gap.
 *
 * <p>{@code paymentId} is assigned by the application, not the database, before the first save.
 * Spring Data R2DBC normally decides insert-vs-update by checking whether the {@code @Id} field
 * is null, which would misread every save of a fresh payment as an update. Implementing
 * {@link Persistable} and tracking "new" through which constructor built the instance - the
 * no-args constructor for payments created in this process, the {@link PersistenceCreator}
 * constructor when a row is read back from the database - avoids that. That same {@code isNew()}
 * flag also drives {@code createdAt}/{@code updatedAt}: {@link R2dbcAuditingConfig} enables
 * auditing, so both timestamps are set automatically on insert and {@code updatedAt} alone is
 * refreshed on every subsequent save - the R2DBC equivalent of Hibernate's
 * {@code @PrePersist}/{@code @PreUpdate} callbacks.
 *
 * @author orvigas@gmail.com
 */
@Table("payments")
@Getter
@Setter
@ToString
public class Payment implements Persistable<String> {

  @Id
  @Column("payment_id")
  private String paymentId;

  @Column("user_id")
  private String userId;

  private BigDecimal amount;

  private String currency;

  private String merchant;

  private PaymentStatus status;

  private String description;

  @CreatedDate
  @Column("created_at")
  private LocalDateTime createdAt;

  @LastModifiedDate
  @Column("updated_at")
  private LocalDateTime updatedAt;

  @Column("completed_at")
  private LocalDateTime completedAt;

  @Transient
  private final boolean isNew;

  /**
   * Creates a new payment in PENDING status, not yet persisted. {@code createdAt}/{@code
   * updatedAt} are left null here - the auditing listener fills them in on save.
   */
  public Payment() {
    this.paymentId = UUID.randomUUID().toString();
    this.status = PaymentStatus.PENDING;
    this.isNew = true;
  }

  /**
   * Reconstructs a payment already stored in the database. Used by the R2DBC mapping layer when
   * reading a row - application code should use the no-args constructor instead.
   */
  @PersistenceCreator
  public Payment(String paymentId, String userId, BigDecimal amount, String currency, String merchant,
      PaymentStatus status, String description, LocalDateTime createdAt, LocalDateTime updatedAt,
      LocalDateTime completedAt) {
    this.paymentId = paymentId;
    this.userId = userId;
    this.amount = amount;
    this.currency = currency;
    this.merchant = merchant;
    this.status = status;
    this.description = description;
    this.createdAt = createdAt;
    this.updatedAt = updatedAt;
    this.completedAt = completedAt;
    this.isNew = false;
  }

  @Override
  public String getId() {
    return paymentId;
  }

  @Override
  public boolean isNew() {
    return isNew;
  }
}
