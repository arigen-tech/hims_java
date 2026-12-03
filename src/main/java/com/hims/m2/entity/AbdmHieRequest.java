package com.hims.m2.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "abdm_hie_request")
public class AbdmHieRequest {
    @Id
    @Column(name = "transaction_id", length = 64)
    private String transactionId;

    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "consent_id", nullable = false, length = 64)
    private String consentId;

    @Column(name = "push_url", nullable = false, length = 500)
    private String pushUrl;

    @Column(name = "hiu_public_key", nullable = false, length = 300)
    private String hiuPublicKey;

    @Column(name = "hiu_nonce", nullable = false, length = 100)
    private String hiuNonce;

    @Column(name = "key_expiry")
    private Instant keyExpiry;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "message", length = 1000)
    private String message;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @Column(name = "date_from")
    private Instant dateFrom;

    @Column(name = "date_to")
    private Instant dateTo;

    @PreUpdate
    void touch() {
        this.updatedAt = LocalDateTime.now();
    }
}