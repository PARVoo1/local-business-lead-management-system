package com.echohype.lead.management.controller;

import com.echohype.lead.management.dto.CreateWhatsAppTemplateRequestDto;
import com.echohype.lead.management.exception.MetaApiException;
import com.echohype.lead.management.service.WhatsAppTemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/whatsapp/templates")
@RequiredArgsConstructor
public class WhatsAppTemplateController {

    private final WhatsAppTemplateService templateService;

    @GetMapping
    public ResponseEntity<?> listTemplates(Principal principal) {
        try {
            List<Map<String, Object>> templates = templateService.getTemplates(principal.getName());
            return ResponseEntity.ok(templates);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (MetaApiException e) {
            return ResponseEntity.status(e.getStatus()).body(metaErrorBody(e));
        }
    }

    @PostMapping
    public ResponseEntity<?> createTemplate(
            @RequestBody CreateWhatsAppTemplateRequestDto request,
            Principal principal) {
        try {
            Map<String, Object> result = templateService.createTemplate(request, principal.getName());
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (MetaApiException e) {
            return ResponseEntity.status(e.getStatus()).body(metaErrorBody(e));
        }
    }

    private Map<String, Object> metaErrorBody(MetaApiException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", e.getMessage());
        if (e.getMetaErrorCode() != null) {
            body.put("metaErrorCode", e.getMetaErrorCode());
        }
        return body;
    }
}
