package com.hims.projection;

import java.time.LocalDate;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;

public interface OtBookingHistoryProjection {
    Long getId();
    Long getHeaderid();
    Long getPatientId();
    String getUhidNo();
    String getPatientName();
    LocalDate getDob();
    Long getGenderId();
    String getGender();
    Long getWardId();
    String getWardName();
    String getBedName();
    Long getDepartmentId();
    String getDepartmentName();
    LocalDate getPreferredDate();
    LocalTime getPreferredStartTime();
    LocalTime getPreferredEndTime();
    Long getOtId();
    String getOtName();
    String getPacRequired();
    String getPacDone();
    String getChecklistDone();
    LocalDate getScheduledDate();
    LocalTime getScheduledStartTime();
    LocalDateTime getReceivedTime();
    LocalDateTime getBookedDate();
    String getBookingNo();
    Long getPrimarySurgeonId();
    String getSurgeonName();
    String getPriority();
    LocalDateTime getCancelledDate();
    String getCancelledBy();
    Long getBookingStatusId();
    String getStatusName();
    String getExecutionStatus();
    Long getRoomId();
    Long getBedId();
    String getStatus();
    String getOtTypeName();
    BigDecimal getOtTypePrice();
}
