package com.hims.m2.projection;

import java.time.LocalDate;

public interface PatientAbdmM2RecordProjection {

     Long getPatientId();
     Long getVisitId();
     String getDepartmentName();
     LocalDate getVisitDate();
     String getAbhaLinkedStatus();
     LocalDate getAbhaLinkedDate();
     String getSourceType();

}
