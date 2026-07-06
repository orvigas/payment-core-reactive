package com.payment.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.r2dbc.config.EnableR2dbcAuditing;

/**
 * Enables {@code @CreatedDate}/{@code @LastModifiedDate} auditing for R2DBC entities.
 *
 * <p>R2DBC has no lifecycle callbacks like Hibernate's {@code @PrePersist}/{@code @PreUpdate}, so
 * {@link com.payment.models.Payment#createdAt}/{@code updatedAt} and their {@link
 * com.payment.models.User} equivalents rely on this instead - it stamps both fields on insert and
 * refreshes {@code updatedAt} alone on every later save, based on each entity's {@code isNew()}.
 *
 * @author orvigas@gmail.com
 */
@Configuration
@EnableR2dbcAuditing
public class R2dbcAuditingConfig {
}
