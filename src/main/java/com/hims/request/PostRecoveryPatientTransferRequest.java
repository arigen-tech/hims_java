package com.hims.request;
import jakarta.validation.constraints.*;
import lombok.Data;
import java.time.LocalDateTime;
@Data
public class PostRecoveryPatientTransferRequest {
    @NotNull @Positive private Long otSurgeryExecutionId;
    @NotNull @Positive private Long toWardId;
    @NotNull @Positive private Long toBedId;
    @NotNull private LocalDateTime transferDatetime;
    @NotBlank @Size(max = 255) private String accompaniedBy;
    @Size(max = 50) private String transferMode;
    private String reasonForTransfer;
    private String transferRemarks;
}
