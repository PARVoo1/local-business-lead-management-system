package com.echohype.lead.management.service;

import com.echohype.lead.management.entity.EmailOtp;
import com.echohype.lead.management.exception.OtpCooldownException;
import com.echohype.lead.management.repository.EmailOtpRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class EmailOtpService {

    public static final Duration OTP_TTL = Duration.ofMinutes(10);
    public static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
    public static final int MAX_ATTEMPTS = 5;

    private final EmailOtpRepository emailOtpRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final SecureRandom secureRandom = new SecureRandom();

    public void issueOtp(String normalizedEmail) {
        invalidateActiveOtps(normalizedEmail);

        String otp = String.format("%06d", secureRandom.nextInt(1_000_000));
        LocalDateTime now = LocalDateTime.now();

        EmailOtp entity = new EmailOtp();
        entity.setEmail(normalizedEmail);
        entity.setOtpHash(passwordEncoder.encode(otp));
        entity.setExpiresAt(now.plus(OTP_TTL));
        entity.setAttempts(0);
        entity.setLastSentAt(now);
        entity.setUsed(false);

        emailOtpRepository.save(entity);
        emailService.sendOtpEmail(normalizedEmail, otp);
        log.info("Issued email verification OTP for {}", normalizedEmail);
    }

    public void resendOtp(String normalizedEmail) {
        Optional<EmailOtp> latestOpt = emailOtpRepository.findFirstByEmailOrderByLastSentAtDesc(normalizedEmail);
        if (latestOpt.isPresent()) {
            LocalDateTime allowedAt = latestOpt.get().getLastSentAt().plus(RESEND_COOLDOWN);
            if (LocalDateTime.now().isBefore(allowedAt)) {
                throw new OtpCooldownException("Please wait 60 seconds before requesting another OTP.");
            }
        }
        issueOtp(normalizedEmail);
    }

    public void verifyOtp(String normalizedEmail, String rawOtp) {
        if (rawOtp == null || rawOtp.isBlank()) {
            throw new BadCredentialsException("OTP code is required");
        }

        EmailOtp otpEntity = emailOtpRepository.findFirstByEmailAndUsedFalseOrderByLastSentAtDesc(normalizedEmail)
                .orElseThrow(() -> new BadCredentialsException("No active OTP found. Please request a new code."));

        if (otpEntity.getExpiresAt().isBefore(LocalDateTime.now())) {
            otpEntity.setUsed(true);
            emailOtpRepository.save(otpEntity);
            throw new BadCredentialsException("OTP has expired. Please request a new code.");
        }

        if (otpEntity.getAttempts() >= MAX_ATTEMPTS) {
            otpEntity.setUsed(true);
            emailOtpRepository.save(otpEntity);
            throw new BadCredentialsException("Maximum OTP verification attempts exceeded. Please request a new code.");
        }

        if (!passwordEncoder.matches(rawOtp.trim(), otpEntity.getOtpHash())) {
            int updatedAttempts = otpEntity.getAttempts() + 1;
            otpEntity.setAttempts(updatedAttempts);
            if (updatedAttempts >= MAX_ATTEMPTS) {
                otpEntity.setUsed(true);
            }
            emailOtpRepository.save(otpEntity);
            throw new BadCredentialsException("Invalid OTP code");
        }

        otpEntity.setUsed(true);
        emailOtpRepository.save(otpEntity);
    }

    private void invalidateActiveOtps(String normalizedEmail) {
        List<EmailOtp> activeOtps = emailOtpRepository.findByEmailAndUsedFalse(normalizedEmail);
        if (!activeOtps.isEmpty()) {
            for (EmailOtp active : activeOtps) {
                active.setUsed(true);
            }
            emailOtpRepository.saveAll(activeOtps);
        }
    }
}
