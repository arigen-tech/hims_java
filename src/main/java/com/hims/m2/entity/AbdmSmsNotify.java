package com.hims.m2.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "abdm_sms_notify")
public class AbdmSmsNotify {

    @Id
    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "patient_id", nullable = false, length = 64)
    private String patientId;

    @Column(name = "phone_masked", nullable = false, length = 20)
    private String phoneMasked;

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