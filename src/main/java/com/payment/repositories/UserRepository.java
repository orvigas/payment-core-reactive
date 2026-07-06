package com.payment.repositories;

import org.springframework.data.repository.reactive.ReactiveCrudRepository;

import com.payment.models.User;

import reactor.core.publisher.Mono;

/**
 * Spring Data R2DBC repository for {@link User} entities.
 *
 * @author orvigas@gmail.com
 */
public interface UserRepository extends ReactiveCrudRepository<User, Long> {

  /**
   * Finds a user by login username.
   *
   * @param username the login username
   * @return a Mono emitting the matching user, if any
   */
  Mono<User> findByUsername(String username);
}
