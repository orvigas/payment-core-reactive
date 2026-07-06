package com.payment.controllers;

import com.payment.AbstractIntegrationTest;
import com.payment.contracts.LoginRequest;
import com.payment.contracts.LoginResponse;
import com.payment.models.Role;
import com.payment.models.User;
import com.payment.repositories.UserRepository;
import java.util.Set;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class AuthControllerTest extends AbstractIntegrationTest {

  private static final String TEST_PASSWORD = "correct-horse-battery-staple";

  @Autowired
  private WebTestClient webTestClient;

  @Autowired
  private UserRepository userRepository;

  @Autowired
  private PasswordEncoder passwordEncoder;

  @BeforeEach
  void seedTestUser() {
    seedUser("test_user", "test_user@example.com", TEST_PASSWORD);
  }

  private void seedUser(String username, String email, String password) {
    userRepository.findByUsername(username)
        .switchIfEmpty(userRepository.save(newUser(username, email, password)))
        .block();
  }

  private User newUser(String username, String email, String password) {
    User user = new User();
    user.setUsername(username);
    user.setEmail(email);
    user.setPasswordHash(passwordEncoder.encode(password));
    user.setRoles(Set.of(Role.USER));
    return user;
  }

  @Test
  void testLoginSuccess() {
    LoginRequest request = new LoginRequest("test_user", TEST_PASSWORD);

    webTestClient.post().uri("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(request)
        .exchange()
        .expectStatus().isOk()
        .expectBody()
        .jsonPath("$.accessToken").isNotEmpty()
        .jsonPath("$.tokenType").isEqualTo("Bearer")
        .jsonPath("$.expiresIn").isEqualTo(3600);
  }

  @Test
  void testLoginWithWrongPassword() {
    LoginRequest request = new LoginRequest("test_user", "not-the-password");

    webTestClient.post().uri("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(request)
        .exchange()
        .expectStatus().isUnauthorized();
  }

  @Test
  void testLoginWithUnknownUsername() {
    LoginRequest request = new LoginRequest("no_such_user", TEST_PASSWORD);

    webTestClient.post().uri("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(request)
        .exchange()
        .expectStatus().isUnauthorized();
  }

  @Test
  void testLoginSuccessReturnsRefreshToken() {
    LoginRequest request = new LoginRequest("test_user", TEST_PASSWORD);

    webTestClient.post().uri("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(request)
        .exchange()
        .expectStatus().isOk()
        .expectBody()
        .jsonPath("$.refreshToken").isNotEmpty()
        .jsonPath("$.tokenType").isEqualTo("Bearer");
  }

  @Test
  void testLoginSuccessResponseStructure() {
    LoginRequest request = new LoginRequest("test_user", TEST_PASSWORD);

    webTestClient.post().uri("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(request)
        .exchange()
        .expectStatus().isOk()
        .expectBody()
        .jsonPath("$.accessToken").exists()
        .jsonPath("$.refreshToken").exists()
        .jsonPath("$.tokenType").exists()
        .jsonPath("$.expiresIn").exists()
        .jsonPath("$.userId").exists();
  }

  @Test
  void testLoginFailureDoesNotReturnToken() {
    LoginRequest request = new LoginRequest("test_user", "wrong_password");

    webTestClient.post().uri("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(request)
        .exchange()
        .expectStatus().isUnauthorized()
        .expectBody()
        .jsonPath("$.accessToken").doesNotExist();
  }

  @Test
  void testLoginWithSpecialCharactersInPassword() {
    String specialPassword = "p@ssw0rd!#$%";
    seedUser("special_user", "special@example.com", specialPassword);

    LoginRequest request = new LoginRequest("special_user", specialPassword);

    webTestClient.post().uri("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(request)
        .exchange()
        .expectStatus().isOk()
        .expectBody()
        .jsonPath("$.accessToken").isNotEmpty();
  }

  @Test
  void testRefreshTokenMissingHeaderReturnsUnauthorized() {
    webTestClient.post().uri("/api/v1/auth/refresh")
        .exchange()
        .expectStatus().isUnauthorized();
  }

  @Test
  void testRefreshTokenWithValidAccessTokenIssuesNewOne() {
    LoginRequest request = new LoginRequest("test_user", TEST_PASSWORD);

    var loginResponse = webTestClient.post().uri("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(request)
        .exchange()
        .expectStatus().isOk()
        .expectBody(LoginResponse.class)
        .returnResult()
        .getResponseBody();

    Assertions.assertNotNull(loginResponse);

    webTestClient.post().uri("/api/v1/auth/refresh")
        .header("Authorization", "Bearer " + loginResponse.refreshToken())
        .exchange()
        .expectStatus().isOk()
        .expectBody()
        .jsonPath("$.accessToken").isNotEmpty();
  }
}
