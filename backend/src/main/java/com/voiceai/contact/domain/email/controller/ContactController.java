package com.voiceai.contact.domain.email.controller;

import com.voiceai.contact.domain.email.dto.ContactFormRequest;
import com.voiceai.contact.domain.email.dto.EnhancedFormRequest;
import com.voiceai.contact.domain.email.service.EmailService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/contact")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "prototype.contact.enabled", havingValue = "true", matchIfMissing = true)
public class ContactController {

    private final EmailService emailService;

    public ContactController(EmailService emailService) {
        this.emailService = emailService;
    }

    @PostMapping("/simple")
    public ResponseEntity<Map<String, String>> handleSimpleContact(@Valid @RequestBody ContactFormRequest request) {
        emailService.sendContactEmail(request);
        return successResponse();
    }

    @PostMapping("/enhanced")
    public ResponseEntity<Map<String, String>> handleEnhancedContact(@Valid @RequestBody EnhancedFormRequest request) {
        emailService.sendEnhancedInquiryEmail(request);
        return successResponse();
    }

    private ResponseEntity<Map<String, String>> successResponse() {
        Map<String, String> response = new HashMap<>();
        response.put("status", "success");
        response.put("message", "Email sent successfully");
        return ResponseEntity.ok(response);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleExceptions(Exception ex) {
        Map<String, String> response = new HashMap<>();
        response.put("status", "error");
        response.put("message", "Request could not be completed.");
        
        
        return ResponseEntity.status(500).body(response);
    }
}
