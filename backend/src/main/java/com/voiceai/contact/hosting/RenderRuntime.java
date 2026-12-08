package com.voiceai.contact.hosting;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import java.net.URI;
import java.util.Locale;

public class RenderRuntime implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    private static final String SSL_FACTORY = "sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory";

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        validate(context.getEnvironment());
    }

    static void validate(Environment environment) {
        boolean renderProfile = environment.matchesProfiles("render");
        if ("true".equalsIgnoreCase(environment.getProperty("RENDER"))
                && (!renderProfile || !environment.matchesProfiles("restricted"))) {
            throw new IllegalStateException("Render requires the render profile with restricted hosting");
        }
        if (!renderProfile) return;

        RenderAccessFilter.readVerifier(environment.getProperty("PROTOTYPE_ACCESS_PASSWORD_HASH", ""));
        String url = environment.getProperty("PROTOTYPE_DB_URL", "");
        if (!environment.matchesProfiles("restricted") || !validDatabaseUrl(url)
                || !url.equals(environment.getProperty("spring.datasource.url", ""))) {
            throw new IllegalStateException("Render requires a direct PostgreSQL URL with verify-full and Java trust");
        }
    }

    static boolean validDatabaseUrl(String value) {
        if (value == null || !value.startsWith("jdbc:postgresql://")) return false;
        try {
            URI uri = URI.create(value.substring("jdbc:".length()));
            String query = uri.getRawQuery();
            return uri.getHost() != null && !uri.getHost().toLowerCase(Locale.ROOT).contains("-pooler.")
                    && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                    && uri.getRawPath().matches("/[a-zA-Z0-9_-]+")
                    && query != null
                    && (query.equals("sslmode=verify-full&" + SSL_FACTORY)
                    || query.equals(SSL_FACTORY + "&sslmode=verify-full"));
        } catch (IllegalArgumentException failure) {
            return false;
        }
    }
}
