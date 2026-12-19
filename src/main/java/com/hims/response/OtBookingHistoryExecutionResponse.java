package com.hims.response;

import lombok.Data;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class OtBookingHistoryExecutionResponse extends OtBookingHistoryResponse {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long roomId;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long bedId;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String status;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String executionStatus;

//    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String otTypeName;

//    @JsonInclude(JsonInclude.Include.ALWAYS)
    private BigDecimal otTypePrice;
}
