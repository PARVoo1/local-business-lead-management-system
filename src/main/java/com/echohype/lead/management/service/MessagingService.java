package com.echohype.lead.management.service;

import com.echohype.lead.management.dto.MessageResponseDto;
import com.echohype.lead.management.dto.ReplyRequestDto;
import com.echohype.lead.management.entity.Channel;
import com.echohype.lead.management.entity.Lead;
import com.echohype.lead.management.entity.Message;
import com.echohype.lead.management.entity.MessageDirection;
import com.echohype.lead.management.entity.SenderType;
import com.echohype.lead.management.entity.Status;
import com.echohype.lead.management.entity.User;
import com.echohype.lead.management.exception.LeadNotFoundException;
import com.echohype.lead.management.exception.MetaApiException;
import com.echohype.lead.management.repository.LeadRepository;
import com.echohype.lead.management.repository.MessageRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class MessagingService {

    private final LeadRepository leadRepository;
    private final MessageRepository messageRepository;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Value("${meta.api.version:v27.0}")
    private String apiVersion;

    public List<MessageResponseDto> getMessagesForLead(Long leadId, String loggedInUsername) {
        Lead lead = getAuthorizedLead(leadId, loggedInUsername);
        return messageRepository.findByLeadIdOrderByCreatedAtAsc(lead.getId())
                .stream()
                .map(this::toDto)
                .toList();
    }

    public MessageResponseDto replyToLead(Long leadId, ReplyRequestDto request, String loggedInUsername) {
        if (request == null) {
            throw new IllegalArgumentException("Reply payload is required");
        }
        Lead lead = getAuthorizedLead(leadId, loggedInUsername);
        User owner = lead.getUser();

        if (lead.getChannel() == null || lead.getChannel() == Channel.WEBSITE) {
            throw new IllegalArgumentException("Direct replies are only supported for WhatsApp and Instagram leads");
        }
        if (!hasText(lead.getExternalContactId())) {
            throw new IllegalArgumentException("Lead does not have a valid external contact ID for replies");
        }

        String externalMessageId;
        String storedContent;

        if (lead.getChannel() == Channel.WHATSAPP) {
            if (!hasText(owner.getWhatsappNumberId()) || !hasText(owner.getWhatsappAccessToken())) {
                throw new IllegalArgumentException("WhatsApp is not connected for this account");
            }
            boolean isTemplate = hasText(request.getTemplateName());
            if (!isTemplate && !hasText(request.getText())) {
                throw new IllegalArgumentException("Either text or templateName must be provided");
            }

            String url = UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/{version}/{phoneNumberId}/messages")
                    .buildAndExpand(apiVersion, owner.getWhatsappNumberId())
                    .toUriString();

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("messaging_product", "whatsapp");
            payload.put("to", lead.getExternalContactId());
            if (isTemplate) {
                String templateName = request.getTemplateName().trim();
                String languageCode = hasText(request.getLanguageCode())
                        ? request.getLanguageCode().trim()
                        : "en_US";
                payload.put("type", "template");
                payload.put("template", Map.of(
                        "name", templateName,
                        "language", Map.of("code", languageCode)
                ));
                storedContent = hasText(request.getText())
                        ? request.getText().trim()
                        : "[Template: " + templateName + "]";
            } else {
                String text = request.getText().trim();
                payload.put("type", "text");
                payload.put("text", Map.of("body", text));
                storedContent = text;
            }

            String wabaId = hasText(owner.getWhatsappWabaId()) ? owner.getWhatsappWabaId().trim() : null;
            if (wabaId != null) {
                payload.put("messaging_account_id", wabaId);
            }
            log.info("Sending WhatsApp message via phoneNumberId={}, messaging_account_id={}",
                    owner.getWhatsappNumberId(), wabaId != null ? wabaId : "<not set>");

            String responseBody = sendGraphPost(url, owner.getWhatsappAccessToken(), payload);
            externalMessageId = extractWhatsAppMessageId(responseBody);
        } else if (lead.getChannel() == Channel.INSTAGRAM) {
            if (!hasText(owner.getInstagramId()) || !hasText(owner.getInstagramAccessToken())) {
                throw new IllegalArgumentException("Instagram is not connected for this account");
            }
            if (!hasText(request.getText())) {
                throw new IllegalArgumentException("Reply text is required for Instagram messages");
            }
            String text = request.getText().trim();
            String url = UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/{version}/{instagramId}/messages")
                    .buildAndExpand(apiVersion, owner.getInstagramId())
                    .toUriString();

            Map<String, Object> payload = Map.of(
                    "recipient", Map.of("id", lead.getExternalContactId()),
                    "message", Map.of("text", text)
            );

            String responseBody = sendGraphPost(url, owner.getInstagramAccessToken(), payload);
            externalMessageId = extractInstagramMessageId(responseBody);
            storedContent = text;
        } else {
            throw new IllegalArgumentException("Unsupported reply channel: " + lead.getChannel());
        }

        Message message = new Message();
        message.setLead(lead);
        message.setContent(storedContent);
        message.setDirection(MessageDirection.OUTBOUND);
        message.setSenderType(SenderType.DASHBOARD_HUMAN);
        message.setExternalMessageId(externalMessageId);
        Message savedMessage = messageRepository.save(message);

        lead.setLastMessageAt(LocalDateTime.now());
        if (lead.getStatus() == Status.NEW) {
            lead.setStatus(Status.CONTACTED);
        }
        leadRepository.save(lead);

        log.info("Sent {} reply to lead ID: {}", lead.getChannel(), lead.getId());
        return toDto(savedMessage);
    }

    private Lead getAuthorizedLead(Long leadId, String loggedInUsername) {
        Lead lead = leadRepository.findById(leadId)
                .orElseThrow(() -> new LeadNotFoundException(leadId));
        if (!lead.getUser().getUsername().equals(loggedInUsername)) {
            log.warn("Security Alert: User {} attempted to access messages for lead {} owned by {}",
                    loggedInUsername, leadId, lead.getUser().getUsername());
            throw new SecurityException("You do not have permission to access this lead.");
        }
        return lead;
    }

    private String sendGraphPost(String url, String accessToken, Map<String, Object> payload) {
        try {
            return restClient.post()
                    .uri(url)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException ex) {
            log.warn("Meta Graph API error during reply: status={}", ex.getStatusCode());
            throw MetaApiException.from(ex, objectMapper);
        } catch (Exception ex) {
            log.error("Unexpected error calling Meta Graph API: {}", ex.getMessage());
            throw new MetaApiException(HttpStatus.BAD_GATEWAY, null, "Failed to communicate with Meta Graph API");
        }
    }

    private String extractWhatsAppMessageId(String responseBody) {
        try {
            if (!hasText(responseBody)) {
                return null;
            }
            JsonNode messages = objectMapper.readTree(responseBody).path("messages");
            if (messages.isArray() && !messages.isEmpty()) {
                String id = messages.get(0).path("id").asText();
                return hasText(id) ? id : null;
            }
        } catch (Exception e) {
            log.warn("Could not parse WhatsApp message ID from Meta response");
        }
        return null;
    }

    private String extractInstagramMessageId(String responseBody) {
        try {
            if (!hasText(responseBody)) {
                return null;
            }
            String id = objectMapper.readTree(responseBody).path("message_id").asText();
            return hasText(id) ? id : null;
        } catch (Exception e) {
            log.warn("Could not parse Instagram message_id from Meta response");
        }
        return null;
    }

    private MessageResponseDto toDto(Message message) {
        MessageResponseDto dto = new MessageResponseDto();
        dto.setId(message.getId());
        dto.setLeadId(message.getLead() != null ? message.getLead().getId() : null);
        dto.setContent(message.getContent());
        dto.setDirection(message.getDirection() != null ? message.getDirection().name() : null);
        dto.setSenderType(message.getSenderType() != null ? message.getSenderType().name() : null);
        dto.setExternalMessageId(message.getExternalMessageId());
        dto.setCreatedAt(message.getCreatedAt());
        return dto;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
