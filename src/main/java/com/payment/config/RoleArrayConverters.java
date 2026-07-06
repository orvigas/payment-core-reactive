package com.payment.config;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.core.convert.converter.Converter;
import org.springframework.data.convert.ReadingConverter;
import org.springframework.data.convert.WritingConverter;
import org.springframework.lang.NonNull;

import com.payment.models.Role;

/**
 * Converters between {@code User.roles} and the native {@code roles VARCHAR(20)[]} Postgres
 * column (see {@code V009__migrate_roles_to_array_column.sql}).
 *
 * <p>R2DBC has no equivalent to JPA's {@code @ElementCollection}, so the former {@code
 * user_roles} join table was folded into a single array column on {@code users}. r2dbc-postgresql
 * already knows how to bind {@code String[]} natively; these converters just bridge that to the
 * {@code Set<Role>} the rest of the codebase works with.
 *
 * @author orvigas@gmail.com
 */
public final class RoleArrayConverters {

  private RoleArrayConverters() {
  }

  /** Converts the array read back from the {@code roles} column into a {@code Set<Role>}. */
  @ReadingConverter
  public static class RolesReadingConverter implements Converter<String[], Set<Role>> {
    @Override
    public Set<Role> convert(@NonNull String[] source) {
      Set<Role> roles = new LinkedHashSet<>();
      Arrays.stream(source).map(Role::valueOf).forEach(roles::add);
      return roles;
    }
  }

  /** Converts a {@code Set<Role>} into the {@code String[]} written to the {@code roles} column. */
  @WritingConverter
  public static class RolesWritingConverter implements Converter<Set<Role>, String[]> {
    @Override
    public String[] convert(@NonNull Set<Role> source) {
      return source.stream().map(Enum::name).toArray(String[]::new);
    }
  }
}
