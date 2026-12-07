package com.hims.m2.response;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
public class PatientAbdmM2RecordResponse {

    private Long patientId;
    private  Long sourceId;
    private String source;
    private String documentType;
    private String referenceNo;
    private  String departmentName;
    private LocalDate orderDate;
    private LocalDate visitDate;
    private String abhaLinkedStatus;
    private LocalDate abhaLinkedDate;

}
