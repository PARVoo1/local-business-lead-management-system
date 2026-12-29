package com.echohype.lead.management.repository;

import com.echohype.lead.management.entity.EmailOtp;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EmailOtpRepository extends JpaRepository<EmailOtp, Long> {

    Optional<EmailOtp> findFirstByEmailAndUsedFalseOrderByLastSentAtDesc(String email);

    Optional<EmailOtp> findFirstByEmailOrderByLastSentAtDesc(String email);

    List<EmailOtp> findByEmailAndUsedFalse(String email);
}
