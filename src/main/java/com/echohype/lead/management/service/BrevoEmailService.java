package com.echohype.lead.management.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class BrevoEmailService implements EmailService {

    private static final String BREVO_EMAIL_URL = "https://api.brevo.com/v3/smtp/email";

    private final RestClient restClient;

    @Value("${brevo.api.key}")
    private String brevoApiKey;

    @Value("${app.mail.from}")
    private String mailFrom;

    @Value("${app.mail.from-name:Vedrio CRM}")
    private String mailFromName;

    @Override
    public void sendOtpEmail(String recipientEmail, String otp) {
        String htmlContent = """
                <div style="font-family: Arial, sans-serif; max-width: 480px; margin: 0 auto;">
                    <h2>Verify your email</h2>
                    <p>Use the verification code below to complete your sign-up:</p>
                    <p style="font-size: 28px; font-weight: bold; letter-spacing: 6px; margin: 24px 0;">%s</p>
                    <p>This code expires in 10 minutes. If you did not request this, you can safely ignore this email.</p>
                </div>
                """.formatted(otp);

        Map<String, Object> payload = Map.of(
                "sender", Map.of("name", mailFromName, "email", mailFrom),
                "to", List.of(Map.of("email", recipientEmail)),
                "subject", "Your Verification Code",
                "htmlContent", htmlContent
        );

        restClient.post()
                .uri(BREVO_EMAIL_URL)
                .header("api-key", brevoApiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .toBodilessEntity();

        log.info("Dispatched verification OTP email to {}", recipientEmail);
    }
}
