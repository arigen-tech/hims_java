package com.hims.m2.response;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
public class AbdmHieResponse {

    private Long abdmHieRequestDtId;
    private String patientName;
    private String status;
    private String requestId;
    private String transactionId;
    private String consentId;
    private  String hiType;
    private LocalDateTime deliverAt;
}
