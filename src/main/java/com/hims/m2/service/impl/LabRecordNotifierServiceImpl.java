package com.hims.m2.service.impl;

import com.hims.m2.entity.AbdmLinkCareContext;
import com.hims.m2.entity.Repository.AbdmLinkNotifyRepository;
import com.hims.m2.request.CareContextNotifyRequest;
import com.hims.m2.request.SmsNotifyRequest;
import com.hims.m2.service.CareContextLinkService;
import com.hims.m2.service.LabRecordNotifierService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Call onResultVerified(resultEntryId) AFTER the lab verification has been committed. Never throws.
 *  - Visit already linked to ABDM  -> notify "DiagnosticReport" (the patient's app shows new records).
 *  - Visit not linked (a lab-only visit, lab billing = Y) -> optionally send the deep-link SMS so the patient
 *    can discover and link it. Switched on with abdm.m2.lab-sms-notify=true.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LabRecordNotifierServiceImpl implements LabRecordNotifierService {

    private static final String SRC = "dg_result_entry_header";

    private final CareContextLinkService careContextLinkService;
    private final AbdmLinkNotifyRepository notifyRepo;
    private final TransactionTemplate tx;

    @Value("${abdm.m2.lab-sms-notify:false}")
    private boolean smsEnabled;

    @PersistenceContext
    private EntityManager em;

    @Override
    public void onResultVerified(Long resultEntryId) {
        try {
            List<Object[]> rows = em.createQuery(
                            "select h.orderHd.visitId.id, h.orderHd.patientId.id from DgResultEntryHeader h " +
                                    "where h.resultEntryId = :id and lower(h.resultStatus) = 'y'", Object[].class)
                    .setParameter("id", resultEntryId).getResultList();
            if (rows.isEmpty()) return;                         // not verified, or no visit (IPD / walk-in without visit)

            String visit = String.valueOf(rows.get(0)[0]);
            String patient = String.valueOf(rows.get(0)[1]);

            long already = em.createQuery(
                            "select count(n) from AbdmLinkNotify n where n.sourceTable = :t and n.sourceId = :i", Long.class)
                    .setParameter("t", SRC).setParameter("i", resultEntryId).getSingleResult();
            if (already > 0) return;                            // this result was already notified

            List<AbdmLinkCareContext> linked = em.createQuery(
                            "select c from AbdmLinkCareContext c where c.patientId = :p and c.referenceNumber = :r " +
                                    "and c.status = 'LINKED' order by c.linkedAt desc", AbdmLinkCareContext.class)
                    .setParameter("p", patient).setParameter("r", visit).setMaxResults(1).getResultList();

            if (linked.isEmpty()) {
                log.info("Result {}: visit {} is not linked to ABDM, no notify", resultEntryId, visit);
                sendDeepLink(patient, Long.valueOf(visit));
                return;
            }

            CareContextNotifyRequest req = new CareContextNotifyRequest();
            req.setPatientId(patient);
            req.setAbhaAddress(linked.get(0).getAbhaAddress());
            req.setReferenceNumber(visit);
            req.setHiTypes(List.of("DiagnosticReport"));

            String requestId = careContextLinkService.notifyNewRecords(req);

            tx.executeWithoutResult(s -> notifyRepo.findById(requestId).ifPresent(n -> {
                n.setSourceTable(SRC);
                n.setSourceId(resultEntryId);
                notifyRepo.save(n);
            }));
        } catch (Exception e) {
            log.warn("Lab notify skipped for result {}: {}", resultEntryId, e.getMessage());
        }
    }

    /** Tells an ABHA patient that their lab report is ready (ABDM sends the SMS). At most one SMS per patient per day. */
    private void sendDeepLink(String patientId, Long visitId) {
        if (!smsEnabled) return;

        Long pid = Long.valueOf(patientId);

        long hasAbha = em.createQuery(
                        "select count(m) from PatientAbhaMapping m where m.patient.id = :p", Long.class)
                .setParameter("p", pid).getSingleResult();
        if (hasAbha == 0) return;                               // no ABHA, nothing to link

        long recent = em.createQuery(
                        "select count(s) from AbdmSmsNotify s where s.patientId = :p and s.createdAt > :since", Long.class)
                .setParameter("p", patientId).setParameter("since", LocalDateTime.now().minusHours(24))
                .getSingleResult();
        if (recent > 0) return;

        List<Object[]> rows = em.createQuery(
                        "select p.patientMobileNumber, v.hospital.hospitalName from Visit v join v.patient p where v.id = :v",
                        Object[].class)
                .setParameter("v", visitId).getResultList();
        if (rows.isEmpty() || rows.get(0)[0] == null || rows.get(0)[1] == null) return;

        String digits = String.valueOf(rows.get(0)[0]).replaceAll("\\D", "");
        if (digits.length() < 10) return;
        String phone = digits.substring(digits.length() - 10);

        SmsNotifyRequest sms = new SmsNotifyRequest();
        sms.setPatientId(patientId);
        sms.setPhoneNo(phone);
        sms.setHipName(String.valueOf(rows.get(0)[1]));
        careContextLinkService.sendSmsNotify(sms);              // the phone number never goes into a log line
    }
}