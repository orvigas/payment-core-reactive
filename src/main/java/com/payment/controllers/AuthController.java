package com.payment.controllers;

import com.payment.contracts.LoginRequest;
import com.payment.contracts.LoginResponse;
import com.payment.errors.InvalidCredentialsException;
import com.payment.models.User;
import com.payment.security.JwtTokenProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.*;

import reactor.core.publisher.Mono;

/**
 * Manages user authentication and JWT token lifecycle.
 * Provides login and token refresh endpoints.
 *
 * @author orvigas@gmail.com
 */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Authentication", description = "Authentication and token management endpoints")
public class AuthController {

  private final ReactiveAuthenticationManager authenticationManager;
  private final JwtTokenProvider tokenProvider;

  /**
   * Authenticates a user and issues JWT access and refresh tokens.
   *
   * @param request login request containing username and password
   * @return a Mono emitting the LoginResponse with access and refresh tokens
   */
  @PostMapping("/login")
  @Operation(summary = "Login and get JWT token")
  public Mono<ResponseEntity<LoginResponse>> login(@Valid @RequestBody LoginRequest request) {
    log.info("Login attempt for username: {}", request.username());

    return authenticationManager
        .authenticate(new UsernamePasswordAuthenticationToken(request.username(), request.password()))
        // Same message for "unknown username" and "wrong password" so the response
        // can't be used to enumerate valid usernames.
        .onErrorMap(AuthenticationException.class,
            ex -> new InvalidCredentialsException("Invalid username or password"))
        .map(Authentication::getPrincipal)
        .cast(User.class)
        .map(user -> {
          String accessToken = tokenProvider.generateToken(user.getUserId());
          String refreshToken = tokenProvider.generateRefreshToken(user.getUserId());
          return new LoginResponse(accessToken, refreshToken, "Bearer", 3600, user.getUserId());
        })
        .map(response -> ResponseEntity.status(HttpStatus.OK).body(response));
  }

  /**
   * Refreshes an access token using a valid refresh token.
   *
   * @param authHeader the Authorization header containing "Bearer &lt;refresh-token&gt;", or
   *                   null if the caller omitted it entirely
   * @return LoginResponse with a new access token, or 401 Unauthorized if refresh token is invalid
   */
  @PostMapping("/refresh")
  @Operation(summary = "Refresh access token")
  public ResponseEntity<LoginResponse> refreshToken(
      @RequestHeader(value = "Authorization", required = false) String authHeader) {

    if (authHeader == null || !authHeader.startsWith("Bearer ")) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    String refreshToken = authHeader.substring("Bearer ".length());

    if (!tokenProvider.isTokenValid(refreshToken)) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    String userId = tokenProvider.getUserIdFromToken(refreshToken);
    String newAccessToken = tokenProvider.generateToken(userId);

    LoginResponse response = new LoginResponse(
        newAccessToken,
        refreshToken,
        "Bearer",
        3600,
        userId);

    return ResponseEntity.ok(response);
  }
}
