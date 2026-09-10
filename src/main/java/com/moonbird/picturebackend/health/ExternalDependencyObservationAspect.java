package com.moonbird.picturebackend.health;

import com.moonbird.picturebackend.moderation.ModerationDecision;
import com.moonbird.picturebackend.moderation.ModerationErrorCategory;
import com.moonbird.picturebackend.moderation.ModerationResult;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

import java.util.Locale;

@Aspect
@Component
public class ExternalDependencyObservationAspect {
    private final PassiveDependencyHealthRegistry registry;

    public ExternalDependencyObservationAspect(PassiveDependencyHealthRegistry registry) {
        this.registry = registry;
    }

    @Around("execution(public * com.moonbird.picturebackend.manager.CosManager.put*(..)) || "
            + "execution(public * com.moonbird.picturebackend.manager.CosManager.getObject(..)) || "
            + "execution(public * com.moonbird.picturebackend.manager.CosManager.deleteObject(..))")
    public Object cos(ProceedingJoinPoint invocation) throws Throwable {
        return observe(HealthConfiguration.COS, invocation);
    }

    @Around("execution(public * com.moonbird.picturebackend.moderation.TencentTextModerationProvider.moderate(..))")
    public Object tms(ProceedingJoinPoint invocation) throws Throwable {
        return observeModeration(HealthConfiguration.TMS, invocation);
    }

    @Around("execution(public * com.moonbird.picturebackend.moderation.TencentImageModerationProvider.moderate(..))")
    public Object ims(ProceedingJoinPoint invocation) throws Throwable {
        return observeModeration(HealthConfiguration.IMS, invocation);
    }

    private Object observeModeration(String component, ProceedingJoinPoint invocation) throws Throwable {
        try {
            Object result = invocation.proceed();
            if (result instanceof ModerationResult moderation && moderation.decision() == ModerationDecision.ERROR) {
                registry.failure(component, map(moderation.errorCategory()));
            } else {
                registry.success(component);
            }
            return result;
        } catch (Throwable failure) {
            registry.failure(component, classify(failure));
            throw failure;
        }
    }

    private Object observe(String component, ProceedingJoinPoint invocation) throws Throwable {
        try {
            Object result = invocation.proceed();
            registry.success(component);
            return result;
        } catch (Throwable failure) {
            registry.failure(component, classify(failure));
            throw failure;
        }
    }

    private static HealthErrorCategory map(ModerationErrorCategory category) {
        if (category == null) return HealthErrorCategory.UNKNOWN;
        return switch (category) {
            case AUTHENTICATION -> HealthErrorCategory.AUTHENTICATION;
            case BILLING -> HealthErrorCategory.BILLING;
            case RATE_LIMIT -> HealthErrorCategory.RATE_LIMIT;
            case TIMEOUT -> HealthErrorCategory.TIMEOUT;
            case CONFIGURATION -> HealthErrorCategory.CONFIGURATION;
            case MALFORMED_RESPONSE -> HealthErrorCategory.MALFORMED_RESPONSE;
            case UPSTREAM_SERVER -> HealthErrorCategory.UPSTREAM;
            case UNKNOWN -> HealthErrorCategory.UNKNOWN;
        };
    }

    static HealthErrorCategory classify(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            String type = current.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            if (type.contains("timeout") || type.contains("timedout")) return HealthErrorCategory.TIMEOUT;
            if (type.contains("connect") || type.contains("socket")) return HealthErrorCategory.CONNECTION;
        }
        return HealthErrorCategory.UPSTREAM;
    }
}
