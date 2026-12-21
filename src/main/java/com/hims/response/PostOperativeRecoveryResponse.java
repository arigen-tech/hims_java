package com.hims.response;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class PostOperativeRecoveryResponse {
    private Long postOperativeRecoveryId;
    private Long inpatientId;
    private Long otBookingId;
    private Long otSurgeryExecutionId;
    private String receivedBy;
    private LocalDateTime receivedDatetime;
    private String receivingRemarks;
    private String airwayStatus;
    private String oxygenSupport;
    private String nauseaVomiting;
    private String activeBleeding;
    private String consciousness;
    private Short aldreteScore;
    private String clearanceStatus;
    private String clearedBy;
    private LocalDateTime clearanceDatetime;
    private String assessmentRemarks;
    private Long statusId;
    private String statusCode;
    private String statusName;
    private String surgeonInstructions;
    private String anaesthetistInstructions;
    private String createdBy;
    private LocalDateTime createdDate;
    private String lastChgBy;
    private LocalDateTime lastChgDate;
}
