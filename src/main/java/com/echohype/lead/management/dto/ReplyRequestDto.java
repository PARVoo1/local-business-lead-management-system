package com.echohype.lead.management.dto;

import lombok.Data;

@Data
public class ReplyRequestDto {
    private String text;
    private String templateName;
    private String languageCode;
}
