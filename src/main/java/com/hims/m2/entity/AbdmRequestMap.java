package com.hims.m2.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "abdm_request_map")
public class AbdmRequestMap {

    @Id
    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "patient_id", nullable = false, length = 64)
    private String patientId;

    @Column(name = "abha_address", length = 100)
    private String abhaAddress;

    @Column(name = "call_type", nullable = false, length = 30)
    private String callType;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}