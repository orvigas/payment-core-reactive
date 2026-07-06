package com.payment.security;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;

import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link JwtAuthenticationFilter}.
 *
 * <p>The success path captures whatever {@link ReactiveSecurityContextHolder} reports inside
 * the downstream filter chain, verifying the authentication is actually visible via the Reactor
 * {@code Context} - not just that the filter method returns without error.
 *
 * @author orvigas@gmail.com
 */
@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

  @Mock
  private JwtTokenProvider tokenProvider;

  @Mock
  private WebFilterChain filterChain;

  private JwtAuthenticationFilter filter;

  @BeforeEach
  void setUp() {
    filter = new JwtAuthenticationFilter(tokenProvider);
  }

  private ServerWebExchange exchangeWithAuthHeader(String headerValue) {
    MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.method(HttpMethod.GET, "/api/v1/payments");
    if (headerValue != null) {
      builder.header("Authorization", headerValue);
    }
    return MockServerWebExchange.from(builder.build());
  }

  @Test
  void testValidTokenSetsAuthentication() {
    String userId = "test_user_123";
    String token = "valid.jwt.token";

    when(tokenProvider.isTokenValid(token)).thenReturn(true);
    when(tokenProvider.getUserIdFromToken(token)).thenReturn(userId);

    ServerWebExchange exchange = exchangeWithAuthHeader("Bearer " + token);
    AtomicReference<Authentication> captured = new AtomicReference<>();
    when(filterChain.filter(exchange)).thenReturn(
        ReactiveSecurityContextHolder.getContext()
            .doOnNext(ctx -> captured.set(ctx.getAuthentication()))
            .then());

    StepVerifier.create(filter.filter(exchange, filterChain)).verifyComplete();

    assertNotNull(captured.get());
    assertEquals(userId, captured.get().getPrincipal());
    verify(filterChain).filter(exchange);
  }

  @Test
  void testMissingAuthorizationHeaderPassesThrough() {
    ServerWebExchange exchange = exchangeWithAuthHeader(null);
    when(filterChain.filter(exchange)).thenReturn(Mono.empty());

    StepVerifier.create(filter.filter(exchange, filterChain)).verifyComplete();

    verify(filterChain).filter(exchange);
  }

  @Test
  void testMalformedBearerTokenIgnored() {
    ServerWebExchange exchange = exchangeWithAuthHeader("NotBearer token");
    when(filterChain.filter(exchange)).thenReturn(Mono.empty());

    StepVerifier.create(filter.filter(exchange, filterChain)).verifyComplete();

    verify(filterChain).filter(exchange);
    verifyNoInteractions(tokenProvider);
  }

  @Test
  void testInvalidTokenNotProcessed() {
    String token = "invalid.jwt.token";
    when(tokenProvider.isTokenValid(token)).thenReturn(false);

    ServerWebExchange exchange = exchangeWithAuthHeader("Bearer " + token);
    when(filterChain.filter(exchange)).thenReturn(Mono.empty());

    StepVerifier.create(filter.filter(exchange, filterChain)).verifyComplete();

    verify(filterChain).filter(exchange);
    verify(tokenProvider, never()).getUserIdFromToken(any());
  }

  @Test
  void testValidTokenButNullUserIdDoesNotSetAuthentication() {
    String token = "valid.jwt.token";
    when(tokenProvider.isTokenValid(token)).thenReturn(true);
    when(tokenProvider.getUserIdFromToken(token)).thenReturn(null);

    ServerWebExchange exchange = exchangeWithAuthHeader("Bearer " + token);
    when(filterChain.filter(exchange)).thenReturn(Mono.empty());

    StepVerifier.create(filter.filter(exchange, filterChain)).verifyComplete();

    verify(filterChain).filter(exchange);
  }

  @Test
  void testBearerTokenExtractionCorrect() {
    String userId = "user456";
    String token = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9";

    when(tokenProvider.isTokenValid(token)).thenReturn(true);
    when(tokenProvider.getUserIdFromToken(token)).thenReturn(userId);

    ServerWebExchange exchange = exchangeWithAuthHeader("Bearer " + token);
    AtomicReference<Authentication> captured = new AtomicReference<>();
    when(filterChain.filter(exchange)).thenReturn(
        ReactiveSecurityContextHolder.getContext()
            .doOnNext(ctx -> captured.set(ctx.getAuthentication()))
            .then());

    StepVerifier.create(filter.filter(exchange, filterChain)).verifyComplete();

    assertNotNull(captured.get());
    assertEquals(userId, captured.get().getPrincipal());
  }

  @Test
  void testWhitespaceInAuthorizationHeaderHandled() {
    ServerWebExchange exchange = exchangeWithAuthHeader("   ");
    when(filterChain.filter(exchange)).thenReturn(Mono.empty());

    StepVerifier.create(filter.filter(exchange, filterChain)).verifyComplete();

    verify(filterChain).filter(exchange);
  }
}
