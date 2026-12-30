package com.hims.response;

import lombok.Data;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@JsonIgnoreProperties({"wardId", "wardName", "bedName"})
public class OtBookingHistoryExecutionResponse extends OtBookingHistoryResponse {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private Long roomId;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String status;
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String executionStatus;

//    @JsonInclude(JsonInclude.Include.ALWAYS)
    private String otTypeName;

//    @JsonInclude(JsonInclude.Include.ALWAYS)
    private BigDecimal otTypePrice;

    @Override
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public Long getBedId() {
        return super.getBedId();
    }
}
