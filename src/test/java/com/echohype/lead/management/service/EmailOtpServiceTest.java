package com.echohype.lead.management.service;

import com.echohype.lead.management.entity.EmailOtp;
import com.echohype.lead.management.exception.OtpCooldownException;
import com.echohype.lead.management.repository.EmailOtpRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EmailOtpServiceTest {

    @Mock
    private EmailOtpRepository emailOtpRepository;

    @Mock
    private EmailService emailService;

    private BCryptPasswordEncoder passwordEncoder;
    private EmailOtpService otpService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder(4);
        otpService = new EmailOtpService(emailOtpRepository, passwordEncoder, emailService);
    }

    @Test
    void issueOtp_invalidatesPreviousHashesAndSendsSixDigitCode() {
        EmailOtp oldOtp = new EmailOtp();
        oldOtp.setEmail("alice@example.com");
        oldOtp.setUsed(false);
        when(emailOtpRepository.findByEmailAndUsedFalse("alice@example.com")).thenReturn(List.of(oldOtp));

        otpService.issueOtp("alice@example.com");

        assertThat(oldOtp.isUsed()).isTrue();
        verify(emailOtpRepository).saveAll(List.of(oldOtp));

        ArgumentCaptor<String> sentOtpCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendOtpEmail(eq("alice@example.com"), sentOtpCaptor.capture());
        String sentOtp = sentOtpCaptor.getValue();
        assertThat(sentOtp).matches("\\d{6}");

        ArgumentCaptor<EmailOtp> savedCaptor = ArgumentCaptor.forClass(EmailOtp.class);
        verify(emailOtpRepository).save(savedCaptor.capture());
        EmailOtp saved = savedCaptor.getValue();
        assertThat(saved.getOtpHash()).isNotEqualTo(sentOtp);
        assertThat(passwordEncoder.matches(sentOtp, saved.getOtpHash())).isTrue();
        assertThat(saved.isUsed()).isFalse();
        assertThat(saved.getAttempts()).isZero();
        assertThat(saved.getExpiresAt()).isAfter(LocalDateTime.now().plusMinutes(9));
    }

    @Test
    void verifyOtp_matchingCode_marksUsed() {
        EmailOtp entity = new EmailOtp();
        entity.setEmail("alice@example.com");
        entity.setOtpHash(passwordEncoder.encode("123456"));
        entity.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        entity.setAttempts(0);
        entity.setUsed(false);

        when(emailOtpRepository.findFirstByEmailAndUsedFalseOrderByLastSentAtDesc("alice@example.com"))
                .thenReturn(Optional.of(entity));

        otpService.verifyOtp("alice@example.com", "123456");

        assertThat(entity.isUsed()).isTrue();
        verify(emailOtpRepository).save(entity);
    }

    @Test
    void verifyOtp_wrongCode_incrementsAttemptsAndInvalidatesAtMax() {
        EmailOtp entity = new EmailOtp();
        entity.setEmail("alice@example.com");
        entity.setOtpHash(passwordEncoder.encode("123456"));
        entity.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        entity.setAttempts(4);
        entity.setUsed(false);

        when(emailOtpRepository.findFirstByEmailAndUsedFalseOrderByLastSentAtDesc("alice@example.com"))
                .thenReturn(Optional.of(entity));

        assertThatThrownBy(() -> otpService.verifyOtp("alice@example.com", "000000"))
                .isInstanceOf(BadCredentialsException.class);

        assertThat(entity.getAttempts()).isEqualTo(5);
        assertThat(entity.isUsed()).isTrue();
        verify(emailOtpRepository).save(entity);
    }

    @Test
    void verifyOtp_expiredCode_marksUsedAndThrows() {
        EmailOtp entity = new EmailOtp();
        entity.setEmail("alice@example.com");
        entity.setOtpHash(passwordEncoder.encode("123456"));
        entity.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        entity.setAttempts(0);
        entity.setUsed(false);

        when(emailOtpRepository.findFirstByEmailAndUsedFalseOrderByLastSentAtDesc("alice@example.com"))
                .thenReturn(Optional.of(entity));

        assertThatThrownBy(() -> otpService.verifyOtp("alice@example.com", "123456"))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("expired");

        assertThat(entity.isUsed()).isTrue();
        verify(emailOtpRepository).save(entity);
    }

    @Test
    void resendOtp_withinCooldown_throwsOtpCooldownException() {
        EmailOtp recent = new EmailOtp();
        recent.setLastSentAt(LocalDateTime.now().minusSeconds(20));
        when(emailOtpRepository.findFirstByEmailOrderByLastSentAtDesc("alice@example.com"))
                .thenReturn(Optional.of(recent));

        assertThatThrownBy(() -> otpService.resendOtp("alice@example.com"))
                .isInstanceOf(OtpCooldownException.class);

        verify(emailService, never()).sendOtpEmail(any(), any());
    }

    @Test
    void resendOtp_afterCooldown_issuesNewOtp() {
        EmailOtp older = new EmailOtp();
        older.setLastSentAt(LocalDateTime.now().minusSeconds(61));
        when(emailOtpRepository.findFirstByEmailOrderByLastSentAtDesc("alice@example.com"))
                .thenReturn(Optional.of(older));
        when(emailOtpRepository.findByEmailAndUsedFalse("alice@example.com")).thenReturn(List.of());

        otpService.resendOtp("alice@example.com");

        verify(emailService).sendOtpEmail(eq("alice@example.com"), any());
    }
}
