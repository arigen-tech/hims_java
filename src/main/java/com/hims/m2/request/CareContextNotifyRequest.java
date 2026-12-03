package com.hims.m2.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/** Tells ABDM that new health records (HI types) were added to an already-linked visit. */
@Getter
@Setter
public class CareContextNotifyRequest {

    /** Sent to ABDM as careContext.patientReference (same value used when the visit was linked). */
    @NotBlank
    private String patientId;

    @NotBlank
    private String abhaAddress;

    /** Sent to ABDM as careContext.careContextReference, e.g. VISIT-017. */
    @NotBlank
    private String referenceNumber;

    /** e.g. OPConsultation, Prescription, DiagnosticReport. */
    @NotEmpty
    private List<String> hiTypes;
}