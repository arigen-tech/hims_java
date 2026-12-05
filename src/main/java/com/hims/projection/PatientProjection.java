package com.hims.projection;

public interface PatientProjection {

    Long getId();
    String getFullName();
    String getPatientMobileNumber();
    String getUhidNo();
    String getPatientAge();
    String getGender();
    String getAddress();
    String getRelation();
    String getPatientEmailId();
    String getPatientAbhaId();

    String getPatientAbhaAddress();

    Boolean getIsPatientAbhaLinked();
}
