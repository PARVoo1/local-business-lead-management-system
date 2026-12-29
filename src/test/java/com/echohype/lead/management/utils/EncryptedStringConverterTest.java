package com.echohype.lead.management.utils;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EncryptedStringConverterTest {

    // Exact 32-byte key encoded in Base64
    private static final String VALID_KEY = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    @Test
    void roundTrip_encryptsAndDecryptsAccurately() {
        EncryptedStringConverter converter = new EncryptedStringConverter(VALID_KEY);
        String token = "EAABsbCS1iHgBO_sample_long_meta_access_token_12345";

        String encrypted = converter.convertToDatabaseColumn(token);
        assertThat(encrypted).isNotEqualTo(token);

        String decrypted = converter.convertToEntityAttribute(encrypted);
        assertThat(decrypted).isEqualTo(token);
    }

    @Test
    void samePlaintext_usesFreshIvAndProducesDifferentCiphertexts() {
        EncryptedStringConverter converter = new EncryptedStringConverter(VALID_KEY);
        String token = "same-secret-token";

        String first = converter.convertToDatabaseColumn(token);
        String second = converter.convertToDatabaseColumn(token);

        assertThat(first).isNotEqualTo(second);
        assertThat(converter.convertToEntityAttribute(first)).isEqualTo(token);
        assertThat(converter.convertToEntityAttribute(second)).isEqualTo(token);
    }

    @Test
    void nullAndBlank_passThroughGracefully() {
        EncryptedStringConverter converter = new EncryptedStringConverter(VALID_KEY);

        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToDatabaseColumn("   ")).isEqualTo("   ");
        assertThat(converter.convertToEntityAttribute(null)).isNull();
        assertThat(converter.convertToEntityAttribute("")).isEqualTo("");
    }

    @Test
    void tamperedCiphertext_failsDecryption() {
        EncryptedStringConverter converter = new EncryptedStringConverter(VALID_KEY);
        String encrypted = converter.convertToDatabaseColumn("secret-token");
        byte[] raw = Base64.getDecoder().decode(encrypted);
        raw[raw.length - 1] ^= 0x01;
        String tampered = Base64.getEncoder().encodeToString(raw);

        assertThatThrownBy(() -> converter.convertToEntityAttribute(tampered))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void invalidKeyLengthOrEncoding_throwsIllegalArgumentException() {
        String shortKey = Base64.getEncoder().encodeToString("too-short-16byte".getBytes());

        assertThatThrownBy(() -> new EncryptedStringConverter(shortKey))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EncryptedStringConverter("not-valid-base64!!!"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EncryptedStringConverter("   "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
