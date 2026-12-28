package com.ecommerce.project.controller;

import com.ecommerce.project.config.TestcontainersConfiguration;
import com.ecommerce.project.security.jwt.JwtUtils;
import com.ecommerce.project.security.request.LoginRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class AuthIntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    JwtUtils jwtUtils;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newHttpClient();

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    @Test
    void signinWithSeedAdminCredentialsReturnsJwt() throws Exception {
        LoginRequest req = new LoginRequest()
                .setUsername("admin")
                .setPassword("adminPass");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/api/auth/signin"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(req)))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertNotNull(response.body());
    }

    @Test
    void signinWithWrongPasswordReturns401() throws Exception {
        LoginRequest req = new LoginRequest()
                .setUsername("admin")
                .setPassword("wrong");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/api/auth/signin"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(req)))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(401, response.statusCode());
    }

    @Test
    void signinWithNonExistentUserReturns401() throws Exception {
        LoginRequest req = new LoginRequest()
                .setUsername("nobody")
                .setPassword("whatever");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/api/auth/signin"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(req)))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(401, response.statusCode());
    }

    /**
     * The OAuth2 redirect page has only the cookies the success handler set, so it
     * calls GET /api/auth/user to learn who it is — same body as a signin. The
     * cookie is minted here rather than by signing in: sign-ins are capped at five
     * a minute per IP and the tests sharing this context already use them all.
     */
    @Test
    void currentUserReturnsTheSigninShapeForACookieSession() throws Exception {
        String cookie = jwtUtils.getJwtCookieName() + "=" + jwtUtils.generateTokenFromUsername("admin");

        HttpResponse<String> response = httpClient.send(HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/api/auth/user"))
                .header("Cookie", cookie)
                .GET()
                .build(), HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        JsonNode body = objectMapper.readTree(response.body());
        assertEquals(1, body.get("id").asLong());
        assertEquals("admin", body.get("username").asText());
        assertTrue(body.hasNonNull("email"));
        assertTrue(body.get("roles").toString().contains("ROLE_ADMIN"));
        assertTrue(body.has("phone") && body.has("avatarUrl"), "same fields the signin response stores in auth");
    }

    @Test
    void currentUserWithoutASessionReturns401() throws Exception {
        HttpResponse<String> response = httpClient.send(HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/api/auth/user"))
                .GET()
                .build(), HttpResponse.BodyHandlers.ofString());

        assertEquals(401, response.statusCode());
    }
}
