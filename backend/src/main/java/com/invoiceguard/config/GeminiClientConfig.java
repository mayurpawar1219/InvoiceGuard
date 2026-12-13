package com.invoiceguard.config;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import org.springframework.ai.model.google.genai.autoconfigure.chat.GoogleGenAiConnectionProperties;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "spring.ai.model.chat", havingValue = "google-genai")
public class GeminiClientConfig {

    private static final long MAX_BACKOFF_DELAY_MILLIS = 2000L;

    @Bean
    @ConditionalOnMissingBean
    public Client googleGenAiClient(
            GoogleGenAiConnectionProperties connectionProperties,
            ExtractionProperties extractionProperties
    ) {
        int perAttemptTimeoutMillis = computePerAttemptTimeoutMillis(extractionProperties);
        HttpOptions httpOptions = HttpOptions.builder()
                .timeout(perAttemptTimeoutMillis)
                .build();

        Client.Builder builder = Client.builder().httpOptions(httpOptions);
        if (StringUtils.hasText(connectionProperties.getApiKey())) {
            builder.apiKey(connectionProperties.getApiKey());
        }
        if (connectionProperties.isVertexAi()) {
            builder.vertexAI(true);
            if (StringUtils.hasText(connectionProperties.getProjectId())) {
                builder.project(connectionProperties.getProjectId());
            }
            if (StringUtils.hasText(connectionProperties.getLocation())) {
                builder.location(connectionProperties.getLocation());
            }
        }
        return builder.build();
    }

    @Bean
    @ConditionalOnMissingBean
    public RetryTemplate googleGenAiRetryTemplate(ExtractionProperties extractionProperties) {
        long totalTimeoutMillis = TimeUnit.SECONDS.toMillis(extractionProperties.timeoutSeconds());
        RetryPolicy policy = RetryPolicy.builder()
                .maxRetries(extractionProperties.maxRetries())
                .delay(Duration.ofMillis(extractionProperties.retryDelayMillis()))
                .multiplier(2.0d)
                .maxDelay(Duration.ofMillis(MAX_BACKOFF_DELAY_MILLIS))
                .timeout(Duration.ofMillis(totalTimeoutMillis))
                .includes(TransientAiException.class, ResourceAccessException.class)
                .build();
        return new RetryTemplate(policy);
    }

    public static int computePerAttemptTimeoutMillis(ExtractionProperties properties) {
        long totalBudgetMillis = TimeUnit.SECONDS.toMillis(properties.timeoutSeconds());
        int attempts = 1 + Math.max(0, properties.maxRetries());
        if (attempts <= 1) {
            return Math.toIntExact(totalBudgetMillis);
        }
        long estimatedBackoffMillis = 0L;
        long currentDelay = Math.max(0L, properties.retryDelayMillis());
        for (int i = 0; i < properties.maxRetries(); i++) {
            estimatedBackoffMillis += Math.min(currentDelay, MAX_BACKOFF_DELAY_MILLIS);
            currentDelay = currentDelay == 0L ? 0L : Math.min(currentDelay * 2L, MAX_BACKOFF_DELAY_MILLIS);
        }
        long availableHttpMillis = Math.max(1000L, totalBudgetMillis - estimatedBackoffMillis);
        long perAttemptMillis = Math.max(1000L, availableHttpMillis / attempts);
        return Math.toIntExact(perAttemptMillis);
    }
}
