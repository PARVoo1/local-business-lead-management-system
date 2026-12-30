package com.echohype.lead.management.controller;

import com.echohype.lead.management.dto.InstagramLeadDto;
import com.echohype.lead.management.dto.LeadResponseDto;
import com.echohype.lead.management.dto.MessageResponseDto;
import com.echohype.lead.management.dto.ReplyRequestDto;
import com.echohype.lead.management.dto.WebsiteLeadDto;
import com.echohype.lead.management.dto.WhatsAppLeadDto;
import com.echohype.lead.management.entity.Status;
import com.echohype.lead.management.exception.LeadNotFoundException;
import com.echohype.lead.management.exception.MetaApiException;
import com.echohype.lead.management.service.LeadService;
import com.echohype.lead.management.service.MessagingService;
import com.echohype.lead.management.utils.MetaWebhookSignatureVerifier;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/leads")
@RequiredArgsConstructor
@Slf4j
public class LeadController {


    private final LeadService leadService;
    private final MessagingService messagingService;
    private final MetaWebhookSignatureVerifier signatureVerifier;
    private final ObjectMapper objectMapper;
    @Value("${webhook.secret}")
    private String secret;
    @Value("${meta.verify.token}")
    private String verifyToken;

    @GetMapping("/{platform}")
    public ResponseEntity<String> verifyMetaWebhook(
            @PathVariable String platform,
            @RequestParam("hub.mode") String mode,
            @RequestParam("hub.verify_token") String token,
            @RequestParam("hub.challenge") String challenge) {

        if ("subscribe".equals(mode) && verifyToken.equals(token)) {
            log.info("Successfully verified {} webhook", platform);
            return ResponseEntity.ok(challenge);
        }
        log.warn("Failed webhook verification. Invalid token.");
        return ResponseEntity.status(403).build();
    }

    @PostMapping("/whatsapp")
    public ResponseEntity<Void> whatsappLead(
            @RequestBody String rawPayload,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature) {
        if (!signatureVerifier.isValid(rawPayload, signature)) {
            log.warn("Rejected WhatsApp webhook with missing or invalid X-Hub-Signature-256");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            WhatsAppLeadDto dto = objectMapper.readValue(rawPayload, WhatsAppLeadDto.class);
            leadService.saveWhatsappLead(dto);
        } catch (Exception e) {
            log.error("Failed processing WhatsApp webhook payload: {}", e.getMessage(), e);
        }
        return ResponseEntity.ok().build();
    }

    @PostMapping("/instagram")
    public ResponseEntity<Void> instagramLead(
            @RequestBody String rawPayload,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature) {
        if (!signatureVerifier.isValid(rawPayload, signature)) {
            log.warn("Rejected Instagram webhook with missing or invalid X-Hub-Signature-256");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            InstagramLeadDto dto = objectMapper.readValue(rawPayload, InstagramLeadDto.class);
            leadService.saveInstagramLead(dto);
        } catch (Exception e) {
            log.error("Failed processing Instagram webhook payload: {}", e.getMessage(), e);
        }
        return ResponseEntity.ok().build();
    }

    @PostMapping("/website/{userName}")
    public ResponseEntity<Void>saveLead(
            @PathVariable String userName,
            @RequestBody WebsiteLeadDto dto,
            @RequestHeader("X-Webhook-Secret") String secretKey){

        if (secret != null && secretKey != null && MessageDigest.isEqual(
                secret.getBytes(StandardCharsets.UTF_8),
                secretKey.getBytes(StandardCharsets.UTF_8))) {
            leadService.saveLead(dto, userName);
            return ResponseEntity.ok().build();
        } else {
            return ResponseEntity.status(403).build();
        }

    }



    @GetMapping
    public List<LeadResponseDto> getLeads(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer month,
            Principal principal) {

        String loggedInUsername = principal.getName();

        if(status == null) {
            return leadService.search(null,month,loggedInUsername);
        }
        else{
            try {
                Status status1 =Status.valueOf(status.toUpperCase());
                return leadService.search(status1, month,loggedInUsername);
            }catch (IllegalArgumentException e) {
                return  List.of();
            }
        }

    }
    @PatchMapping("/{id}/status")
    public ResponseEntity<Void> updateLead(
            @RequestBody Map<String, String> body,
            @PathVariable Long id,
            Principal principal) {

        String rawStatus = (body != null) ? body.get("status") : null;
        if (rawStatus == null || rawStatus.isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        try {
            Status status1 = Status.valueOf(rawStatus.trim().toUpperCase());
            leadService.updateStatus(id, status1, principal.getName());
            return ResponseEntity.ok().build();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        } catch (LeadNotFoundException e) {
            return ResponseEntity.notFound().build();
        } catch (SecurityException e) {
            return ResponseEntity.status(403).build();
        }
    }

    @GetMapping("/{id}/messages")
    public ResponseEntity<?> getLeadMessages(@PathVariable Long id, Principal principal) {
        try {
            List<MessageResponseDto> messages = messagingService.getMessagesForLead(id, principal.getName());
            return ResponseEntity.ok(messages);
        } catch (LeadNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/{id}/reply")
    public ResponseEntity<?> replyToLead(
            @PathVariable Long id,
            @RequestBody ReplyRequestDto request,
            Principal principal) {
        try {
            MessageResponseDto message = messagingService.replyToLead(id, request, principal.getName());
            return ResponseEntity.ok(message);
        } catch (LeadNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (MetaApiException e) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("error", e.getMessage());
            if (e.getMetaErrorCode() != null) {
                body.put("metaErrorCode", e.getMetaErrorCode());
            }
            return ResponseEntity.status(e.getStatus()).body(body);
        }
    }

}
