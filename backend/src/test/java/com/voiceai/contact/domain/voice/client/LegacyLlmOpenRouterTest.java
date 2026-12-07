package com.voiceai.contact.domain.voice.client;

import com.voiceai.contact.domain.realtime.provider.config.LlmProviderSettings;
import com.voiceai.contact.domain.voice.model.SessionState;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class LegacyLlmOpenRouterTest {
    @Test
    void legacyExtractionUsesOpenRouterAndPreservesJsonResponseFormat() {
        RestTemplate rest = new RestTemplate();
        MockRestServiceServer mock = MockRestServiceServer.bindTo(rest).build();
        LlmProviderSettings settings = new LlmProviderSettings(
                "openrouter", "mock-openrouter-key", "https://openrouter.ai/api/v1", "openai/gpt-4o", "");
        GroqClient client = new GroqClient(rest, settings);
        mock.expect(requestTo("https://openrouter.ai/api/v1/chat/completions"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer mock-openrouter-key"))
                .andExpect(jsonPath("$.model").value("openai/gpt-4o"))
                .andExpect(jsonPath("$.max_tokens").value(256))
                .andExpect(jsonPath("$.provider.allow_fallbacks").value(false))
                .andExpect(jsonPath("$.response_format.type").value("json_object"))
                .andExpect(jsonPath("$.messages[1].content").value("Hello"))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"content":"{\\"intent\\":\\"CONTINUE\\"}"}}]}
                        """, MediaType.APPLICATION_JSON));

        assertEquals("CONTINUE", client.extractGroqEntities("Hello", "", new SessionState("test")).getIntent());
        mock.verify();
    }

    @Test
    void legacyBudgetOverrideAppliesToDepartmentAndResponseFormatting() throws Exception {
        RestTemplate rest = new RestTemplate();
        MockRestServiceServer mock = MockRestServiceServer.bindTo(rest).build();
        LlmProviderSettings settings = new LlmProviderSettings("openrouter", "mock-openrouter-key",
                "https://openrouter.ai/api/v1", "openai/gpt-4o", "", 256, 64, 320);
        GroqClient client = new GroqClient(rest, settings);
        mock.expect(requestTo("https://openrouter.ai/api/v1/chat/completions"))
                .andExpect(jsonPath("$.max_tokens").value(320))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"content":"Cardiology"}}]}
                        """, MediaType.APPLICATION_JSON));
        mock.expect(requestTo("https://openrouter.ai/api/v1/chat/completions"))
                .andExpect(jsonPath("$.max_tokens").value(320))
                .andRespond(withSuccess("""
                        {"choices":[{"message":{"content":"Test answer"}}]}
                        """, MediaType.APPLICATION_JSON));

        assertEquals("Cardiology", client.classifyDepartment("Test symptom"));
        assertEquals("Test answer", client.generateGroqResponse("Test context"));
        mock.verify();
    }
}
