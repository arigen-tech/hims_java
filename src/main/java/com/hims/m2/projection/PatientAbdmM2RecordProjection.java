package com.hims.m2.projection;

import java.time.LocalDate;

public interface PatientAbdmM2RecordProjection {

     Long getPatientId();
     Long getSourceId();
     String getDepartmentName();

     LocalDate getOrderDate();
     LocalDate getVisitDate();
     String getAbhaLinkedStatus();
     LocalDate getAbhaLinkedDate();
     String getSource();

}
