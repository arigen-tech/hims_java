package com.hims.m2.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SmsNotifyRequest {

    @NotBlank
    private String patientId;

    /** Patient's mobile number, digits only (10 digits). */
    @NotBlank
    @Pattern(regexp = "\\d{10}", message = "phoneNo must be 10 digits")
    private String phoneNo;

    /** Hospital name shown in the SMS. */
    @NotBlank
    private String hipName;
}