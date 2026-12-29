package com.echohype.lead.management.dto;

import lombok.Data;

@Data
public class CreateWhatsAppTemplateRequestDto {
    private String name;
    private String category;
    private String language;
    private String bodyText;
}
