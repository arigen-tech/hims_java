package com.hims.response;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
public class OtSurgeryDetailResponse {
    private String status;
    private Long otBookingId;
    private Long otSurgeryExecutionId;
    private Long otSurgeryDetailId;
    private LocalDateTime surgeryStartDatetime;
    private LocalDateTime surgeryEndDatetime;
    private String executionStatus;
    private Long primarySurgeonId;
    private Long assistantSurgeonId;
    private String preOpDiagnosis;
    private String postOpDiagnosis;
    private String procedurePerformed;
    private String operativeFindings;
    private String operativeNotes;
    private BigDecimal estimatedBloodLossMl;
    private String drainPlaced;
    private String complication;
    private String complicationRemarks;
    private String specimenCollected;
    private String postOperativeNotes;
    private String postOperativeInstructions;
    private String lastChgBy;
    private LocalDateTime lastChgDate;
}
