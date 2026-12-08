package com.hims.m2.source;

import com.hims.m2.fhir.OPDPrescriptionBundleBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;

@Component
@Transactional
@RequiredArgsConstructor
public class OpPharSource extends AbstractSource {

    private final OPDPrescriptionBundleBuilder builder;

    public String code() { return "OP_PHAR"; }
    public String hiType() { return "Prescription"; }
    @Override public boolean enabled() { return true; }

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

    @Override
    public Long visitIdOf(Long id) {
        return firstId("select h.visit.id from PatientPrescriptionHd h "
                + "where h.prescriptionHdId = :id and h.visit is not null", id);
    }

    public String buildBundleJson(Long id, Instant from, Instant to) {
        return builder.buildJson(id);
    }
}