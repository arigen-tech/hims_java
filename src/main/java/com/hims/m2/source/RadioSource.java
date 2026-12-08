package com.hims.m2.source;

import com.hims.m2.fhir.RadiologyBundleBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;

@Component
@Transactional
@RequiredArgsConstructor
public class RadioSource extends AbstractSource {

    private final RadiologyBundleBuilder radiologyBundleBuilder;

    public String code() { return "RADIO"; }
    public String hiType() { return "DiagnosticReport"; }
    @Override public boolean enabled() { return true; }          // switch on when the builder exists

    public boolean belongsToPatient(Long id, Long pid) {
        return exists("select count(h) from RadOrderHd h where h.id = :id and h.patient.id = :pid", id, pid);
    }

    public boolean isReady(Long id) {
        return exists("select count(h) from RadOrderHd h where h.id = :id and lower(h.reportStatus) = 'y'", id);
    }

    public int markLinked(Long id, Long pid, LocalDateTime at) {
        return update("update RadOrderHd h set h.abhaLinked = 'Y', h.abhaLinkedAt = :at "
                + "where h.id = :id and h.patient.id = :pid", id, pid, at);
    }

    public String buildBundleJson(Long id, Instant from, Instant to) {
        return radiologyBundleBuilder.buildJson(id);
    }

    @Override
    public Long visitIdOf(Long id) {
        return firstId("select h.visit.id from RadOrderHd h "
                + "where h.id = :id and h.visit is not null", id);
    }
}