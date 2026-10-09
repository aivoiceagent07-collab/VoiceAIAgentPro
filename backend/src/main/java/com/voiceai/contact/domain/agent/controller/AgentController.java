package com.voiceai.contact.domain.agent.controller;

import com.voiceai.contact.domain.agent.dto.AgentCreateRequest;
import com.voiceai.contact.domain.agent.dto.AgentResponseDto;
import com.voiceai.contact.domain.agent.service.AgentService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/agents")
public class AgentController {

    private final AgentService agentService;

    public AgentController(AgentService agentService) {
        this.agentService = agentService;
    }

    @PostMapping
    public ResponseEntity<AgentResponseDto> createAgent(@Valid @RequestBody AgentCreateRequest request) {
        return ResponseEntity.ok(agentService.createAgent(request));
    }

    @GetMapping
    public ResponseEntity<List<AgentResponseDto>> getAllAgents() {
        return ResponseEntity.ok(agentService.getAllAgents());
    }

    @GetMapping("/{id}")
    public ResponseEntity<AgentResponseDto> getAgent(@PathVariable java.util.UUID id) {
        return ResponseEntity.ok(agentService.getAgent(id));
    }

    @GetMapping("/{id}/config")
    public ResponseEntity<com.voiceai.contact.domain.agent.dto.AgentConfigDto> getConfig(@PathVariable java.util.UUID id) {
        return ResponseEntity.ok(agentService.getConfig(id));
    }

    @PutMapping("/{id}/config")
    public ResponseEntity<com.voiceai.contact.domain.agent.dto.AgentConfigDto> updateConfig(
            @PathVariable java.util.UUID id,
            @RequestBody com.voiceai.contact.domain.agent.dto.AgentConfigDto request) {
        return ResponseEntity.ok(agentService.updateConfig(id, request));
    }

    @ExceptionHandler(com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException.class)
    public ResponseEntity<java.util.Map<String, String>> handleInvalidProviderCapability(com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException ex) {
        return ResponseEntity.badRequest().body(java.util.Map.of(
                "error", "INVALID_PROVIDER_CAPABILITY",
                "message", "The selected provider capability combination is not supported."
        ));
    }
}
