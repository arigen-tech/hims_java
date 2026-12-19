package com.hims.projection;
import java.math.BigDecimal;
public interface PendingForOtSurgeryProjection {

    Long getOtBookingId();

    Long getOtBookingDtId();

    Long getOtBookingRequestId();

    Long getSurgeryId();

    String getSurgeryName();

    BigDecimal getSurgeryPrice();

    Long getSurgeryTypeId();

    String getSurgeryTypeName();

    String getSurgeryLevel();

    String getAnesthesiaRequired();
}
