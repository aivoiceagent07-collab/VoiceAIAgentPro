package com.voiceai.contact.hosting;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Set;

@Configuration(proxyBeanMethods = false)
@Profile("restricted")
@Order(10)
class RestrictedHosting extends OncePerRequestFilter {
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private final String origin;

    RestrictedHosting(Environment environment) {
        for (String setting : List.of("PROTOTYPE_DB_URL", "PROTOTYPE_DB_USER", "PROTOTYPE_DB_PASSWORD",
                "OPENROUTER_API_KEY", "SARVAM_API_KEY", "PROTOTYPE_PUBLIC_ORIGIN")) {
            if (!org.springframework.util.StringUtils.hasText(environment.getProperty(setting))) {
                throw new IllegalStateException("Missing restricted setting: " + setting);
            }
        }
        origin = environment.getRequiredProperty("PROTOTYPE_PUBLIC_ORIGIN");
        URI uri;
        try {
            uri = URI.create(origin);
        } catch (IllegalArgumentException error) {
            throw new IllegalStateException("PROTOTYPE_PUBLIC_ORIGIN must be an exact HTTPS origin");
        }
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || !uri.getRawPath().isEmpty() || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getPort() == 443 || uri.getPort() == 0 || uri.getPort() > 65535
                || !origin.equals("https://" + uri.getHost().toLowerCase(java.util.Locale.ROOT)
                    + (uri.getPort() < 0 ? "" : ":" + uri.getPort()))) {
            throw new IllegalStateException("PROTOTYPE_PUBLIC_ORIGIN must be an exact HTTPS origin");
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if (path.isEmpty()) {
            path = request.getRequestURI().substring(request.getContextPath().length());
        }
        String suppliedOrigin = request.getHeader("Origin");
        boolean requiresOrigin = "/ws/voice".equals(path) || !READ_METHODS.contains(request.getMethod());
        if (requiresOrigin && (!origin.equals(suppliedOrigin) || java.util.Collections.list(request.getHeaders("Origin")).size() != 1)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        chain.doFilter(request, response);
    }
}
