package com.voiceai.contact.hosting;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class HealthController {
    @GetMapping("/healthz")
    ResponseEntity<Void> health() {
        return ResponseEntity.ok().build();
    }
}
