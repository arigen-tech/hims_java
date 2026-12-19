package com.hims.request;

import jakarta.validation.constraints.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class PostRecoveryVitalRequest {
    @NotNull @Positive
    private Long inpatientId;
    @NotNull @Positive
    private Long otSurgeryExecutionId;
    @NotNull
    private LocalDateTime observationDatetime;
    @DecimalMin("0.01") @Digits(integer = 3, fraction = 2)
    @io.swagger.v3.oas.annotations.media.Schema(description = "Temperature in degrees Fahrenheit (°F); stored without conversion", example = "98.6")
    private BigDecimal temperature;
    @PositiveOrZero
    private Integer pulse;
    @PositiveOrZero
    private Integer bpSystolic;
    @PositiveOrZero
    private Integer bpDiastolic;
    @PositiveOrZero
    private Integer respiration;
    @DecimalMin("0") @DecimalMax("100")
    private BigDecimal spo2;
    @Min(0) @Max(10)
    private Integer painScore;
    
    private String consciousness;
    
    private String oxygenSupport;
    @Size(max = 500)
    private String notes;
}
