package com.voiceai.contact.hosting;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.Map;

@Controller
class FrontendController {
    private final boolean contactEnabled;

    FrontendController(@Value("${prototype.contact.enabled:true}") boolean contactEnabled) {
        this.contactEnabled = contactEnabled;
    }

    @GetMapping("/workspace")
    String workspace() {
        return "forward:/index.html";
    }

    @GetMapping("/api/features")
    @ResponseBody
    Map<String, Boolean> features() {
        return Map.of("contactEnabled", contactEnabled);
    }
}
