package com.payment.config;

import java.util.Arrays;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.authentication.UserDetailsRepositoryReactiveAuthenticationManager;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import com.payment.security.JwtAuthenticationFilter;
import com.payment.security.JwtTokenProvider;

import lombok.RequiredArgsConstructor;

/**
 * Configures Spring Security's reactive (WebFlux) chain with stateless JWT-based authentication.
 * Enables CORS, disables session creation, and applies the JWT filter for token validation.
 *
 * @author orvigas@gmail.com
 */
@Configuration
@EnableWebFluxSecurity
@RequiredArgsConstructor
public class SecurityConfig {

  private final JwtTokenProvider tokenProvider;

  @Bean
  public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
  }

  /**
   * Builds the reactive authentication manager AuthController uses to validate login
   * credentials, backed by {@link ReactiveUserDetailsService} and the password encoder above.
   *
   * @param userDetailsService loads users by username
   * @param passwordEncoder verifies the submitted password against the stored BCrypt hash
   * @return the application's ReactiveAuthenticationManager
   */
  @Bean
  public ReactiveAuthenticationManager reactiveAuthenticationManager(
      ReactiveUserDetailsService userDetailsService, PasswordEncoder passwordEncoder) {
    UserDetailsRepositoryReactiveAuthenticationManager manager =
        new UserDetailsRepositoryReactiveAuthenticationManager(userDetailsService);
    manager.setPasswordEncoder(passwordEncoder);
    return manager;
  }

  /**
   * Builds the WebFlux security filter chain with JWT authentication and CORS support.
   *
   * @param http the ServerHttpSecurity builder
   * @return configured SecurityWebFilterChain
   */
  @Bean
  public SecurityWebFilterChain springSecurityFilterChain(ServerHttpSecurity http) {
    http
        .csrf(ServerHttpSecurity.CsrfSpec::disable) // Disable CSRF for stateless JWT auth
        .authorizeExchange(exchanges -> exchanges
            // Public endpoints (no auth required)
            .pathMatchers("/actuator/health").permitAll()
            .pathMatchers("/actuator/prometheus").permitAll()
            .pathMatchers("/swagger-ui/**").permitAll()
            .pathMatchers("/v3/api-docs/**").permitAll()
            .pathMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
            .pathMatchers(HttpMethod.POST, "/api/v1/auth/refresh").permitAll()

            // Protected endpoints (auth required)
            .pathMatchers(HttpMethod.POST, "/api/v1/payments").authenticated()
            .pathMatchers(HttpMethod.GET, "/api/v1/payments/**").authenticated()
            .pathMatchers(HttpMethod.PUT, "/api/v1/payments/**").authenticated()

            // Default: require authentication
            .anyExchange().authenticated())
        .cors(cors -> cors.configurationSource(corsConfigurationSource()))
        .addFilterAt(new JwtAuthenticationFilter(tokenProvider), SecurityWebFiltersOrder.AUTHENTICATION);

    return http.build();
  }

  /**
   * Provides CORS configuration for cross-origin requests.
   * Allows requests from localhost development environments.
   *
   * @return CorsConfigurationSource configured for payment service
   */
  @Bean
  public CorsConfigurationSource corsConfigurationSource() {
    CorsConfiguration configuration = new CorsConfiguration();
    configuration.setAllowedOrigins(Arrays.asList(
        "http://localhost:3000",
        "http://localhost:8080"));
    configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS"));
    configuration.setAllowedHeaders(List.of("*"));
    configuration.setAllowCredentials(true);

    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", configuration);
    return source;
  }
}
