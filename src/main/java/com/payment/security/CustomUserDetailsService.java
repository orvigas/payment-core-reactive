package com.payment.security;

import com.payment.repositories.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import reactor.core.publisher.Mono;

/**
 * Loads {@link com.payment.models.User} principals for Spring Security's reactive authentication
 * manager, backed by {@link UserRepository}.
 *
 * @author orvigas@gmail.com
 */
@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements ReactiveUserDetailsService {

  private final UserRepository userRepository;

  /**
   * Loads a user by username for authentication.
   *
   * @param username the login username
   * @return a Mono emitting the matching user details, or erroring with
   *         {@link UsernameNotFoundException} if none exists
   */
  @Override
  public Mono<UserDetails> findByUsername(String username) {
    return userRepository.findByUsername(username)
        .cast(UserDetails.class)
        .switchIfEmpty(Mono.error(new UsernameNotFoundException("User not found: " + username)));
  }
}
