package com.hims.m2.entity.Repository;

import com.hims.m2.entity.AbdmWebhookLog;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AbdmWebhookLogRepository extends JpaRepository<AbdmWebhookLog, Long> {

    /** Used for idempotency: has this callback already been processed by an earlier row? */
    boolean existsByPathAndRequestIdAndStatusAndIdNot(String path, String requestId, String status, Long id);
}