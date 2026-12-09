package com.hims.response;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
public class LabResultValidationResponse {
    private Long resultEntryHeaderId;
    private Long dgOrderHdId;
    private LocalDate orderDate;
    private String dgOrderResultStatus;
    private String source;
}
