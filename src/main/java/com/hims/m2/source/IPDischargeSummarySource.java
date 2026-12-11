package com.hims.m2.source;

import com.hims.m2.fhir.IPDischargeSummaryBundleBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** IPD discharge care context: sourceId = ip_discharge_summary.discharge_id. Final when status = 'S'. */
@Component
@Transactional
@RequiredArgsConstructor
public class IPDischargeSummarySource extends AbstractSource {

    private final IPDischargeSummaryBundleBuilder builder;

    public String code() { return "IP_DIS"; }
    public String hiType() { return "DischargeSummary"; }

    public boolean belongsToPatient(Long id, Long pid) {
        return exists("select count(d) from IpDischargeSummary d "
                + "where d.dischargeId = :id and d.inpatient.patient.id = :pid", id, pid);
    }

    public boolean isReady(Long id) {
        return exists("select count(d) from IpDischargeSummary d "
                + "where d.dischargeId = :id and lower(d.status) = 's'", id);
    }

    @Override
    public List<Candidate> findUnlinked(Long pid) {
        List<Object[]> rows = em.createQuery(
                        "select d.dischargeId, d.dischargeNumber, d.dischargeDate from IpDischargeSummary d "
                                + "where d.inpatient.patient.id = :pid and lower(d.status) = 's' "
                                + "and (d.abhaLinked is null or d.abhaLinked <> 'Y') "
                                + "order by d.dischargeId desc", Object[].class)
                .setParameter("pid", pid).getResultList();
        List<Candidate> out = new ArrayList<>();
        for (Object[] r : rows) {
            String no = r[1] == null ? String.valueOf(r[0]) : String.valueOf(r[1]);
            LocalDateTime dt = (LocalDateTime) r[2];
            out.add(new Candidate((Long) r[0],
                    "Discharge summary " + no + (dt == null ? "" : " (" + dt.toLocalDate() + ")")));
        }
        return out;
    }

    @Override
    public Long visitIdOf(Long id) {
        return firstId("select d.inpatient.visit.id from IpDischargeSummary d "
                + "where d.dischargeId = :id and d.inpatient.visit is not null", id);
    }

    public int markLinked(Long id, Long pid, LocalDateTime at) {
        return update("update IpDischargeSummary d set d.abhaLinked = 'Y', d.abhaLinkedAt = :at "
                + "where d.dischargeId = :id and d.inpatient.patient.id = :pid", id, pid, at);
    }

    public String buildBundleJson(Long id, Instant from, Instant to) {
        Long inpatientId = firstId("select d.inpatient.inpatientId from IpDischargeSummary d "
                + "where d.dischargeId = :id", id);
        if (inpatientId == null) throw new IllegalStateException("Discharge summary " + id + " not found");
        return builder.buildJson(inpatientId);
    }
}