package com.hims.m2.service.impl;

import com.hims.m2.service.VisitHiTypeService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.hims.constants.AppConstants.LAB;
import static com.hims.constants.AppConstants.OPD;

/**
 * Says which ABDM health-information types a visit can share right now.
 *  - OPConsultation: the visit has an OPD record or a prescription.
 *  - DiagnosticReport: the visit has at least one VERIFIED lab result (result_status = 'y').
 * A visit with a lab billing = N order has both; a separate lab visit (lab billing = Y) has only the second.
 */
@Service
public class VisitHiTypeServiceImpl implements VisitHiTypeService {



    @PersistenceContext
    private EntityManager em;

    @Transactional(readOnly = true)
    public boolean hasOpdRecord(Long visitId) {
        Long opd = em.createQuery(
                        "select count(o) from OpdPatientDetail o where o.visit.id = :id", Long.class)
                .setParameter("id", visitId).getSingleResult();
        if (opd > 0) return true;
        Long rx = em.createQuery(
                        "select count(h) from PatientPrescriptionHd h where h.visit.id = :id", Long.class)
                .setParameter("id", visitId).getSingleResult();
        return rx > 0;
    }

    @Transactional(readOnly = true)
    public boolean hasVerifiedLab(Long visitId) {
        Long n = em.createQuery(
                        "select count(d) from DgResultEntryDetail d "
                                + "where d.resultEntryId.orderHd.visitId.id = :id "
                                + "and lower(d.resultEntryId.resultStatus) = 'y' "
                                + "and ((d.result is not null and trim(d.result) <> '') or d.fixedId is not null)",
                        Long.class)
                .setParameter("id", visitId).getSingleResult();
        return n > 0;
    }

    /** The type the care context is linked with: OPD wins, otherwise lab, otherwise null (nothing to share yet). */
    public String primaryType(Long visitId) {
        if (hasOpdRecord(visitId)) return OPD;
        if (hasVerifiedLab(visitId)) return LAB;
        return null;
    }
}