package com.voiceai.contact.domain.realtime.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "voiceai.conversation.silence")
public class ConversationSilenceConfig {

    private long firstPromptMs = 10000;
    private long disconnectMs = 8000;
    
    private java.util.Map<String, SilencePrompts> prompts = new java.util.HashMap<>();

    public ConversationSilenceConfig() {
        // default english
        SilencePrompts en = new SilencePrompts();
        en.setFirst(java.util.Arrays.asList(
            "Are you still there?",
            "Are you still with me?",
            "I just wanted to check if you're still there."
        ));
        en.setClosing(java.util.Arrays.asList(
            "I haven't heard anything from you, so I'll end the call now.",
            "It seems you've stepped away, so I'll end the call for now.",
            "I haven't received a response, so I'll disconnect the call now."
        ));
        prompts.put("en", en);
        
        // default hindi
        SilencePrompts hi = new SilencePrompts();
        hi.setFirst(java.util.Arrays.asList(
            "क्या आप अभी भी लाइन पर हैं?",
            "क्या आप अभी भी मेरे साथ हैं?",
            "मैं बस यह जानना चाहता हूँ कि आप अभी भी लाइन पर हैं?"
        ));
        hi.setClosing(java.util.Arrays.asList(
            "आपकी तरफ़ से कोई जवाब नहीं मिला, इसलिए मैं अभी कॉल समाप्त कर रहा हूँ।",
            "लगता है आप अभी उपलब्ध नहीं हैं, इसलिए मैं फिलहाल कॉल समाप्त कर रहा हूँ।",
            "मुझे आपकी ओर से कोई जवाब नहीं मिला, इसलिए मैं अब कॉल डिस्कनेक्ट कर रहा हूँ।"
        ));
        prompts.put("hi", hi);
    }

    public static class SilencePrompts {
        private java.util.List<String> first;
        private java.util.List<String> closing;

        public java.util.List<String> getFirst() { return first; }
        public void setFirst(java.util.List<String> first) { this.first = first; }
        public java.util.List<String> getClosing() { return closing; }
        public void setClosing(java.util.List<String> closing) { this.closing = closing; }
    }

    public long getFirstPromptMs() {
        return firstPromptMs;
    }

    public void setFirstPromptMs(long firstPromptMs) {
        this.firstPromptMs = firstPromptMs;
    }

    public long getDisconnectMs() {
        return disconnectMs;
    }

    public void setDisconnectMs(long disconnectMs) {
        this.disconnectMs = disconnectMs;
    }

    public java.util.Map<String, SilencePrompts> getPrompts() {
        return prompts;
    }

    public void setPrompts(java.util.Map<String, SilencePrompts> prompts) {
        this.prompts = prompts;
    }

    public String getPrompt(String language, int index) {
        SilencePrompts p = findPrompts(language);
        java.util.List<String> list = (p != null && p.getFirst() != null && !p.getFirst().isEmpty()) ? p.getFirst() : prompts.get("en").getFirst();
        return list.get(index % list.size());
    }

    public String getClosingPrompt(String language, int index) {
        SilencePrompts p = findPrompts(language);
        java.util.List<String> list = (p != null && p.getClosing() != null && !p.getClosing().isEmpty()) ? p.getClosing() : prompts.get("en").getClosing();
        return list.get(index % list.size());
    }
    
    private SilencePrompts findPrompts(String language) {
        if (language == null) return prompts.get("en");
        if (prompts.containsKey(language)) {
            return prompts.get(language);
        }
        if (language.contains("-")) {
            String base = language.split("-")[0];
            if (prompts.containsKey(base)) {
                return prompts.get(base);
            }
        }
        return prompts.get("en");
    }
}
