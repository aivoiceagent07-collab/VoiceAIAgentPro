package com.voiceai.contact.domain.provider.controller;

import com.voiceai.contact.domain.provider.dto.ProviderCapabilityResponse;
import com.voiceai.contact.domain.provider.service.ProviderCapabilityService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/providers")
public class ProviderCapabilityController {

    private final ProviderCapabilityService capabilityService;

    public ProviderCapabilityController(ProviderCapabilityService capabilityService) {
        this.capabilityService = capabilityService;
    }

    @GetMapping("/capabilities")
    public ResponseEntity<ProviderCapabilityResponse> getCapabilities(
            @RequestParam(required = false) String language) {
            
        if (language != null && !language.isEmpty()) {
            return ResponseEntity.ok(capabilityService.getCapabilitiesForLanguage(language));
        }
        return ResponseEntity.ok(capabilityService.getCapabilities());
    }
}
