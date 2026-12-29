package com.echohype.lead.management.service;

public interface EmailService {
    void sendOtpEmail(String recipientEmail, String otp);
}
