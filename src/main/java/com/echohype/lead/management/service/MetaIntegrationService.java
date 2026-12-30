package com.echohype.lead.management.service;

import com.echohype.lead.management.entity.User;
import com.echohype.lead.management.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class MetaIntegrationService {

    private final UserRepository userRepository;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Value("${meta.app.id}")
    private String appId;

    @Value("${meta.app.secret}")
    private String appSecret;

    @Value("${meta.redirect.uri}")
    private String redirectUri;

    @Value("${meta.api.version:v27.0}")
    private String apiVersion;

    public Map<String, Object> connectWhatsApp(String code, String wabaId, String phoneNumberId, String username) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("Authorization code is required");
        }
        User user = userRepository.findByUsername(username);
        if (user == null) {
            throw new IllegalArgumentException("User not found");
        }

        try {
            // Omit redirect_uri for Embedded Signup v4/v5 JS SDK codes
            String tokenUrl = UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/{version}/oauth/access_token")
                    .queryParam("client_id", appId)
                    .queryParam("client_secret", appSecret)
                    .queryParam("code", code)
                    .buildAndExpand(apiVersion)
                    .toUriString();

            String tokenBody = restClient.get()
                    .uri(tokenUrl)
                    .retrieve()
                    .body(String.class);

            JsonNode tokenRoot = objectMapper.readTree(tokenBody);
            String accessToken = tokenRoot.path("access_token").asText();
            if (accessToken == null || accessToken.isBlank()) {
                throw new IllegalStateException("Meta did not return a WhatsApp access token");
            }

            user.setWhatsappAccessToken(accessToken);

            String resolvedWabaId = (wabaId != null && !wabaId.isBlank()) ? wabaId.trim() : null;
            String resolvedPhoneNumberId = (phoneNumberId != null && !phoneNumberId.isBlank())
                    ? phoneNumberId.trim()
                    : null;

            if (resolvedWabaId == null || resolvedPhoneNumberId == null) {
                WhatsAppIds discovered = fetchWhatsappIds(accessToken);
                if (resolvedWabaId == null) {
                    resolvedWabaId = discovered.wabaId();
                }
                if (resolvedPhoneNumberId == null) {
                    resolvedPhoneNumberId = discovered.phoneNumberId();
                }
            }

            if (resolvedWabaId != null) {
                user.setWhatsappWabaId(resolvedWabaId);
                subscribeToWaba(resolvedWabaId, accessToken);
            }
            if (resolvedPhoneNumberId != null) {
                user.setWhatsappNumberId(resolvedPhoneNumberId);
            }

            userRepository.save(user);
            log.info("Successfully connected WhatsApp for user: {}", username);
            return buildStatusResponse(user);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to connect WhatsApp for user {}: {}", username, e.getMessage());
            throw new RuntimeException("WhatsApp Meta API connection failed");
        }
    }

    public Map<String, Object> connectInstagram(String code, String requestRedirectUri, String username) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("Authorization code is required");
        }
        User user = userRepository.findByUsername(username);
        if (user == null) {
            throw new IllegalArgumentException("User not found");
        }

        String effectiveRedirectUri = (requestRedirectUri != null && !requestRedirectUri.isBlank())
                ? requestRedirectUri.trim()
                : redirectUri;

        try {
            // Instagram API with Unified Login requires redirect_uri
            String tokenUrl = UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/{version}/oauth/access_token")
                    .queryParam("client_id", appId)
                    .queryParam("client_secret", appSecret)
                    .queryParam("redirect_uri", effectiveRedirectUri)
                    .queryParam("code", code)
                    .buildAndExpand(apiVersion)
                    .toUriString();

            String tokenBody = restClient.get()
                    .uri(tokenUrl)
                    .retrieve()
                    .body(String.class);

            JsonNode tokenRoot = objectMapper.readTree(tokenBody);
            String accessToken = tokenRoot.path("access_token").asText();
            if (accessToken == null || accessToken.isBlank()) {
                throw new IllegalStateException("Meta did not return an Instagram access token");
            }

            String instagramId = fetchInstagramId(accessToken);
            if (instagramId == null || instagramId.isBlank()) {
                throw new IllegalStateException(
                        "Meta token succeeded, but no assigned Instagram professional account was returned");
            }

            user.setInstagramAccessToken(accessToken);
            user.setInstagramId(instagramId);
            subscribeToInstagram(instagramId, accessToken);

            userRepository.save(user);
            log.info("Successfully connected Instagram (ID: {}) for user: {}", instagramId, username);
            return buildStatusResponse(user);
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to connect Instagram for user {}: {}", username, e.getMessage());
            throw new RuntimeException("Instagram Meta API connection failed");
        }
    }

    public Map<String, Object> getMetaStatus(String username) {
        User user = userRepository.findByUsername(username);
        if (user == null) {
            throw new IllegalArgumentException("User not found");
        }
        return buildStatusResponse(user);
    }

    private Map<String, Object> buildStatusResponse(User user) {
        boolean whatsappConnected = hasText(user.getWhatsappAccessToken()) && hasText(user.getWhatsappNumberId());
        boolean instagramConnected = hasText(user.getInstagramAccessToken()) && hasText(user.getInstagramId());

        Map<String, Object> status = new LinkedHashMap<>();
        status.put("whatsappConnected", whatsappConnected);
        status.put("instagramConnected", instagramConnected);
        status.put("whatsappWabaId", user.getWhatsappWabaId());
        status.put("whatsappNumberId", user.getWhatsappNumberId());
        status.put("instagramId", user.getInstagramId());
        return status;
    }

    private void subscribeToWaba(String wabaId, String accessToken) {
        try {
            String subscribeUrl = UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/{version}/{wabaId}/subscribed_apps")
                    .buildAndExpand(apiVersion, wabaId)
                    .toUriString();
            restClient.post()
                    .uri(subscribeUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .retrieve()
                    .toBodilessEntity();
            log.info("Subscribed CRM app to WABA: {}", wabaId);
        } catch (Exception e) {
            log.error("Error subscribing to WABA {}: {}", wabaId, e.getMessage());
        }
    }

    private void subscribeToInstagram(String instagramId, String accessToken) {
        try {
            String subscribeUrl = UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/{version}/{igId}/subscribed_apps")
                    .queryParam("subscribed_fields", "messages,messaging_postbacks,messaging_referral,message_edit")
                    .buildAndExpand(apiVersion, instagramId)
                    .toUriString();
            String resp = restClient.post()
                    .uri(subscribeUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .retrieve()
                    .body(String.class);
            log.info("Subscribed CRM app to Instagram account {}: {}", instagramId, resp);
        } catch (Exception e) {
            log.error("Error subscribing to Instagram account {}: {}", instagramId, e.getMessage());
        }
    }

    private String fetchInstagramId(String accessToken) {
        try {
            // Unified Login uses Business Integration System User tokens:
            // /me returns the system user, so fetch accounts via /me/assigned_instagram_accounts
            String url = UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/{version}/me/assigned_instagram_accounts")
                    .queryParam("fields", "id,username")
                    .buildAndExpand(apiVersion)
                    .toUriString();
            String body = restClient.get()
                    .uri(url)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .retrieve()
                    .body(String.class);
            log.info("Meta assigned_instagram_accounts response: {}", body);

            JsonNode dataArray = objectMapper.readTree(body).path("data");
            if (dataArray.isArray() && !dataArray.isEmpty()) {
                JsonNode first = dataArray.get(0);
                if (first.hasNonNull("id")) {
                    return first.path("id").asText();
                }
            }
        } catch (Exception e) {
            log.error("Error fetching assigned Instagram accounts: {}", e.getMessage());
        }
        return null;
    }

    private WhatsAppIds fetchWhatsappIds(String accessToken) {
        try {
            String businessUrl = UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/{version}/me/businesses")
                    .buildAndExpand(apiVersion)
                    .toUriString();
            String bizBody = restClient.get()
                    .uri(businessUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .retrieve()
                    .body(String.class);
            JsonNode bizData = objectMapper.readTree(bizBody).path("data");

            if (bizData.isArray() && !bizData.isEmpty()) {
                String businessId = bizData.get(0).path("id").asText();
                String wabaUrl = UriComponentsBuilder
                        .fromUriString("https://graph.facebook.com/{version}/{businessId}/owned_whatsapp_business_accounts")
                        .buildAndExpand(apiVersion, businessId)
                        .toUriString();
                String wabaBody = restClient.get()
                        .uri(wabaUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .retrieve()
                        .body(String.class);
                JsonNode wabaData = objectMapper.readTree(wabaBody).path("data");

                if (wabaData.isArray() && !wabaData.isEmpty()) {
                    String wabaId = wabaData.get(0).path("id").asText();
                    String phoneUrl = UriComponentsBuilder
                            .fromUriString("https://graph.facebook.com/{version}/{wabaId}/phone_numbers")
                            .buildAndExpand(apiVersion, wabaId)
                            .toUriString();
                    String phoneBody = restClient.get()
                            .uri(phoneUrl)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                            .retrieve()
                            .body(String.class);
                    JsonNode phoneData = objectMapper.readTree(phoneBody).path("data");

                    String phoneNumberId = (phoneData.isArray() && !phoneData.isEmpty())
                            ? phoneData.get(0).path("id").asText()
                            : null;
                    return new WhatsAppIds(wabaId, phoneNumberId);
                }
            }
        } catch (Exception e) {
            log.error("Error fetching WA IDs: {}", e.getMessage());
        }
        return new WhatsAppIds(null, null);
    }

    public String fetchInstagramUserDisplayName(String igsid, String accessToken) {
        if (!hasText(igsid) || !hasText(accessToken)) {
            return null;
        }
        try {
            String url = UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/{version}/{igsid}")
                    .queryParam("fields", "name,username")
                    .buildAndExpand(apiVersion, igsid.trim())
                    .toUriString();
            String body = restClient.get()
                    .uri(url)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .retrieve()
                    .body(String.class);
            if (!hasText(body)) {
                return null;
            }
            JsonNode root = objectMapper.readTree(body);
            String name = root.path("name").isMissingNode() || root.path("name").isNull()
                    ? null
                    : root.path("name").asText();
            String username = root.path("username").isMissingNode() || root.path("username").isNull()
                    ? null
                    : root.path("username").asText();

            if (hasText(name) && hasText(username)) {
                return name.trim() + " (@" + username.trim() + ")";
            }
            if (hasText(username)) {
                return "@" + username.trim();
            }
            if (hasText(name)) {
                return name.trim();
            }
            return null;
        } catch (Exception e) {
            log.warn("Failed to fetch Instagram display name for IGSID {}: {}", igsid, e.getMessage());
            return null;
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private record WhatsAppIds(String wabaId, String phoneNumberId) {}
}
