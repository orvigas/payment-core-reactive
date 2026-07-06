package com.payment.security;

import java.util.ArrayList;

import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;

/**
 * Extracts JWT tokens from Authorization headers and populates the reactive security context.
 * Runs once per request, ahead of Spring Security's own authentication filter.
 *
 * <p>There's no per-request thread to stash the authentication on, unlike the servlet filter this
 * replaced - it's written into the Reactor {@link reactor.util.context.Context} via
 * {@code contextWrite} so it's visible to everything downstream in this request's reactive chain,
 * including on a different worker thread if the chain hops one.
 *
 * @author orvigas@gmail.com
 */
@Slf4j
@RequiredArgsConstructor
public class JwtAuthenticationFilter implements WebFilter {

  private final JwtTokenProvider tokenProvider;

  private static final String BEARER_PREFIX = "Bearer ";
  private static final String AUTHORIZATION_HEADER = "Authorization";

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    String jwt = getJwtFromRequest(exchange.getRequest());

    if (!StringUtils.hasText(jwt) || !tokenProvider.isTokenValid(jwt)) {
      return chain.filter(exchange);
    }

    String userId = tokenProvider.getUserIdFromToken(jwt);
    if (userId == null) {
      return chain.filter(exchange);
    }

    UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
        userId,
        null,
        new ArrayList<>() // authorities (roles could go here)
    );

    log.debug("JWT authentication set for userId: {}", userId);

    return chain.filter(exchange)
        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authentication));
  }

  /**
   * Extracts the JWT token from the Authorization header.
   * Expects format: "Bearer &lt;token&gt;"
   *
   * @param request the HTTP request
   * @return the JWT token or null if not present or incorrectly formatted
   */
  private String getJwtFromRequest(ServerHttpRequest request) {
    String bearerToken = request.getHeaders().getFirst(AUTHORIZATION_HEADER);

    if (StringUtils.hasText(bearerToken) && bearerToken.startsWith(BEARER_PREFIX)) {
      return bearerToken.substring(BEARER_PREFIX.length());
    }

    return null;
  }
}
