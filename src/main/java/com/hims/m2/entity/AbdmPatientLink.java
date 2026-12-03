package com.hims.m2.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "abdm_patient_link")
public class AbdmPatientLink {
    @Id
    @Column(name = "link_ref_number")
    private String linkRefNumber;

    @Column(name = "transaction_id")
    private String transactionId;

    @Column(name = "patient_id")
    private String patientId;

    @Column(name = "patient_display")
    private String patientDisplay;

    @Column(name = "abha_address")
    private String abhaAddress;

    @Column(name = "visit_ids", length = 1000)
    private String visitIds;   // comma separated

    @Column(name = "status")
    private String status;          // INIT_SENT, LINKED, FAILED

    @Column(name = "message", length = 1000)
    private String message;

    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "otp_hash", length = 100)
    private String otpHash;

    @Column(name = "otp_attempts", nullable = false)
    private int otpAttempts = 0;
}