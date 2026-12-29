package com.echohype.lead.management.controller;

import com.echohype.lead.management.service.MetaIntegrationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;

@RestController
@RequestMapping("/api/meta")
@RequiredArgsConstructor
public class MetaAuthController {

    private final MetaIntegrationService metaIntegrationService;

    @PostMapping("/connect/whatsapp")
    public ResponseEntity<Map<String, Object>> connectWhatsApp(
            @RequestBody Map<String, String> payload,
            Principal principal) {
        try {
            Map<String, Object> status = metaIntegrationService.connectWhatsApp(
                    payload.get("code"),
                    payload.get("wabaId"),
                    payload.get("phoneNumberId"),
                    principal.getName()
            );
            return ResponseEntity.ok(status);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(502).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/connect/instagram")
    public ResponseEntity<Map<String, Object>> connectInstagram(
            @RequestBody Map<String, String> payload,
            Principal principal) {
        try {
            Map<String, Object> status = metaIntegrationService.connectInstagram(
                    payload.get("code"),
                    payload.get("redirectUri"),
                    principal.getName()
            );
            return ResponseEntity.ok(status);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(502).body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getStatus(Principal principal) {
        try {
            return ResponseEntity.ok(metaIntegrationService.getMetaStatus(principal.getName()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
