package com.hims.request;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

@Data
public class OtRecoveryTransferRequest {
    @NotNull @Positive
    private Long otBookingId;
    @NotNull @Positive
    private Long bedId;
}
