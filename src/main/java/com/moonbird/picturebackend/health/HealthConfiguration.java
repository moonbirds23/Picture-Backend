package com.moonbird.picturebackend.health;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

@Configuration(proxyBeanMethods = false)
public class HealthConfiguration {
    public static final String COS = "COS";
    public static final String TMS = "TMS";
    public static final String IMS = "IMS";

    @Bean
    PassiveDependencyHealthRegistry passiveDependencyHealthRegistry(
            @Value("${app.health.external-cache-ttl:PT1M}") Duration freshness) {
        return new PassiveDependencyHealthRegistry(List.of(COS, TMS, IMS), freshness, Clock.systemUTC());
    }

    @Bean("cos")
    HealthIndicator cosHealthIndicator(PassiveDependencyHealthRegistry registry) {
        return new PassiveDependencyHealthIndicator(COS, registry);
    }

    @Bean("tms")
    HealthIndicator tmsHealthIndicator(PassiveDependencyHealthRegistry registry) {
        return new PassiveDependencyHealthIndicator(TMS, registry);
    }

    @Bean("ims")
    HealthIndicator imsHealthIndicator(PassiveDependencyHealthRegistry registry) {
        return new PassiveDependencyHealthIndicator(IMS, registry);
    }
}
