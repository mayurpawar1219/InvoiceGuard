package com.invoiceguard.config;

import com.google.genai.Client;
import com.invoiceguard.InvoiceGuardApplication;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.retry.RetryUtils;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.retry.RetryTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class GeminiConfigurationStartupTest {

    @Test
    void startsCleanlyWithoutGeminiApiKeyDisablingChatAutoConfig() {
        System.clearProperty("TEST_GEMINI_API_KEY");
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(InvoiceGuardApplication.class)
                .web(WebApplicationType.NONE)
                .profiles("test")
                .run()) {
            assertThat(context.getEnvironment().getProperty("spring.ai.model.chat")).isEqualTo("none");
            assertThat(context.getEnvironment().getProperty("spring.ai.chat.client.enabled")).isEqualTo("false");
            assertThat(context.getBeanProvider(ChatClient.Builder.class).getIfAvailable()).isNull();
        }
    }

    @Test
    void startsWithGeminiApiKeyActivatingGoogleGenAiAndTimeoutConfiguredClient() {
        System.setProperty("TEST_GEMINI_API_KEY", "test-non-live-key");
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(InvoiceGuardApplication.class)
                .web(WebApplicationType.NONE)
                .profiles("test")
                .run()) {
            assertThat(context.getEnvironment().getProperty("spring.ai.model.chat")).isEqualTo("google-genai");
            assertThat(context.getEnvironment().getProperty("spring.ai.chat.client.enabled")).isEqualTo("true");
            assertThat(context.getBean(Client.class)).isNotNull();
            assertThat(context.getBean(GoogleGenAiChatModel.class)).isNotNull();
            assertThat(context.getBean(RetryTemplate.class))
                    .isNotNull()
                    .isNotSameAs(RetryUtils.DEFAULT_RETRY_TEMPLATE);
            assertThat(context.getBeanProvider(ChatClient.Builder.class).getIfAvailable()).isNotNull();
        } finally {
            System.clearProperty("TEST_GEMINI_API_KEY");
        }
    }
}
