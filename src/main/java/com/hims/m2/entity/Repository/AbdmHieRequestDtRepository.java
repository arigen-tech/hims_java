package com.hims.m2.entity.Repository;

import com.hims.m2.entity.AbdmHieRequestDt;
import com.hims.m2.projection.AbdmHieProjection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AbdmHieRequestDtRepository extends JpaRepository<AbdmHieRequestDt, Long> {
    List<AbdmHieRequestDt> findByTransactionId(String transactionId);

    @Query(value = """
    SELECT
        dt.id AS "abdmHieRequestDtId",

        TRIM(CONCAT_WS(' ',
            NULLIF(TRIM(p.p_fn), ''),
            NULLIF(TRIM(p.p_mn), ''),
            NULLIF(TRIM(p.p_ln), '')
        )) AS "patientName",

        dt.status AS "status",
        req.request_id AS "requestId",
        dt.transaction_id AS "transactionId",
        req.consent_id AS "consentId",
        dt.hi_type AS "hiType",
        dt.created_at AS "deliverAt"

    FROM abdm_hie_request_dt dt

    INNER JOIN abdm_hie_request req
        ON req.transaction_id = dt.transaction_id

    LEFT JOIN patient p
        ON p.patient_id = dt.patient_id

    WHERE dt.source = :source
      AND dt.source_id = :sourceId

    """, nativeQuery = true)
    Optional<AbdmHieProjection> findBySourceAndSourceId(
            @Param("source") String source,
            @Param("sourceId") Long sourceId
    );
}