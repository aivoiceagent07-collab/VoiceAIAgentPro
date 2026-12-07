package com.voiceai.contact.domain.realtime.provider.config;

import java.net.URI;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class LlmProviderSettings {
    public static final String GPT_4O = "openai/gpt-4o";

    private final boolean openRouter;
    private final String apiKey;
    private final URI chatEndpoint;
    private final String defaultModel;
    private final int conversationMaxTokens;
    private final int classifierMaxTokens;
    private final int legacyMaxTokens;

    public LlmProviderSettings(String provider, String openRouterKey, String openRouterBaseUrl,
            String openRouterModel, String groqKey) {
        this(provider, openRouterKey, openRouterBaseUrl, openRouterModel, groqKey, 256, 64, 256);
    }

    @Autowired
    public LlmProviderSettings(
            @Value("${llm.provider}") String provider,
            @Value("${OPENROUTER_API_KEY:}") String openRouterKey,
            @Value("${OPENROUTER_BASE_URL:https://openrouter.ai/api/v1}") String openRouterBaseUrl,
            @Value("${OPENROUTER_MODEL:openai/gpt-4o}") String openRouterModel,
            @Value("${GROQ_API_KEY:}") String groqKey,
            @Value("${OPENROUTER_MAX_TOKENS:256}") int conversationMaxTokens,
            @Value("${OPENROUTER_CLASSIFIER_MAX_TOKENS:64}") int classifierMaxTokens,
            @Value("${OPENROUTER_LEGACY_MAX_TOKENS:256}") int legacyMaxTokens) {
        if (!"openrouter".equalsIgnoreCase(provider) && !"groq".equalsIgnoreCase(provider)) {
            throw new IllegalArgumentException("LLM_PROVIDER must be openrouter or groq.");
        }
        openRouter = "openrouter".equalsIgnoreCase(provider);
        this.conversationMaxTokens = validateBudget("OPENROUTER_MAX_TOKENS", conversationMaxTokens, 16, 4096);
        this.classifierMaxTokens = validateBudget("OPENROUTER_CLASSIFIER_MAX_TOKENS", classifierMaxTokens, 16, 256);
        this.legacyMaxTokens = validateBudget("OPENROUTER_LEGACY_MAX_TOKENS", legacyMaxTokens, 64, 4096);
        apiKey = (openRouter ? openRouterKey : groqKey).strip();
        defaultModel = openRouter ? openRouterModel.strip() : "llama-3.1-8b-instant";
        chatEndpoint = openRouter
                ? openRouterChatEndpoint(openRouterBaseUrl)
                : URI.create("https://api.groq.com/openai/v1/chat/completions");
        if (openRouter && (!defaultModel.matches("[a-zA-Z0-9_.-]+/[a-zA-Z0-9_.-]+")
                || defaultModel.startsWith("openrouter/"))) {
            throw new IllegalArgumentException("OPENROUTER_MODEL must name a specific OpenRouter model.");
        }
    }

    private static int validateBudget(String property, int value, int minimum, int maximum) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(property + " must be between " + minimum + " and " + maximum + ".");
        }
        return value;
    }

    public int maxTokens(LlmConfig.Kind kind) {
        return switch (kind) {
            case CLASSIFIER -> classifierMaxTokens;
            case LEGACY -> legacyMaxTokens;
            case CONVERSATION, GREETING -> conversationMaxTokens;
        };
    }

    private static URI openRouterChatEndpoint(String baseUrl) {
        try {
            URI base = URI.create(baseUrl.strip().replaceAll("/+$", ""));
            String scheme = base.getScheme();
            String host = base.getHost();
            boolean loopback = "127.0.0.1".equals(host) || "localhost".equals(host) || "[::1]".equals(host);
            if (host != null && base.getUserInfo() == null && base.getQuery() == null && base.getFragment() == null
                    && ("https".equalsIgnoreCase(scheme) || (loopback && "http".equalsIgnoreCase(scheme)))) {
                return URI.create(base + "/chat/completions");
            }
        } catch (IllegalArgumentException ignored) {
            // Configuration may contain sensitive input. Do not echo the URI.
        }
        throw new IllegalArgumentException("OPENROUTER_BASE_URL must be an HTTPS API URL (HTTP is allowed on loopback).");
    }

    public boolean isOpenRouter() {
        return openRouter;
    }

    public boolean hasKey() {
        return !apiKey.isEmpty();
    }

    public String apiKey() {
        return apiKey;
    }

    public URI chatEndpoint() {
        return chatEndpoint;
    }

    public String defaultModel() {
        return defaultModel;
    }

    public Map<String, Object> routing() {
        if (GPT_4O.equals(defaultModel)) {
            return Map.of("allow_fallbacks", false, "only", java.util.List.of("openai"));
        }
        return Map.of("allow_fallbacks", false);
    }
}
