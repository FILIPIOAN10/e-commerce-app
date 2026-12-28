package com.ecommerce.project.ratelimit;

import com.ecommerce.project.config.TestcontainersConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whose allowance a request spends when it arrives through the proxy. Needs a real
 * Tomcat, which is what reads X-Forwarded-For; the setting under test is taken from
 * the prod profile itself, so removing it there fails here.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
@DisplayName("Rate limit behind the production proxy")
class RateLimitClientAddressTest {

    private static final String FORWARD_HEADERS = "server.forward-headers-strategy";

    @DynamicPropertySource
    static void asInProduction(DynamicPropertyRegistry registry) throws IOException {
        String configured = PropertiesLoaderUtils
                .loadProperties(new ClassPathResource("application-prod.properties"))
                .getProperty(FORWARD_HEADERS, "none");
        registry.add(FORWARD_HEADERS, () -> configured);
    }

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private int attempt;

    @Test
    @DisplayName("each visitor has their own, and cannot get another by inventing an address")
    void limitFollowsTheVisitor() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(signInFrom("203.0.113.1")).isEqualTo(401);
        }
        assertThat(signInFrom("203.0.113.1")).as("the sixth in a minute").isEqualTo(429);

        assertThat(signInFrom("203.0.113.2")).as("somebody else").isEqualTo(401);

        // nginx appends the address it saw to whatever the visitor sent.
        assertThat(signInFrom("9.9.9.9, 203.0.113.1")).as("an invented first entry").isEqualTo(429);
    }

    /** A different user name each time, so that the per-account lock stays out of it. */
    private int signInFrom(String forwardedFor) throws Exception {
        String body = "{\"username\":\"nobody" + attempt++ + "\",\"password\":\"wrongPass1\"}";
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/signin"))
                .header("Content-Type", "application/json")
                .header("X-Forwarded-For", forwardedFor)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }
}
