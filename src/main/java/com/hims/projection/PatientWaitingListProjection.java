package com.hims.projection;

import java.time.LocalDate;

public interface PatientWaitingListProjection {

    Long getVisitId();
    Long getPatientId();
    String getPatientName();

    Boolean getIsAbhaLinked();

    String getAbhaNumber();

    String getAbhaAddress();
    Integer getPatientAge();
    String getMobileNumber();
    String getVisitType();
    Long getDoctorId();
    String getDoctorName();
    String getTokenNo();
    String getRelation();
    String getGender();
    LocalDate getDob();
    String getDepartmentName();
    LocalDate getOpdDate();
}
