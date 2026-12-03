package com.hims.m2.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "mas_fhir_hi_type")
public class MasFhirHiType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "hi_type_id")
    private Long hiTypeId;

    @Column(name = "hi_type_code", nullable = false, unique = true, length = 100)
    private String hiTypeCode;

    @Column(name = "hi_type_name", nullable = false, length = 200)
    private String hiTypeName;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "fhir_profile_url", length = 500)
    private String fhirProfileUrl;

    @Column(name = "fhir_version", length = 20)
    private String fhirVersion = "R4";

    @Column(name = "status", length = 1)
    private String status = "y";

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @Column(name = "created_date")
    private LocalDateTime createdDate;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "updated_date")
    private LocalDateTime updatedDate;

    @PrePersist
    protected void onCreate() {
        if (createdDate == null) {
            createdDate = LocalDateTime.now();
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedDate = LocalDateTime.now();
    }
}
