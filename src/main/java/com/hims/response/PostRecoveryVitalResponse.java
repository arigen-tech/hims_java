package com.hims.response;

import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class PostRecoveryVitalResponse {
    private Long ipVitalsId;
    private Long inpatientId;
    private Long otSurgeryExecutionId;
    private LocalDateTime observationDatetime;
    @io.swagger.v3.oas.annotations.media.Schema(description = "Temperature in degrees Fahrenheit (°F)", example = "98.6")
    private BigDecimal temperature;
    private Integer pulse;
    private Integer bpSystolic;
    private Integer bpDiastolic;
    private Integer respiration;
    private BigDecimal spo2;
    private Integer painScore;
    private String consciousness;
    private String oxygenSupport;
    private String notes;
    private String recordedBy;
    private LocalDateTime lastUpdateDate;
}
