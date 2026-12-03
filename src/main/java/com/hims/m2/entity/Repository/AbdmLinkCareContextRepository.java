package com.hims.m2.entity.Repository;

import com.hims.m2.entity.AbdmLinkCareContext;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

public interface AbdmLinkCareContextRepository extends JpaRepository<AbdmLinkCareContext, String> {

    List<AbdmLinkCareContext> findByRequestId(String requestId);

    /** Is this visit already linked for this patient? (use before sending a new link request) */
    boolean existsByPatientIdAndReferenceNumberAndStatus(String patientId, String referenceNumber, String status);

    /** Moves every visit of a link request to the same status. */
    @Transactional
    @Modifying
    @Query("update AbdmLinkCareContext c set c.status = :status, c.message = :message, "
            + "c.linkedAt = :linkedAt, c.updatedAt = :now where c.requestId = :requestId")
    int updateStatus(@Param("requestId") String requestId,
                     @Param("status") String status,
                     @Param("message") String message,
                     @Param("linkedAt") LocalDateTime linkedAt,
                     @Param("now") LocalDateTime now);
}