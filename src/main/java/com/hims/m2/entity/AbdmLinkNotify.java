package com.hims.m2.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "abdm_link_notify")
public class AbdmLinkNotify {

    @Id
    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "patient_id", nullable = false, length = 64)
    private String patientId;

    @Column(name = "abha_address", nullable = false, length = 100)
    private String abhaAddress;

    @Column(name = "reference_number", nullable = false, length = 100)
    private String referenceNumber;

    @Column(name = "hi_types", nullable = false, length = 300)
    private String hiTypes;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "message", length = 1000)
    private String message;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @Column(name = "source_table", length = 40)
    private String sourceTable;

    @Column(name = "source_id")
    private Long sourceId;

    @PreUpdate
    void touch() {
        this.updatedAt = LocalDateTime.now();
    }
}