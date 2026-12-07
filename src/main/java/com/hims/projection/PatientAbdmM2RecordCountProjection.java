package com.hims.projection;

public interface PatientAbdmM2RecordCountProjection {

    Long getTotalRecords();

    Long getLinkedCount();

    Long getNotLinkedCount();
}
