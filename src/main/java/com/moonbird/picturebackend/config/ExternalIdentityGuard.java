package com.moonbird.picturebackend.config;

import com.moonbird.picturebackend.service.IdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;
import jakarta.servlet.http.*;

@Configuration
@RequiredArgsConstructor
public class ExternalIdentityGuard implements WebMvcConfigurer {
    private final IdentityService identity;
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (!(handler instanceof org.springframework.web.method.HandlerMethod)) return true;
                String path = request.getRequestURI();
                if (java.util.Set.of("/api/v1/auth/login", "/api/v1/auth/register", "/api/v1/health").contains(path)) return true;
                if ("GET".equals(request.getMethod()) &&
                        ("/api/v1/pictures/public".equals(path)
                                || path.matches("/api/v1/pictures/[0-9]+(/content|/thumbnail)?"))) return true;
                identity.requireCurrent();
                return true;
            }
        }).addPathPatterns("/api/v1/**").order(-100);
    }
}
