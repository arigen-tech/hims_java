package com.hims.m2.source;

import com.hims.m2.fhir.DiagnosticReportBundleBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Component
@Transactional
@RequiredArgsConstructor
public class LabSource extends AbstractSource {

    private final DiagnosticReportBundleBuilder builder;

    public String code() { return "LAB"; }
    public String hiType() { return "DiagnosticReport"; }

    public boolean belongsToPatient(Long id, Long pid) {
        return exists("select count(o) from DgOrderHd o where o.id = :id and o.patientId.id = :pid", id, pid);
    }

    public boolean isReady(Long id) {
        return exists("select count(o) from DgOrderHd o where o.id = :id "
                + "and lower(o.resultValidationStatus) = 'y'", id);
    }

    public int markLinked(Long id, Long pid, LocalDateTime at) {
        return update("update DgOrderHd o set o.abhaLinked = 'Y', o.abhaLinkedAt = :at "
                + "where o.id = :id and o.patientId.id = :pid", id, pid, at);
    }

    @Override
    public List<Candidate> findUnlinked(Long pid) {
        List<Object[]> rows = em.createQuery(
                        "select o.id, o.orderDate from DgOrderHd o where o.patientId.id = :pid "
                                + "and lower(o.resultValidationStatus) = 'y' "
                                + "and (o.abhaLinked is null or o.abhaLinked <> 'Y') "
                                + "order by o.id desc", Object[].class)
                .setParameter("pid", pid).getResultList();
        List<Candidate> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(new Candidate((Long) r[0], "Lab order " + r[0] + (r[1] == null ? "" : " (" + r[1] + ")")));
        }
        return out;
    }

    public String buildBundleJson(Long id, Instant from, Instant to) {
        return builder.buildJson(id, from, to);
    }

    @Override
    public Long visitIdOf(Long id) {
        return firstId("select o.visitId.id from DgOrderHd o "
                + "where o.id = :id and o.visitId is not null", id);
    }
}