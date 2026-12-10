package com.hims.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class OtSurgeryDetailRequest {
    @NotNull(message = "status is required")
    @Pattern(regexp = "[YDN]", message = "status must be Y, D or N")
    private String status;

    @NotNull @Positive
    private Long otBookingId;
    private LocalDateTime surgeryStartDatetime;
    private LocalDateTime surgeryEndDatetime;
    private Long primarySurgeonId;
    private Long assistantSurgeonId;
    private String preOpDiagnosis;
    private String postOpDiagnosis;
    private String procedurePerformed;
    private String operativeFindings;
    private String operativeNotes;
    @DecimalMin(value = "0.0")
    private BigDecimal estimatedBloodLossMl;
    @Pattern(regexp = "[YNyn]")
    private String drainPlaced = "N";
    @Pattern(regexp = "[YNyn]")
    private String complication = "N";
    private String complicationRemarks;
    @Pattern(regexp = "[YNyn]")
    private String specimenCollected = "N";
    private String postOperativeNotes;
    private String postOperativeInstructions;
}
