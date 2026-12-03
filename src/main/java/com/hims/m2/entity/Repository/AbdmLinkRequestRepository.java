package com.hims.m2.entity.Repository;

import com.hims.m2.entity.AbdmLinkRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AbdmLinkRequestRepository extends JpaRepository<AbdmLinkRequest, String> {

    Optional<AbdmLinkRequest> findByLinkRequestId(String linkRequestId);

    List<AbdmLinkRequest> findByStatusInAndUpdatedAtBefore(Collection<String> statuses, LocalDateTime before);

    /** Overlap guard: is a request for this ABHA address still waiting on ABDM? */
    Optional<AbdmLinkRequest> findFirstByAbhaAddressAndStatusInAndUpdatedAtAfter(
            String abhaAddress, Collection<String> statuses, LocalDateTime after);
}