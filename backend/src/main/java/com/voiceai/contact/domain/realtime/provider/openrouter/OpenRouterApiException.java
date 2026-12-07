package com.voiceai.contact.domain.realtime.provider.openrouter;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.voiceai.contact.domain.realtime.provider.config.LlmConfig;
import org.slf4j.Logger;

public class OpenRouterApiException extends RuntimeException {
    public enum Category {
        AUTHENTICATION("LLM credentials are invalid or unavailable.", true),
        CREDITS("OpenRouter credits or key spending limit exhausted.", true),
        RATE_LIMIT("OpenRouter rate limit reached. Try again later.", false),
        PERMISSION("OpenRouter access to this request is restricted.", true),
        MODEL("The configured OpenRouter model or endpoint is unavailable.", true),
        INVALID_REQUEST("OpenRouter rejected the request parameters.", false),
        UNAVAILABLE("OpenRouter or its upstream provider failed. Try again later.", false),
        UNKNOWN("LLM response generation failed.", false);

        private final String message;
        private final boolean terminal;

        Category(String message, boolean terminal) {
            this.message = message;
            this.terminal = terminal;
        }
    }

    // Accept only bounded identifiers from explicitly named transport fields.
    private static final Pattern SYMBOL = Pattern.compile("(?i)[a-z0-9][a-z0-9._:/-]{0,127}");
    private static final Pattern PROVIDER = Pattern.compile("(?i)[a-z0-9][a-z0-9 ._-]{0,47}");
    private static final Pattern CREDENTIAL = Pattern.compile("(?i)(?:sk[-_]|gsk_|api[-_]?key|bearer|token[-_])[a-z0-9_-]+");
    private static final Pattern QUOTA_DETAIL = Pattern.compile(
            "(?i)requested up to ([0-9,]{1,12}) tokens, but can only afford ([0-9,]{1,12})");
    private final Category category;
    private final boolean terminal;
    private final Details details;

    public record Details(Integer httpStatus, String code, String sanitizedMessage,
                          String limitSource, String reason, String upstreamProvider,
                          String requestId, String generationId, String retryAfter) {}

    private OpenRouterApiException(Category category, boolean terminal, Details details) {
        super(category.message);
        this.category = category;
        this.terminal = terminal;
        this.details = details;
    }

    public static OpenRouterApiException local(Category category, boolean terminal, String safeDiagnostic,
                                       Integer status, String requestId, String generationId,
                                       String upstreamProvider, String retryAfter, String secret) {
        return new OpenRouterApiException(category, terminal, new Details(status, null, safeDiagnostic, null, null,
                safe(upstreamProvider, PROVIDER, secret), safe(requestId, SYMBOL, secret),
                safe(generationId, SYMBOL, secret), retryAfter(retryAfter, secret)));
    }

    public boolean isTerminal() {
        return terminal;
    }

    public String categoryCode() {
        return category.name().toLowerCase(Locale.ROOT);
    }

    public Details details() {
        return details;
    }

    public static OpenRouterApiException fromError(int status, JsonNode response, String requestId, String generationId,
                                                  String provider, String retryHeader, String secret) {
        JsonNode error = response.path("error");
        JsonNode metadata = error.path("metadata");
        String code = safe(error.path("code").asText(null), SYMBOL, secret);
        String limitSource = safe(metadata.path("limit_source").asText(null), SYMBOL, secret);
        String reason = safe(metadata.path("reason").asText(null), SYMBOL, secret);
        String upstreamProvider = safe(metadata.path("provider_name").asText(
                metadata.path("provider").asText(response.path("provider").asText(provider))), PROVIDER, secret);
        String message = error.path("message").asText("");
        Category category = classify(status, error.path("code").asInt(status), code, limitSource, reason, message);
        String safeMessage = safeMessage(category, message);
        Details details = new Details(status, code, safeMessage, limitSource, reason, upstreamProvider,
                safe(metadata.path("request_id").asText(requestId), SYMBOL, secret),
                safe(response.path("id").asText(metadata.path("generation_id").asText(generationId)), SYMBOL, secret),
                retryAfter(retryHeader, secret));
        return new OpenRouterApiException(category, category.terminal, details);
    }

    private static Category classify(int status, int code, String symbolicCode, String limitSource, String reason,
                                     String message) {
        String evidence = String.join(" ", lower(symbolicCode), lower(limitSource), lower(reason));
        if (evidence.contains("openrouter_in_flight_budget") || evidence.contains("rate_limit")
                || evidence.contains("shared_pool") || code == 429 || status == 429) {
            return Category.RATE_LIMIT;
        }
        if (evidence.contains("key_limit") || evidence.contains("openrouter_credits")
                || evidence.contains("insufficient_credit") || code == 402 || status == 402) {
            return Category.CREDITS;
        }
        if (code == 401 || status == 401 || evidence.contains("invalid_api_key")) return Category.AUTHENTICATION;
        if (code == 403 || status == 403 || evidence.contains("permission_denied")) return Category.PERMISSION;
        if (code == 404 || status == 404 || evidence.contains("model_not_found")) return Category.MODEL;
        if (code >= 500 || status >= 500) return Category.UNAVAILABLE;

        // Some providers omit formal codes. Use only recognized phrases as a fallback.
        String description = lower(message);
        if (description.contains("insufficient credit") || description.contains("credit balance")
                || description.contains("requires more credits")) return Category.CREDITS;
        if (description.contains("invalid api key")) return Category.AUTHENTICATION;
        if (description.contains("no endpoints found")) return Category.MODEL;
        if (description.contains("rate limit")) return Category.RATE_LIMIT;
        if (code == 400 || code == 422 || status == 400 || status == 422) return Category.INVALID_REQUEST;
        return Category.UNKNOWN;
    }

    private static String safeMessage(Category category, String message) {
        if (message.isBlank()) return null;
        // Provider prose can echo arbitrary prompts or headers. Preserve only normalized evidence.
        var match = QUOTA_DETAIL.matcher(message.substring(0, Math.min(768, message.length())));
        if (category == Category.CREDITS && match.find()) {
            return "Requested up to " + match.group(1) + " output tokens; affordable output tokens " + match.group(2) + ".";
        }
        return category.message;
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static String safe(String value, Pattern allowed, String secret) {
        if (value == null || value.length() > 128 || !allowed.matcher(value).matches()
                || CREDENTIAL.matcher(value).find() || (secret != null && !secret.isEmpty() && value.contains(secret))) {
            return null;
        }
        return value;
    }

    private static String retryAfter(String value, String secret) {
        if (value == null || value.length() > 48 || (secret != null && !secret.isEmpty() && value.contains(secret))) {
            return null;
        }
        if (value.matches("[0-9]{1,10}")) return value;
        try {
            return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .format(DateTimeFormatter.RFC_1123_DATE_TIME);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    public void log(Logger logger, LlmConfig config, int maxTokens, String secret) {
        logger.warn("OpenRouter failure category={} requestType={} model={} maxTokens={} sessionId={} turnId={} "
                        + "httpStatus={} providerCode={} providerMessage={} limitSource={} reason={} provider={} "
                        + "requestId={} generationId={} retryAfter={}",
                categoryCode(), config.kind(), safe(config.model(), SYMBOL, secret), maxTokens,
                safe(config.sessionId(), SYMBOL, secret), safe(config.turnId(), SYMBOL, secret), details.httpStatus(),
                details.code(), details.sanitizedMessage(), details.limitSource(), details.reason(),
                details.upstreamProvider(), details.requestId(), details.generationId(), details.retryAfter());
    }
}
