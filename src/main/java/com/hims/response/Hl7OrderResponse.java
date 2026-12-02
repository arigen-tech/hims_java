package com.hims.response;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class Hl7OrderResponse {
    private String status;
    private String acknowledgmentCode;
    private String studyInstanceUid;
    private String rawHl7Sent;
    private String acknowledgmentMessage;
}
