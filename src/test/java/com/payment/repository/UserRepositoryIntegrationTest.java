package com.payment.repository;

import com.payment.AbstractIntegrationTest;
import com.payment.models.Role;
import com.payment.models.User;
import com.payment.repositories.UserRepository;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Set;

import reactor.test.StepVerifier;

/**
 * Integration tests for {@link UserRepository} against a real Postgres instance.
 *
 * <p>Exercises the {@code users.roles} native array column and {@link
 * com.payment.config.RoleArrayConverters}, which replaced the JPA {@code user_roles} join table
 * (see {@code V009__migrate_roles_to_array_column.sql}) - R2DBC has no equivalent to
 * {@code @ElementCollection}, so this is the only coverage that would catch a broken converter.
 *
 * @author orvigas@gmail.com
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class UserRepositoryIntegrationTest extends AbstractIntegrationTest {

  @Autowired
  private UserRepository userRepository;

  private User newUser(String username, Set<Role> roles) {
    User user = new User();
    user.setUsername(username);
    user.setEmail(username + "@example.com");
    user.setPasswordHash("hash");
    user.setRoles(roles);
    return user;
  }

  @Test
  void rolesRoundTripThroughTheArrayColumn() {
    User user = newUser("roles_" + System.nanoTime(), Set.of(Role.USER, Role.ADMIN));

    StepVerifier.create(userRepository.save(user)
            .flatMap(saved -> userRepository.findByUsername(saved.getUsername())))
        .assertNext(found -> Assertions.assertEquals(Set.of(Role.USER, Role.ADMIN), found.getRoles()))
        .verifyComplete();
  }

  @Test
  void userWithASingleRolePersistsCorrectly() {
    User user = newUser("single_role_" + System.nanoTime(), Set.of(Role.USER));

    StepVerifier.create(userRepository.save(user)
            .flatMap(saved -> userRepository.findByUsername(saved.getUsername())))
        .assertNext(found -> Assertions.assertEquals(Set.of(Role.USER), found.getRoles()))
        .verifyComplete();
  }

  @Test
  void findByUsernameReturnsEmptyForUnknownUser() {
    StepVerifier.create(userRepository.findByUsername("no-such-user"))
        .verifyComplete();
  }
}
