package com.hims.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class Hl7OrderRequest {
    @NotBlank private String patientId;
    @NotBlank private String firstName;
    @NotBlank private String lastName;
    /** HL7 date format yyyyMMdd. */
    @NotBlank private String dob;
    @NotBlank private String gender;
    private String phone;
    private String visitId;
    private String doctorId;
    private String doctorName;
    private String department;
    @NotBlank private String accessionNumber;
    @NotBlank private String procedureCode;
    @NotBlank private String procedureName;
    @NotBlank private String modality;
    private String studyInstanceUid;
}
