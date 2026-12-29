package com.echohype.lead.management.service;

import com.echohype.lead.management.dto.CreateWhatsAppTemplateRequestDto;
import com.echohype.lead.management.entity.User;
import com.echohype.lead.management.exception.MetaApiException;
import com.echohype.lead.management.repository.UserRepository;
import com.fasterxml.jackson.core.type.TypeReference;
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

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class WhatsAppTemplateService {

    private static final Set<String> ALLOWED_CATEGORIES = Set.of("UTILITY", "MARKETING", "AUTHENTICATION");

    private final UserRepository userRepository;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Value("${meta.api.version:v27.0}")
    private String apiVersion;

    public List<Map<String, Object>> getTemplates(String username) {
        User user = getConnectedUser(username);
        String url = UriComponentsBuilder
                .fromUriString("https://graph.facebook.com/{version}/{wabaId}/message_templates")
                .buildAndExpand(apiVersion, user.getWhatsappWabaId())
                .toUriString();

        try {
            String responseBody = restClient.get()
                    .uri(url)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.getWhatsappAccessToken())
                    .retrieve()
                    .body(String.class);

            JsonNode data = objectMapper.readTree(responseBody).path("data");
            if (data.isArray()) {
                return objectMapper.convertValue(data, new TypeReference<>() {});
            }
            return List.of();
        } catch (RestClientResponseException ex) {
            log.warn("Meta API error fetching templates: status={}", ex.getStatusCode());
            throw MetaApiException.from(ex, objectMapper);
        } catch (Exception ex) {
            log.error("Unexpected error fetching WhatsApp templates: {}", ex.getMessage());
            throw new MetaApiException(HttpStatus.BAD_GATEWAY, null, "Failed to fetch WhatsApp templates");
        }
    }

    public Map<String, Object> createTemplate(CreateWhatsAppTemplateRequestDto request, String username) {
        if (request == null) {
            throw new IllegalArgumentException("Template request body is required");
        }
        User user = getConnectedUser(username);

        String sanitizedName = sanitizeTemplateName(request.getName());
        if (sanitizedName.isBlank()) {
            throw new IllegalArgumentException("Template name must contain at least one letter or digit");
        }

        String category = request.getCategory() == null
                ? ""
                : request.getCategory().trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_CATEGORIES.contains(category)) {
            throw new IllegalArgumentException("Category must be one of UTILITY, MARKETING, or AUTHENTICATION");
        }

        if (request.getBodyText() == null || request.getBodyText().isBlank()) {
            throw new IllegalArgumentException("bodyText is required");
        }

        String language = (request.getLanguage() != null && !request.getLanguage().isBlank())
                ? request.getLanguage().trim()
                : "en_US";

        String url = UriComponentsBuilder
                .fromUriString("https://graph.facebook.com/{version}/{wabaId}/message_templates")
                .buildAndExpand(apiVersion, user.getWhatsappWabaId())
                .toUriString();

        Map<String, Object> payload = Map.of(
                "name", sanitizedName,
                "category", category,
                "language", language,
                "components", List.of(Map.of(
                        "type", "BODY",
                        "text", request.getBodyText().trim()
                ))
        );

        try {
            String responseBody = restClient.post()
                    .uri(url)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.getWhatsappAccessToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(String.class);

            return objectMapper.readValue(responseBody, new TypeReference<>() {});
        } catch (RestClientResponseException ex) {
            log.warn("Meta API error creating template: status={}", ex.getStatusCode());
            throw MetaApiException.from(ex, objectMapper);
        } catch (Exception ex) {
            log.error("Unexpected error creating WhatsApp template: {}", ex.getMessage());
            throw new MetaApiException(HttpStatus.BAD_GATEWAY, null, "Failed to create WhatsApp template");
        }
    }

    private User getConnectedUser(String username) {
        User user = userRepository.findByUsername(username);
        if (user == null) {
            throw new IllegalArgumentException("User not found");
        }
        if (user.getWhatsappWabaId() == null || user.getWhatsappWabaId().isBlank()
                || user.getWhatsappAccessToken() == null || user.getWhatsappAccessToken().isBlank()) {
            throw new IllegalArgumentException("WhatsApp Business Account is not connected for this user");
        }
        return user;
    }

    String sanitizeTemplateName(String rawName) {
        if (rawName == null) {
            return "";
        }
        return rawName.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_")
                .replaceAll("^_+|_+$", "");
    }
}
