package com.voiceai.contact.domain.realtime.runtime;

import jakarta.validation.constraints.Max;
import org.springframework.boot.context.properties.bind.DefaultValue;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("voice.limits")
public record VoiceLimits(
        @Min(0) @Max(10) @DefaultValue("3") int sttRetries,
        @Min(1) @Max(60) @DefaultValue("10") int sttConnectSeconds,
        @Min(1) @Max(32) @DefaultValue("2") int concurrentSessions,
        @Min(1) @Max(3600) @DefaultValue("600") int sessionSeconds,
        @Min(1) @Max(120) @DefaultValue("30") int socketStartSeconds) {
    public static VoiceLimits defaults() {
        return new VoiceLimits(3, 10, 2, 600, 30);
    }
}
