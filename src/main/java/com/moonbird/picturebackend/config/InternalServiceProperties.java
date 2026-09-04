package com.moonbird.picturebackend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Internal service-to-service credential.
 *
 * <p>Bound from the environment variable {@code INTERNAL_SERVICE_TOKEN}
 * (see .env.example). An empty/blank configured value must never be accepted:
 * internal endpoints reject every request while the token is not configured.
 */
@Configuration
@ConfigurationProperties(prefix = "internal.service")
@Data
public class InternalServiceProperties {

    private String token;
}
