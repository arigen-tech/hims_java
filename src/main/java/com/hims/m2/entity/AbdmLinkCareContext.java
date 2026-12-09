package com.hims.m2.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "abdm_link_care_context")
public class AbdmLinkCareContext {

    @Id
    @Column(name = "id", length = 64)
    private String id;

    @Column(name = "request_id", nullable = false, length = 64)
    private String requestId;

    @Column(name = "patient_id", nullable = false, length = 64)
    private String patientId;

    @Column(name = "abha_address", nullable = false, length = 100)
    private String abhaAddress;

    @Column(name = "reference_number", nullable = false, length = 100)
    private String referenceNumber;

    @Column(name = "display", nullable = false, length = 255)
    private String display;

    @Column(name = "hi_type", length = 40)
    private String hiType;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "message", length = 1000)
    private String message;

    @Column(name = "linked_at")
    private LocalDateTime linkedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @Column(name = "source", length = 12)
    private String source;

    @Column(name = "source_id")
    private Long sourceId;
}