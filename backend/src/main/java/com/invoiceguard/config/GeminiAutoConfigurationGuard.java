package com.invoiceguard.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * Runs immediately after {@link ConfigDataEnvironmentPostProcessor} so application.yml
 * placeholders are resolved before checking whether GEMINI_API_KEY is configured.
 * Disables Spring AI chat and ChatClient auto-configuration when the key is absent,
 * and activates google-genai automatically when an API key is provided.
 */
public class GeminiAutoConfigurationGuard implements EnvironmentPostProcessor, Ordered {

    private static final String CHAT_MODEL_PROP = "spring.ai.model.chat";
    private static final String CHAT_CLIENT_ENABLED_PROP = "spring.ai.chat.client.enabled";
    private static final String GENAI_API_KEY_PROP = "spring.ai.google.genai.api-key";

    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 1;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (StringUtils.hasText(environment.getProperty(CHAT_MODEL_PROP))) {
            return;
        }
        String apiKey = environment.getProperty(GENAI_API_KEY_PROP);
        boolean enabled = StringUtils.hasText(apiKey);

        Map<String, Object> overrides = new HashMap<>();
        overrides.put(CHAT_MODEL_PROP, enabled ? "google-genai" : "none");
        if (!StringUtils.hasText(environment.getProperty(CHAT_CLIENT_ENABLED_PROP))) {
            overrides.put(CHAT_CLIENT_ENABLED_PROP, Boolean.toString(enabled));
        }

        environment.getPropertySources().addLast(
                new MapPropertySource("geminiAutoConfigurationGuard", overrides)
        );
    }
}
