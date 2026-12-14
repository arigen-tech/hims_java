package com.hims.m2.source;

import com.hims.constants.AppConstants;
import com.hims.m2.fhir.IPDPrescriptionsBundleBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** IP pharmacy care context: sourceId = inpatient.inpatient_id. Ready = discharged and at least one issued medicine. */
@Component
@Transactional
@RequiredArgsConstructor
public class IpPharSource extends AbstractSource {

    private final IPDPrescriptionsBundleBuilder builder;

    /** Shared by every query below; the alias "ip" is the inpatient row. */


    /** Ready if discharged and at least one prescription exists and one prescription has an issue record. */
    private static final String READY_SQL = """
        INNER JOIN mas_admission_status mas
            ON mas.admission_status_id = ip.admission_status

        WHERE mas.status_code IN (:codes)

          -- At least one prescription must be issued
          AND EXISTS (
              SELECT 1
              FROM ip_medicine_prescription imp
              INNER JOIN ip_medicine_issue imi
                  ON imi.prescription_id = imp.prescription_id
              WHERE imp.inpatient_id = ip.inpatient_id
          )
        """;


    private static final List<String> DISCHARGE_CODES = List.of(
            AppConstants.IP_DISCHARGE_HOME_STATUS_CODE,
            AppConstants.IP_DISCHARGE_OTHER_STATUS_CODE);

//    private final IPPrescriptionBundleBuilder builder;

    public String code() { return "IP_PHAR"; }
    public String hiType() { return "Prescription"; }

    public boolean belongsToPatient(Long id, Long pid) {
        return exists("select count(i) from Inpatient i where i.inpatientId = :id and i.patient.id = :pid", id, pid);
    }

    public boolean isReady(Long id) {
        Number n = (Number) em.createNativeQuery(
                        "SELECT count(*) FROM inpatient ip " + READY_SQL + " AND ip.inpatient_id = :id")
                .setParameter("codes", DISCHARGE_CODES)
                .setParameter("id", id)
                .getSingleResult();
        return n.longValue() > 0;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Candidate> findUnlinked(Long pid) {
        List<Object[]> rows = em.createNativeQuery(
                        "SELECT ip.inpatient_id, ip.admission_no, ip.admission_date FROM inpatient ip "
                                + READY_SQL
                                + " AND ip.patient = :pid AND (ip.abha_linked IS NULL OR ip.abha_linked <> 'Y')"
                                + " ORDER BY ip.inpatient_id DESC")
                .setParameter("codes", DISCHARGE_CODES)
                .setParameter("pid", pid)
                .getResultList();
        List<Candidate> out = new ArrayList<>();
        for (Object[] r : rows) {
            String no = r[1] == null ? String.valueOf(r[0]) : String.valueOf(r[1]);
            LocalDate d = r[2] instanceof Date sd ? sd.toLocalDate() : null;
            out.add(new Candidate(((Number) r[0]).longValue(),
                    "IP prescription, admission " + no + (d == null ? "" : " (" + d + ")")));
        }
        return out;
    }

    @Override
    public Long visitIdOf(Long id) {
        return firstId("select i.visit.id from Inpatient i where i.inpatientId = :id and i.visit is not null", id);
    }

    public int markLinked(Long id, Long pid, LocalDateTime at) {
        return update("update Inpatient i set i.abhaLinked = 'Y', i.abhaLinkedAt = :at "
                + "where i.inpatientId = :id and i.patient.id = :pid", id, pid, at);
    }

    public String buildBundleJson(Long id, Instant from, Instant to) {
        return builder.buildJson(id);
    }
}