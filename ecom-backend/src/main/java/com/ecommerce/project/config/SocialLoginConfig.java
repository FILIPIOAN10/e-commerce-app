package com.ecommerce.project.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientProperties;
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientPropertiesMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.util.StringUtils;

/**
 * Makes each social login optional: a provider without both of its keys is left
 * out. Spring Boot refuses to start on an empty client id, and an empty one is
 * what the production compose file passes when {@code .env} has none.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OAuth2ClientProperties.class)
public class SocialLoginConfig {

    /** Runs after the properties are bound and before Spring Boot validates them. */
    @Bean
    static BeanPostProcessor incompleteSocialLogins() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof OAuth2ClientProperties properties) {
                    properties.getRegistration().entrySet().removeIf(entry -> {
                        boolean incomplete = !StringUtils.hasText(entry.getValue().getClientId())
                                || !StringUtils.hasText(entry.getValue().getClientSecret());
                        if (incomplete) {
                            log.info("Login with {} is off: its client id or secret is not set", entry.getKey());
                        }
                        return incomplete;
                    });
                }
                return bean;
            }
        };
    }

    /** Spring Boot's own one does not accept an empty list of providers. */
    @Bean
    ClientRegistrationRepository clientRegistrationRepository(OAuth2ClientProperties properties) {
        return new InMemoryClientRegistrationRepository(
                new OAuth2ClientPropertiesMapper(properties).asClientRegistrations());
    }
}
