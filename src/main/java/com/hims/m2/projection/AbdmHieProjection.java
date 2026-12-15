package com.hims.m2.projection;

import java.time.LocalDateTime;

public interface AbdmHieProjection {

    Long getAbdmHieRequestDtId();
    String getPatientName();
    String getStatus();
    String  getRequestId();
    String getTransactionId();
    String getConsentId();
    String getHiType();
    LocalDateTime getDeliverAt();

}
