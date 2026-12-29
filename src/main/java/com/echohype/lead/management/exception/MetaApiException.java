package com.echohype.lead.management.exception;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientResponseException;

@Getter
public class MetaApiException extends RuntimeException {

    private final HttpStatus status;
    private final Integer metaErrorCode;

    public MetaApiException(HttpStatus status, Integer metaErrorCode, String message) {
        super(message);
        this.status = status;
        this.metaErrorCode = metaErrorCode;
    }

    public static MetaApiException from(RestClientResponseException ex, ObjectMapper objectMapper) {
        Integer errorCode = null;
        String errorMessage = "Meta API request failed";
        try {
            String body = ex.getResponseBodyAsString();
            if (body != null && !body.isBlank()) {
                JsonNode errorNode = objectMapper.readTree(body).path("error");
                if (errorNode.has("code") && errorNode.path("code").canConvertToInt()) {
                    errorCode = errorNode.path("code").asInt();
                }
                if (errorNode.hasNonNull("message")) {
                    errorMessage = errorNode.path("message").asText();
                }
            }
        } catch (Exception ignored) {
            // Fall back to generic message without exposing raw payloads
        }

        if (Integer.valueOf(131047).equals(errorCode)) {
            errorMessage = "24-hour customer service window has expired. Please send an approved WhatsApp template message instead. (" + errorMessage + ")";
            return new MetaApiException(HttpStatus.BAD_REQUEST, errorCode, errorMessage);
        }

        HttpStatus httpStatus = ex.getStatusCode().is4xxClientError()
                ? HttpStatus.BAD_REQUEST
                : HttpStatus.BAD_GATEWAY;
        return new MetaApiException(httpStatus, errorCode, errorMessage);
    }
}
