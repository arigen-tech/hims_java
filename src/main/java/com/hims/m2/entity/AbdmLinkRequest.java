package com.hims.m2.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "abdm_link_request")
public class AbdmLinkRequest {

    @Id
    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "link_request_id", length = 64, unique = true)
    private String linkRequestId;

    @Column(name = "patient_id", nullable = false, length = 64)
    private String patientId;

    @Column(name = "abha_address", nullable = false, length = 100)
    private String abhaAddress;

    @Column(name = "abha_number", length = 32)
    private String abhaNumber;

    @Column(name = "request_json", nullable = false, columnDefinition = "TEXT")
    private String requestJson;

    @Column(name = "status", nullable = false, length = 30)
    private String status;

    @Column(name = "message", length = 1000)
    private String message;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @PreUpdate
    void touch() {
        this.updatedAt = LocalDateTime.now();
    }
}