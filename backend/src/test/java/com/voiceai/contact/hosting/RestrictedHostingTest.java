package com.voiceai.contact.hosting;

import com.voiceai.contact.domain.voice.client.SarvamClient;
import com.voiceai.contact.domain.voice.service.TtsPreCacher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ActiveProfiles("restricted")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "PROTOTYPE_PUBLIC_ORIGIN=https://prototype.test",
        "PROTOTYPE_DB_URL=jdbc:h2:mem:restricted",
        "PROTOTYPE_DB_USER=sa",
        "PROTOTYPE_DB_PASSWORD=fixture",
        "spring.flyway.enabled=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "OPENROUTER_API_KEY=integration-fixture",
        "SARVAM_API_KEY=integration-fixture",
        "metrics.csv.path=${java.io.tmpdir}/voiceai-restricted-test-metrics.csv"
})
class RestrictedHostingTest {
    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockitoBean SarvamClient legacySarvam;

    @Test
    void restrictedRoutesAndWarmupAreDisabled() throws Exception {
        mvc.perform(get("/api/features")).andExpect(status().isOk())
                .andExpect(jsonPath("$.contactEnabled").value(false));
        for (String path : new String[]{"/api/voice", "/api/contact/simple", "/api/contact/enhanced"}) {
            mvc.perform(post(path).header("Origin", "https://prototype.test")).andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/voice/metrics")).andExpect(status().isNotFound());
        assertTrue(context.getBeansOfType(TtsPreCacher.class).isEmpty());
        verifyNoInteractions(legacySarvam);
    }

    @Test
    void writesAndWebSocketRequireExactBrowserOrigin() throws Exception {
        mvc.perform(post("/api/agents")).andExpect(status().isForbidden());
        mvc.perform(post("/api/agents").header("Origin", "https://foreign.test"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/ws/voice")).andExpect(status().isForbidden());
        mvc.perform(get("/ws/voice").header("Origin", "null")).andExpect(status().isForbidden());
        mvc.perform(get("/ws/voice").header("Origin", "https://foreign.test"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/workspace")).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/api/does-not-exist")).andExpect(status().isNotFound());
    }
}
