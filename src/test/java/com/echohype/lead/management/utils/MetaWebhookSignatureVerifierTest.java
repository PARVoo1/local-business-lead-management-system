package com.echohype.lead.management.utils;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

class MetaWebhookSignatureVerifierTest {

    private static final String APP_SECRET = "my-meta-app-secret";
    private final MetaWebhookSignatureVerifier verifier = new MetaWebhookSignatureVerifier(APP_SECRET);

    @Test
    void validSignature_returnsTrue() throws Exception {
        String payload = "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"123\",\"text\":\"café\"}]}";
        String header = computeSignature(APP_SECRET, payload);

        assertThat(verifier.isValid(payload, header)).isTrue();
    }

    @Test
    void tamperedPayload_returnsFalse() throws Exception {
        String original = "{\"amount\":100}";
        String tampered = "{\"amount\":999}";
        String header = computeSignature(APP_SECRET, original);

        assertThat(verifier.isValid(tampered, header)).isFalse();
    }

    @Test
    void wrongSecret_returnsFalse() throws Exception {
        String payload = "{\"object\":\"instagram\"}";
        String header = computeSignature("different-secret", payload);

        assertThat(verifier.isValid(payload, header)).isFalse();
    }

    @Test
    void missingOrMalformedHeader_returnsFalse() {
        String payload = "{}";

        assertThat(verifier.isValid(payload, null)).isFalse();
        assertThat(verifier.isValid(payload, "")).isFalse();
        assertThat(verifier.isValid(payload, "sha1=abcdef")).isFalse();
        assertThat(verifier.isValid(payload, "sha256=not-matching")).isFalse();
    }

    @Test
    void blankAppSecret_returnsFalse() throws Exception {
        MetaWebhookSignatureVerifier misconfigured = new MetaWebhookSignatureVerifier("   ");
        String payload = "{}";
        assertThat(misconfigured.isValid(payload, computeSignature("   ", payload))).isFalse();
    }

    private String computeSignature(String secret, String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        return "sha256=" + HexFormat.of().formatHex(digest);
    }
}
