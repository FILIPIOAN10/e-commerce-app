package com.ecommerce.project.monitoring;

import com.ecommerce.project.config.TestcontainersConfiguration;
import com.ecommerce.project.model.OutboxEvent;
import com.ecommerce.project.model.OutboxStatus;
import com.ecommerce.project.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.yaml.snakeyaml.Yaml;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * An alert on a metric nobody publishes is not an error in Prometheus: the rule
 * just never fires. So the metrics named in {@code monitoring/alert-rules.yml}
 * are looked up in what the application really answers to a scrape.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.metrics.scrape.password=test-scrape-password",
        "rate.limit.enabled=false"
})
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class AlertRulesTest {

    private static final Path RULES = Path.of("..", "monitoring", "alert-rules.yml");
    /** Metric names are the only words with an underscore outside braces and quotes. */
    private static final Pattern METRIC = Pattern.compile("\\b[a-z]+(?:_[a-z0-9]+)+\\b");

    @LocalServerPort
    private int port;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    @DisplayName("every metric the alert rules ask for is published")
    void everyAlertHasItsMetric() throws Exception {
        // Over the network, not MockMvc: the HTTP metrics come from a filter of the server.
        HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health")).build(),
                HttpResponse.BodyHandlers.discarding());
        String scrape = scrape();

        List<String> expressions = expressions();
        Set<String> missing = new TreeSet<>();
        for (String expression : expressions) {
            String bare = expression.replaceAll("\\{[^}]*}", "").replace("histogram_quantile", "");
            METRIC.matcher(bare).results()
                    .map(MatchResult::group)
                    .filter(metric -> !Pattern.compile("(?m)^" + metric + "[{ ]").matcher(scrape).find())
                    .forEach(missing::add);
        }

        assertThat(expressions).isNotEmpty();
        assertThat(missing).isEmpty();
    }

    @Test
    @DisplayName("a wrong password is counted, and so is a try on an account that is already locked")
    void failedSignInsAreCounted() throws Exception {
        double before = failedSignIns();

        for (int i = 0; i < 7; i++) { // locked after the fifth
            signIn("locked-out", "wrong-password");
        }

        assertThat(failedSignIns() - before).isEqualTo(7);
    }

    @Test
    @DisplayName("an outbox event that ran out of tries shows up as dead")
    void deadOutboxEventsAreCounted() throws Exception {
        double before = value("outbox_events", "status=\"dead\"");
        OutboxEvent event = OutboxEvent.of("ORDER_CONFIRMATION", "{}");
        event.setStatus(OutboxStatus.DEAD);
        event = outboxEventRepository.save(event);
        try {
            assertThat(value("outbox_events", "status=\"dead\"") - before).isEqualTo(1);
        } finally {
            outboxEventRepository.delete(event);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<String> expressions() throws Exception {
        Map<String, Object> file = new Yaml().load(Files.readString(RULES));
        return ((List<Map<String, Object>>) file.get("groups")).stream()
                .flatMap(group -> ((List<Map<String, Object>>) group.get("rules")).stream())
                .map(rule -> (String) rule.get("expr"))
                .toList();
    }

    private void signIn(String username, String password) throws Exception {
        mockMvc.perform(post("/api/auth/signin").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().is4xxClientError());
    }

    private double failedSignIns() throws Exception {
        return value("security_failed_logins_total", "step=\"password\"");
    }

    private double value(String metric, String label) throws Exception {
        return scrape().lines()
                .filter(line -> line.startsWith(metric + "{") && line.contains(label))
                .mapToDouble(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1)))
                .sum();
    }

    private String scrape() throws Exception {
        return mockMvc.perform(get("/actuator/prometheus").with(httpBasic("prometheus", "test-scrape-password")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }
}
