package com.payment.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.r2dbc.convert.R2dbcCustomConversions;
import org.springframework.data.r2dbc.dialect.DialectResolver;
import org.springframework.data.r2dbc.dialect.R2dbcDialect;

import io.r2dbc.spi.ConnectionFactory;

import com.payment.config.RoleArrayConverters.RolesReadingConverter;
import com.payment.config.RoleArrayConverters.RolesWritingConverter;

/**
 * Registers the {@code Set<Role>} &lt;-&gt; {@code String[]} converters {@code users.roles}
 * needs, on top of Spring Boot's own {@code spring.r2dbc.*}-driven {@link ConnectionFactory}
 * autoconfiguration (including pooling via {@code spring.r2dbc.pool.*}).
 *
 * <p>This used to also hand-build the {@link ConnectionFactory} to register an {@code EnumCodec}
 * for the native {@code payment_status} Postgres enum column. That approach doesn't actually
 * work: Spring Data R2DBC pre-declares each bind parameter's wire type independently of any
 * driver-level codec registration, so the codec was never consulted and every insert/update
 * failed. See {@code V010__convert_payment_status_to_varchar.sql}, which moved that column to
 * {@code VARCHAR} with a {@code CHECK} constraint instead - a column type Spring Data R2DBC's
 * automatic SQL generation already handles correctly by default, with the same database-level
 * integrity guarantee.
 *
 * @author orvigas@gmail.com
 */
@Configuration
public class R2dbcConnectionFactoryConfig {

  /**
   * Registers the {@code Set<Role>} &lt;-&gt; {@code String[]} converters for the {@code
   * users.roles} array column, on top of the dialect's own built-in converters.
   *
   * @param connectionFactory Boot's autoconfigured connection factory, used only to resolve the dialect
   * @return the custom conversions used by the R2DBC mapping context
   */
  @Bean
  public R2dbcCustomConversions r2dbcCustomConversions(ConnectionFactory connectionFactory) {
    R2dbcDialect dialect = DialectResolver.getDialect(connectionFactory);
    return R2dbcCustomConversions.of(dialect, new RolesReadingConverter(), new RolesWritingConverter());
  }
}
