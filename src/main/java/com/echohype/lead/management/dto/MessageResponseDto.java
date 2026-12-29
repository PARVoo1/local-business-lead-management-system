package com.echohype.lead.management.dto;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class MessageResponseDto {
    private Long id;
    private Long leadId;
    private String content;
    private String direction;
    private String senderType;
    private String externalMessageId;
    private LocalDateTime createdAt;
}
