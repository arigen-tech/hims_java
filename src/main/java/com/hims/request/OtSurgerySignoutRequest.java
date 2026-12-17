package com.hims.request;

import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import lombok.Data;
import java.util.List;

@Data
public class OtSurgerySignoutRequest {
    @NotNull @Positive
    private Long otBookingId;
    @NotNull @Pattern(regexp = "[DS]", message = "checklistStatus must be D (Draft) or S (Submit)")
    private String checklistStatus;
    @Size(max = 4000)
    private String signoutRemarks;
    private String additionalSurgeryRemark;
    private List<@NotNull @Positive Long> additionalSurgeryId;
    @NotNull @Valid
    private List<@NotNull SignoutChecklistItem> items;

    @Data
    @Schema(name = "OtSurgerySignoutChecklistItem")
    public static class SignoutChecklistItem {
        @NotNull @Positive
        private Long checklistId;
        @NotNull @Pattern(regexp = "YES|NO|NA")
        private String verificationStatus;
    }
}
