package com.hims.response;
import lombok.Data;
import java.time.LocalDateTime;
@Data
public class PostRecoveryPatientTransferResponse {
    private Long otSurgeryExecutionId;
    private LocalDateTime transferDatetime;
    private String accompaniedBy;
    private String transferMode;
    private String reasonForTransfer;
    private String transferRemarks;
    private Long statusId;
    private String statusCode;
    private String statusName;
    private String transferredBy;
    private Long fromWardId;
    private Long fromBedId;
    private Long toWardId;
    private Long toBedId;
}
