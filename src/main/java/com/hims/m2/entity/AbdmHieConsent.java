package com.hims.m2.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "abdm_hie_consent")
public class AbdmHieConsent  {
    @Id
    @Column(name = "consent_id", length = 64) private String consentId;
    @Column(name = "status", nullable = false, length = 20) private String status;
    @Column(name = "abha_address", length = 100) private String abhaAddress;
    @Column(name = "hip_id", length = 30) private String hipId;
    @Column(name = "care_contexts", length = 2000) private String careContexts;
    @Column(name = "hi_types", length = 500) private String hiTypes;
    @Column(name = "date_from") private Instant dateFrom;
    @Column(name = "date_to") private Instant dateTo;
    @Column(name = "data_erase_at") private Instant dataEraseAt;
    @Column(name = "purpose_code", length = 20) private String purposeCode;
    @Column(name = "created_at", nullable = false, updatable = false) private LocalDateTime createdAt = LocalDateTime.now();
    @Column(name = "updated_at", nullable = false) private LocalDateTime updatedAt = LocalDateTime.now();

    @PreUpdate
    void touch() { this.updatedAt = LocalDateTime.now(); }
}