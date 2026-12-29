package com.ecommerce.project.security;

import com.ecommerce.project.config.TestcontainersConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The production compose file always passes the four keys, empty when {@code .env}
 * leaves them empty. Spring refuses to start on an empty client id, so a shop
 * without social login did not start at all.
 */
class SocialLoginOptionalTest {

    private static final String REGISTRATION = "spring.security.oauth2.client.registration.";

    @SpringBootTest
    @ActiveProfiles("test")
    @Import(TestcontainersConfiguration.class)
    abstract static class Shop {

        MockMvc mockMvc;

        @Autowired
        void build(WebApplicationContext context) {
            mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        }
    }

    @Nested
    @DisplayName("without any keys")
    @TestPropertySource(properties = {
            REGISTRATION + "github.client-id=", REGISTRATION + "github.client-secret=",
            REGISTRATION + "google.client-id=", REGISTRATION + "google.client-secret="})
    class WithoutKeys extends Shop {

        @Test
        @DisplayName("the shop starts and offers no social login")
        void startsWithoutSocialLogin() throws Exception {
            mockMvc.perform(get("/api/public/auth-providers"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", empty()));
        }
    }

    @Nested
    @DisplayName("with the keys of one provider, and half of the other's")
    @TestPropertySource(properties = {
            REGISTRATION + "github.client-id=only-the-id", REGISTRATION + "github.client-secret=",
            REGISTRATION + "google.client-id=the-id", REGISTRATION + "google.client-secret=the-secret"})
    class WithGoogle extends Shop {

        @Test
        @DisplayName("only the complete one is offered, and it works")
        void offersTheCompleteOne() throws Exception {
            mockMvc.perform(get("/api/public/auth-providers"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", contains("google")));
            mockMvc.perform(get("/oauth2/authorization/google"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(header().string("Location", startsWith("https://accounts.google.com/")));
        }
    }
}
