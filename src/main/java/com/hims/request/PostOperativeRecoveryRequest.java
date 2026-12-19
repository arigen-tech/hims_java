package com.hims.request;

import jakarta.validation.constraints.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class PostOperativeRecoveryRequest {
    @NotNull @Positive
    private Long inpatientId;
    @NotNull @Positive
    private Long otBookingId;
    @NotNull @Positive
    private Long otSurgeryExecutionId;
    @NotNull
    private LocalDateTime receivedDatetime;
    private String receivingRemarks;
    @Size(max = 50)
    private String airwayStatus;
    @Size(max = 50)
    private String oxygenSupport;
    @Size(max = 50)
    private String nauseaVomiting;
    @Pattern(regexp = "[YN]")
    private String activeBleeding;
    @Size(max = 50)
    private String consciousness;
    @Min(0) @Max(10)
    private Short aldreteScore;
    @NotBlank @Size(max = 50)
    private String clearanceStatus;
    @Size(max = 255)
    private String clearedBy;
    
    
    private String assessmentRemarks;
    @NotBlank @Pattern(regexp = "[PUR]")
    private String status;
    
    private String surgeonInstructions;
    
    private String anaesthetistInstructions;
}
