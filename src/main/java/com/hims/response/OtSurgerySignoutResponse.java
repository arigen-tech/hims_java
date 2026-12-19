package com.hims.response;

import lombok.Data;
import java.time.LocalDateTime;
import java.util.List;

@Data
public class OtSurgerySignoutResponse {
    private Long otBookingId;
    private Long otSurgeryExecutionId;
    private Long otChecklistId;
    private String checklistStage;
    private String checklistStatus;
    private String signoutRemarks;
    private String additionalSurgeryRemark;
    private String signoutVerifiedBy;
    private LocalDateTime signoutVerifiedDatetime;
    private String finalizedBy;
    private LocalDateTime finalizedDatetime;
    private String status;
    private String executionStatus;
    private List<OtChecklistSubmitResponse.ItemResponse> items;
}
