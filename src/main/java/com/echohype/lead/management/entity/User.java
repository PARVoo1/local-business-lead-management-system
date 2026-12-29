package com.echohype.lead.management.entity;

import com.echohype.lead.management.utils.EncryptedStringConverter;
import jakarta.persistence.*;
import lombok.Data;

import java.util.List;

@Entity
@Table(name = "users")
@Data
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String username;

    @Column(unique = true)
    private String email;

    private Boolean emailVerified;

    @Enumerated(EnumType.STRING)
    private AuthProvider authProvider = AuthProvider.LOCAL;

    @Column(unique = true)
    private String googleSub;

    @Column(nullable = true)
    private String password;

    private String whatsappWabaId;

    private String whatsappNumberId;

    private String instagramId;

    private String phoneNumber;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "TEXT")
    private String whatsappAccessToken;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(columnDefinition = "TEXT")
    private String instagramAccessToken;

    @Column(length = 512)
    private String metaAccessToken;

    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<Lead> leads;

    @PrePersist
    public void prePersistDefaults() {
        if (this.authProvider == null) {
            this.authProvider = AuthProvider.LOCAL;
        }
    }
}
