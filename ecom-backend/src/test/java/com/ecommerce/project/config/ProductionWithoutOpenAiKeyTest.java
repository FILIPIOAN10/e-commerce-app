package com.ecommerce.project.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.model.openai.autoconfigure.OpenAiAudioSpeechAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiAudioTranscriptionAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiEmbeddingAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiImageAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiModerationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The shop has to start without an OpenAI key. The two audio switches were
 * misspelled in the prod profile, so they switched nothing off and the backend
 * died at startup asking for a key; every other test excludes these
 * configurations outright, which hid it.
 */
@DisplayName("Production without an OpenAI key")
class ProductionWithoutOpenAiKeyTest {

    @Test
    @DisplayName("no OpenAI model is created")
    void startsWithoutAKey() throws IOException {
        String[] prod = PropertiesLoaderUtils
                .loadProperties(new ClassPathResource("application-prod.properties"))
                .entrySet().stream()
                .filter(entry -> entry.getKey().toString().startsWith("spring.ai."))
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        OpenAiAudioSpeechAutoConfiguration.class,
                        OpenAiAudioTranscriptionAutoConfiguration.class,
                        OpenAiChatAutoConfiguration.class,
                        OpenAiEmbeddingAutoConfiguration.class,
                        OpenAiImageAutoConfiguration.class,
                        OpenAiModerationAutoConfiguration.class))
                .withPropertyValues(prod)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeanNamesForType(Object.class))
                            .noneMatch(name -> name.toLowerCase().startsWith("openai"));
                });
    }
}
