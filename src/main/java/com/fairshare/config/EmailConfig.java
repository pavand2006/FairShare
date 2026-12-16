package com.fairshare.config;

import com.fairshare.service.BrevoEmailService;
import com.fairshare.service.EmailService;
import com.fairshare.service.NoOpEmailService;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(EmailProperties.class)
public class EmailConfig {

    public EmailConfig(EmailProperties properties) {
        if (properties.isRequireHttpsBaseUrl() || properties.isEnabled()) {
            validateBrevoBaseUrl(properties.getBrevoBaseUrl(), properties.isRequireHttpsBaseUrl());
        }
    }

    @Bean
    @ConditionalOnProperty(name = "fairshare.email.enabled", havingValue = "false", matchIfMissing = true)
    public EmailService noOpEmailService() {
        return new NoOpEmailService();
    }

    @Bean
    @ConditionalOnProperty(name = "fairshare.email.enabled", havingValue = "true")
    public EmailService brevoEmailService(
            EmailProperties properties,
            ObjectProvider<RestClient.Builder> restClientBuilderProvider) {
        validateEnabledConfiguration(properties);

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()));
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getReadTimeoutMs()));

        RestClient.Builder builder = restClientBuilderProvider.getIfAvailable(RestClient::builder);
        RestClient restClient = builder
                .baseUrl(validateBrevoBaseUrl(properties.getBrevoBaseUrl(), properties.isRequireHttpsBaseUrl()))
                .requestFactory(requestFactory)
                .build();
        return new BrevoEmailService(properties, restClient);
    }

    @Bean(name = "loginNotificationExecutor")
    public Executor loginNotificationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(64);
        executor.setThreadNamePrefix("login-notify-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        return executor;
    }

    private void validateEnabledConfiguration(EmailProperties properties) {
        if (!StringUtils.hasText(properties.getBrevoApiKey())) {
            throw new IllegalStateException(
                    "EMAIL_ENABLED=true requires BREVO_API_KEY (fairshare.email.brevo-api-key) to be configured.");
        }
        if (!StringUtils.hasText(properties.getFromAddress())) {
            throw new IllegalStateException(
                    "EMAIL_ENABLED=true requires EMAIL_FROM_ADDRESS (fairshare.email.from-address) to be configured.");
        }
        if (!StringUtils.hasText(properties.getFromName())) {
            throw new IllegalStateException(
                    "EMAIL_ENABLED=true requires EMAIL_FROM_NAME (fairshare.email.from-name) to be configured.");
        }
        if (properties.getConnectTimeoutMs() <= 0 || properties.getReadTimeoutMs() <= 0) {
            throw new IllegalStateException("Email connect and read timeouts must be positive.");
        }
        validateBrevoBaseUrl(properties.getBrevoBaseUrl(), properties.isRequireHttpsBaseUrl());
    }

    static String validateBrevoBaseUrl(String rawUrl, boolean requireHttps) {
        if (!StringUtils.hasText(rawUrl)) {
            throw new IllegalStateException("fairshare.email.brevo-base-url must be configured.");
        }
        String trimmed = rawUrl.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch <= 0x1F || ch == 0x7F || ch == '\\') {
                throw new IllegalStateException("fairshare.email.brevo-base-url contains invalid characters.");
            }
        }
        URI uri;
        try {
            uri = URI.create(trimmed).parseServerAuthority();
        } catch (IllegalArgumentException | URISyntaxException ex) {
            throw new IllegalStateException("fairshare.email.brevo-base-url is not a valid absolute URL.");
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))) {
            throw new IllegalStateException("fairshare.email.brevo-base-url must use http or https scheme.");
        }
        if (requireHttps && !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalStateException("fairshare.email.brevo-base-url must use HTTPS in production.");
        }
        if (!StringUtils.hasText(uri.getHost())) {
            throw new IllegalStateException("fairshare.email.brevo-base-url must include a valid host.");
        }
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535)) {
            throw new IllegalStateException("fairshare.email.brevo-base-url must use a valid TCP port.");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalStateException(
                    "fairshare.email.brevo-base-url must not contain userinfo, query parameters, or fragments.");
        }
        return trimmed;
    }
}
