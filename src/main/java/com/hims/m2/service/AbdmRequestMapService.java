package com.hims.m2.service;

public interface AbdmRequestMapService {

    /** Call right before sending an ABDM request. callType: GENERATE_TOKEN / LINK / NOTIFY. */
    void save(String requestId, Object patientId, String abhaAddress, String callType);

    /** Returns your local patient id for this requestId, or null if unknown. */
    String findPatientId(String requestId);
}