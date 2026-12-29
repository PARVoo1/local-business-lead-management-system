package com.echohype.lead.management.entity;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "leads")
@Data
public class Lead {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 150, nullable = false)
    private String name;

    private String email;
    private String phoneNumber;
    private String businessName;

    @Column(columnDefinition = "TEXT")
    private String biggestChallenge;

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    private Status status = Status.NEW;

    @Enumerated(EnumType.STRING)
    private Channel channel;

    private String externalContactId;

    private LocalDateTime lastMessageAt;

    private Boolean aiPaused = false;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @PrePersist
    public void prePersistDefaults() {
        if (this.status == null) {
            this.status = Status.NEW;
        }
        if (this.aiPaused == null) {
            this.aiPaused = false;
        }
    }
}
