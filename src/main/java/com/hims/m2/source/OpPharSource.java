package com.hims.m2.source;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;

@Component
@Transactional
public class OpPharSource extends AbstractSource {

    public String code() { return "OP_PHAR"; }
    public String hiType() { return "Prescription"; }
    @Override public boolean enabled() { return false; }

    public boolean belongsToPatient(Long id, Long pid) {
        return exists("select count(h) from PatientPrescriptionHd h "
                + "where h.prescriptionHdId = :id and h.patientId = :pid", id, pid);
    }

    public boolean isReady(Long id) {
        return exists("select count(h) from PatientPrescriptionHd h "
                + "where h.prescriptionHdId = :id and lower(h.status) = 'y'", id);
    }

    public int markLinked(Long id, Long pid, LocalDateTime at) {
        return update("update PatientPrescriptionHd h set h.abhaLinked = 'Y', h.abhaLinkedAt = :at "
                + "where h.prescriptionHdId = :id and h.patientId = :pid", id, pid, at);
    }

    public String buildBundleJson(Long id, Instant from, Instant to) {
        throw new UnsupportedOperationException("Prescription bundle builder is not written yet");
    }

    @Override
    public Long visitIdOf(Long id) {
        return firstId("select h.visit.id from PatientPrescriptionHd h "
                + "where h.prescriptionHdId = :id and h.visit is not null", id);
    }
}