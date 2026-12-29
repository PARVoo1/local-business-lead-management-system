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

            user.setInstagramAccessToken(accessToken);

            String instagramId = fetchInstagramId(accessToken);
            if (instagramId != null && !instagramId.isBlank()) {
                user.setInstagramId(instagramId);
            }

            userRepository.save(user);
            log.info("Successfully connected Instagram for user: {}", username);
            return buildStatusResponse(user);
        } catch (IllegalArgumentException e) {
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

    private String fetchInstagramId(String accessToken) {
        try {
            String url = UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/{version}/me/accounts")
                    .queryParam("fields", "instagram_business_account")
                    .buildAndExpand(apiVersion)
                    .toUriString();
            String body = restClient.get()
                    .uri(url)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .retrieve()
                    .body(String.class);
            JsonNode dataArray = objectMapper.readTree(body).path("data");

            if (dataArray.isArray()) {
                for (JsonNode page : dataArray) {
                    JsonNode igAccount = page.path("instagram_business_account");
                    if (!igAccount.isMissingNode() && igAccount.has("id")) {
                        return igAccount.path("id").asText();
                    }
                }
            }
        } catch (Exception e) {
            log.error("Error fetching IG ID: {}", e.getMessage());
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

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private record WhatsAppIds(String wabaId, String phoneNumberId) {}
}
