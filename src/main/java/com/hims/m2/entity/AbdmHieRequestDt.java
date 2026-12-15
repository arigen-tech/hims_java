package com.hims.m2.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

@Getter @Setter
@Entity
@Table(name = "abdm_hie_request_dt")
public class AbdmHieRequestDt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "transaction_id", nullable = false, length = 64)
    private String transactionId;

    @Column(name = "care_context", nullable = false, length = 100)
    private String careContext;

    @Column(name = "patient_id")
    private Long patientId;

    @Column(name = "visit_id")
    private Long visitId;

    @Column(name = "hi_type", length = 30)
    private String hiType;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "message", length = 500)
    private String message;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "source", length = 12)
    private String source;

    @Column(name = "source_id")
    private Long sourceId;

    @Column(name = "checksum", length = 32)
    private String checksum;

    @Column(name = "bundle_json", columnDefinition = "TEXT")
    private String bundleJson;
}