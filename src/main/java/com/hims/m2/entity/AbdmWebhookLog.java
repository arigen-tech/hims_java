package com.hims.m2.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "abdm_webhook_log")
public class AbdmWebhookLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "received_at", nullable = false)
    private LocalDateTime receivedAt = LocalDateTime.now();

    /** INBOUND (ABDM -> us) or OUTBOUND (us -> ABDM). */
    @Column(name = "direction", nullable = false, length = 10)
    private String direction = "INBOUND";

    @Column(name = "event_type", length = 40)
    private String eventType;

    @Column(name = "path", nullable = false, length = 300)
    private String path;

    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "patient_id", length = 64)
    private String patientId;

    @Column(name = "abha_address", length = 100)
    private String abhaAddress;

    @Column(name = "payload", columnDefinition = "TEXT")
    private String payload;

    @Column(name = "http_status")
    private Integer httpStatus;

    @Column(name = "duration_ms")
    private Long durationMs;

    /** RECEIVED, PROCESSED, FAILED, DUPLICATE (inbound) | SENT, FAILED (outbound). */
    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;
}