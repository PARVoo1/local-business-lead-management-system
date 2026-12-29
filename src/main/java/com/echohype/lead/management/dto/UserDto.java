package com.echohype.lead.management.dto;

import lombok.Data;

@Data
public class UserDto {
    private String username;
    private String email;
    private String identifier;
    private String password;
}
