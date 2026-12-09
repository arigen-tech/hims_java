package com.hims.m2.source;

import com.hims.m2.fhir.OpConsultationBundleBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** OPD care context: sourceId = opd_patient_details_id. Final when its visit has visit_status = 'y'. */
@Component
@Transactional
@RequiredArgsConstructor
public class OpdSource extends AbstractSource {

    private final OpConsultationBundleBuilder builder;

    public String code() { return "OPD"; }
    public String hiType() { return "OPConsultation"; }

    public boolean belongsToPatient(Long id, Long pid) {
        return exists("select count(o) from OpdPatientDetail o where o.opdPatientDetailsId = :id "
                + "and o.patient.id = :pid", id, pid);
    }

    /** The OPD record exists and its visit is closed (visit_status = 'y'). */
    public boolean isReady(Long id) {
        return exists("select count(o) from OpdPatientDetail o where o.opdPatientDetailsId = :id "
                + "and o.visit is not null and lower(o.visit.visitStatus) = 'y'", id);
    }

    @Override
    public List<Candidate> findUnlinked(Long pid) {
        List<Object[]> rows = em.createQuery(
                        "select o.opdPatientDetailsId, o.opdDate from OpdPatientDetail o "
                                + "where o.patient.id = :pid "
                                + "and o.visit is not null and lower(o.visit.visitStatus) = 'y' "
                                + "and (o.abhaLinked is null or o.abhaLinked <> 'Y') "
                                + "order by o.opdPatientDetailsId desc", Object[].class)
                .setParameter("pid", pid).getResultList();
        List<Candidate> out = new ArrayList<>();
        for (Object[] r : rows) {
            LocalDateTime d = (LocalDateTime) r[1];
            out.add(new Candidate((Long) r[0], "OPD visit " + (d == null ? r[0] : d.toLocalDate())));
        }
        return out;
    }

    public int markLinked(Long id, Long pid, LocalDateTime at) {
        return update("update OpdPatientDetail o set o.abhaLinked = 'Y', o.abhaLinkedAt = :at "
                + "where o.opdPatientDetailsId = :id and o.patient.id = :pid", id, pid, at);
    }

    public String buildBundleJson(Long id, Instant from, Instant to) {
        return builder.buildJson(id);
    }

    @Override
    public Long visitIdOf(Long id) {
        return firstId("select o.visit.id from OpdPatientDetail o "
                + "where o.opdPatientDetailsId = :id and o.visit is not null", id);
    }
}