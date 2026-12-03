package com.hims.m2.schedular;

import com.hims.m2.entity.AbdmLinkRequest;
import com.hims.m2.entity.Repository.AbdmLinkCareContextRepository;
import com.hims.m2.entity.Repository.AbdmLinkRequestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/** Requests whose ABDM callback never arrived are closed as TIMED_OUT so the UI stops polling. */
@Slf4j
@Component
@RequiredArgsConstructor
public class LinkRequestTimeoutJob {

    private final AbdmLinkRequestRepository repo;
    private final AbdmLinkCareContextRepository contextRepo;

    @Scheduled(fixedDelay = 60_000)
    public void closeStuckRequests() {
        List<AbdmLinkRequest> stuck = repo.findByStatusInAndUpdatedAtBefore(
                List.of("TOKEN_REQUESTED", "LINK_REQUESTED"), LocalDateTime.now().minusMinutes(10));
        for (AbdmLinkRequest r : stuck) {
            r.setStatus("TIMED_OUT");
            r.setMessage("No callback received from ABDM within 10 minutes");
            repo.save(r);
            contextRepo.updateStatus(r.getRequestId(), "TIMED_OUT", r.getMessage(), null, LocalDateTime.now());
            log.warn("Link request {} timed out", r.getRequestId());
        }
    }
}