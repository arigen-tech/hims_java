package com.hims.m2.util;

import com.hims.entity.Patient;
import com.hims.entity.PatientAbhaMapping;
import com.hims.m2.entity.Repository.AbdmAbhaMappingRepository;
import com.hims.m2.entity.Repository.AbdmLinkTokenRepository;
import com.hims.m2.source.IpPharSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Finds final, not yet linked records of patients that have an ABHA mapping. */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class AutoLinkFinder {

    public record Cand(Long patientId, String source, Long id, String display) {}

    public record PatientInfo(Long id, String name, String gender, Integer yearOfBirth,
                              String abhaNumber, String abhaAddress) {}

    /** The patient must have an active ABHA mapping. {0} = the patient id expression. */
    private static final String MAPPED = " and exists (select 1 from PatientAbhaMapping m where m.patient.id = %s "
            + "and (m.isActive is null or m.isActive = true))";

    private static final String NOT_LINKED = " and (%1$s.abhaLinked is null or upper(%1$s.abhaLinked) = 'N') "
            + "and %1$s.abhaLinkedAt is null";

    @PersistenceContext
    private EntityManager em;

    private final AbdmAbhaMappingRepository mappingRepo;
    private final AbdmLinkTokenRepository tokenRepo;

    public List<Cand> findAll(int max) {
        List<Cand> out = new ArrayList<>();

        out.addAll(jpql("OPD", "OPD visit",
                "select o.patient.id, o.opdPatientDetailsId, o.opdDate from OpdPatientDetail o "
                        + "where o.patient is not null and o.visit is not null and lower(o.visit.visitStatus) = 'y'"
                        + NOT_LINKED.formatted("o") + MAPPED.formatted("o.patient.id")
                        + " order by o.opdPatientDetailsId", max));

        out.addAll(jpql("LAB", "Lab order",
                "select o.patientId.id, o.id, o.orderDate from DgOrderHd o "
                        + "where o.patientId is not null and lower(o.resultValidationStatus) = 'y'"
                        + NOT_LINKED.formatted("o") + MAPPED.formatted("o.patientId.id")
                        + " order by o.id", max));

        out.addAll(jpql("RADIO", "Radiology order",
                "select h.patient.id, h.id, h.orderDate from RadOrderHd h "
                        + "where lower(h.reportStatus) = 'y'"
                        + NOT_LINKED.formatted("h") + MAPPED.formatted("h.patient.id")
                        + " order by h.id", max));

        out.addAll(jpql("OP_PHAR", "Prescription",
                "select h.patientId, h.prescriptionHdId, h.prescriptionDate from PatientPrescriptionHd h "
                        + "where lower(h.status) = 'y'"
                        + NOT_LINKED.formatted("h") + MAPPED.formatted("h.patientId")
                        + " order by h.prescriptionHdId", max));

        out.addAll(jpql("IP_DIS", "Discharge summary",
                "select d.inpatient.patient.id, d.dischargeId, d.dischargeDate from IpDischargeSummary d "
                        + "where lower(d.status) = 's'"
                        + NOT_LINKED.formatted("d") + MAPPED.formatted("d.inpatient.patient.id")
                        + " order by d.dischargeId", max));

        out.addAll(ipPhar(max));
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Cand> ipPhar(int max) {
        List<Object[]> rows = em.createNativeQuery(
                        "SELECT ip.patient, ip.inpatient_id, ip.admission_date FROM inpatient ip "
                                + IpPharSource.READY_SQL
                                + " AND (ip.abha_linked IS NULL OR upper(ip.abha_linked) = 'N') AND ip.abha_linked_at IS NULL"
                                + " AND EXISTS (SELECT 1 FROM patient_abha_mapping m WHERE m.patient_id = ip.patient"
                                + "             AND COALESCE(m.is_active, true))"
                                + " ORDER BY ip.inpatient_id")
                .setParameter("codes", IpPharSource.DISCHARGE_CODES)
                .setMaxResults(max)
                .getResultList();
        List<Cand> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(new Cand(((Number) r[0]).longValue(), "IP_PHAR", ((Number) r[1]).longValue(),
                    "IP prescription" + day(r[2])));
        }
        return out;
    }

    private List<Cand> jpql(String source, String label, String query, int max) {
        List<Object[]> rows = em.createQuery(query, Object[].class).setMaxResults(max).getResultList();
        List<Cand> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(new Cand((Long) r[0], source, (Long) r[1], label + day(r[2])));
        }
        return out;
    }

    /** " 2026-12-07" from a date, datetime or sql date; empty when null. */
    private static String day(Object d) {
        if (d == null) return "";
        String s = d.toString();
        return " " + s.substring(0, Math.min(10, s.length()));
    }

    public PatientInfo load(Long patientId) {
        Patient p = em.createQuery("select p from Patient p left join fetch p.patientGender where p.id = :id",
                        Patient.class)
                .setParameter("id", patientId).getResultStream().findFirst().orElse(null);
        PatientAbhaMapping m = mappingRepo.findFirstByPatient_Id(patientId).orElse(null);
        if (p == null || m == null) return null;

        String name = Stream.of(p.getPatientFn(), p.getPatientMn(), p.getPatientLn())
                .filter(s -> s != null && !s.isBlank()).map(String::trim).collect(Collectors.joining(" "));
        String g = p.getPatientGender() == null ? null : p.getPatientGender().getGenderCode();
        String gender = g == null || g.isBlank() ? null
                : ("M".equalsIgnoreCase(g) || "F".equalsIgnoreCase(g)) ? g.trim().toUpperCase() : "O";
        Integer yob = p.getPatientDob() == null ? null : p.getPatientDob().getYear();
        return new PatientInfo(patientId, name, gender, yob, m.getAbhaNumber(), m.getAbhaAddress());
    }

    public boolean hasStoredToken(Long patientId, String abhaAddress) {
        return tokenRepo.findByPatientIdAndAbhaAddress(String.valueOf(patientId), abhaAddress)
                .filter(t -> t.getExpiresAt().isAfter(LocalDateTime.now().plusDays(1)))
                .isPresent();
    }

    /** Patients with a failed, timed-out or still running link request since the given time. */
    @SuppressWarnings("unchecked")
    public Set<String> patientsTriedSince(LocalDateTime since) {
        List<String> ids = em.createNativeQuery(
                        "select distinct patient_id from abdm_link_request where created_at > :since "
                                + "and status in ('FAILED','TIMED_OUT','TOKEN_REQUESTED','LINK_REQUESTED')")
                .setParameter("since", Timestamp.valueOf(since)).getResultList();
        return new HashSet<>(ids);
    }
}
