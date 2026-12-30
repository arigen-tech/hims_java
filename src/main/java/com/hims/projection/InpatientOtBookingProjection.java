package com.hims.projection;

import java.time.LocalDate;

public interface InpatientOtBookingProjection {
    Long getOtBookingId();
    String getOtBookingNo();
    Long getSurgeryId();
    String getSurgeryName();
    LocalDate getSurgeryDate();
    Long getOtId();
    String getOtName();
    Long getBookingStatusId();
    String getStatusName();
    String getPriority();
    Long getSurgeonId();
    String getSurgeonName();
    Long getInpatientId();
}
