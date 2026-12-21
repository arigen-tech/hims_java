package com.hims.projection;

public interface OtSurgeryExecutionListProjection {
    Long getOtSurgeryExecutionId();
    java.time.LocalDateTime getSurgeryStartDatetime();
    java.time.LocalDateTime getSurgeryEndDatetime();
    Long getOtBookingId();
    String getBookingNo();
    String getSurgeryName();
    Long getPrimarySurgeonId();
    String getIsAnesthesiaRequired();
    String getAnaesthesiaTypeName();
    Long getOtId();
    String getOtName();
    Long getInpatientId();
    String getAdmissionNo();
    java.time.LocalDate getPatientDob();
    String getMobileNo();
    Long getWardId();
    String getWardName();
    Long getRoomId();
    String getRoomName();
    Long getBedId();
    String getBedNumber();
    String getHandoverGivenBy();
    String getStatus();
    Long getStatusId();
    String getStatusCode();
    String getStatusName();
    String getPatientFirstName();
    String getPatientMiddleName();
    String getPatientLastName();
    String getSurgeonFirstName();
    String getSurgeonMiddleName();
    String getSurgeonLastName();
}
