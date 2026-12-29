package com.echohype.lead.management.utils;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

@Component
@Slf4j
public class MetaWebhookSignatureVerifier {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final String SIGNATURE_PREFIX = "sha256=";

    private final String appSecret;

    public MetaWebhookSignatureVerifier(@Value("${meta.app.secret}") String appSecret) {
        this.appSecret = appSecret;
    }

    public boolean isValid(String rawPayload, String signatureHeader) {
        if (appSecret == null || appSecret.isBlank()) {
            log.warn("Meta webhook signature verification failed: meta.app.secret is not configured");
            return false;
        }
        if (rawPayload == null || signatureHeader == null || !signatureHeader.startsWith(SIGNATURE_PREFIX)) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            SecretKeySpec secretKeySpec = new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256);
            mac.init(secretKeySpec);
            byte[] digest = mac.doFinal(rawPayload.getBytes(StandardCharsets.UTF_8));
            String expected = SIGNATURE_PREFIX + HexFormat.of().formatHex(digest);
            return MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    signatureHeader.trim().getBytes(StandardCharsets.UTF_8)
            );
        } catch (GeneralSecurityException e) {
            log.error("Failed to compute HMAC-SHA256 signature for Meta webhook", e);
            return false;
        }
    }
}
