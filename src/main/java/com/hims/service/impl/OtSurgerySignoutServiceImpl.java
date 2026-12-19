package com.hims.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.hims.entity.OtSurgeryExecution;
import com.hims.entity.repository.*;
import com.hims.mapper.OtChecklistMapper;
import com.hims.request.OtChecklistSubmitRequest;
import com.hims.request.OtSurgerySignoutRequest;
import com.hims.response.*;
import com.hims.service.*;
import com.hims.utils.ResponseUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class OtSurgerySignoutServiceImpl implements OtSurgerySignoutService {
    private final OtSurgeryExecutionRepository executionRepository;
    private final OtChecklistRepository checklistRepository;
    private final OtChecklistItemRepository itemRepository;
    private final OtChecklistSubmissionService checklistService;
    private final OtChecklistMapper checklistMapper;
    private final UserContextService userContextService;
    private final OtSignoutBillingService billingService;

    @Override
    @Transactional
    public ApiResponse<OtSurgerySignoutResponse> save(OtSurgerySignoutRequest request) {
        // Lock the parent so simultaneous draft/submit requests cannot create duplicate headers.
        OtSurgeryExecution execution = executionRepository.findForSurgeryDetailUpdate(request.getOtBookingId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Surgery execution not found"));
        if ("S".equalsIgnoreCase(execution.getStatus()) || execution.getFinalizedDatetime() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Surgery has already been finalized");
        }
        String actor = userContextService.getCurrentUserFullNameFromToken();
        if (actor == null || actor.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User full name is required for sign-out");
        }
        boolean submit = "S".equals(request.getChecklistStatus());
        OtChecklistSubmitRequest checklist = new OtChecklistSubmitRequest();
        checklist.setOtBookingId(request.getOtBookingId());
        checklist.setChecklistStage("POST_OP");
        checklist.setChecklistStatus(submit ? "Y" : "D");
        checklist.setItems(request.getItems().stream().map(item -> {
            var target = new OtChecklistSubmitRequest.OtChecklistItemSubmitRequest();
            target.setChecklistId(item.getChecklistId());
            target.setVerificationStatus(item.getVerificationStatus());
            return target;
        }).toList());
        checklistService.submitSignout(checklist);
        execution.setSignoutRemarks(request.getSignoutRemarks());
        execution.setAdditionalSurgeryRemark(request.getAdditionalSurgeryRemark());
        execution.setLastChgBy(actor);
        if (submit) {
            billingService.addCharges(execution.getOtBooking(), actor, request.getAdditionalSurgeryId());
            LocalDateTime now = LocalDateTime.now();
            execution.setSignoutVerifiedBy(actor);
            execution.setSignoutVerifiedDatetime(now);
            execution.setFinalizedBy(actor);
            execution.setFinalizedDatetime(now);
        }
        execution.setStatus(submit ? "S" : "D");
        executionRepository.save(execution);
        return response(execution);
    }

    @Override
    @Transactional(readOnly = true)
    public ApiResponse<OtSurgerySignoutResponse> getByBookingId(Long otBookingId) {
        OtSurgeryExecution execution = executionRepository.findByOtBooking_OtBookingId(otBookingId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Surgery execution not found"));
        return response(execution);
    }

    private ApiResponse<OtSurgerySignoutResponse> response(OtSurgeryExecution execution) {
        Long bookingId = execution.getOtBooking().getOtBookingId();
        var header = checklistRepository.findByOtBooking_OtBookingIdAndChecklistStage(bookingId, "POST_OP")
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Surgical sign-out checklist not found"));
        var checklist = checklistMapper.toResponse(header,
                itemRepository.findByOtChecklist_OtChecklistIdOrderByOtChecklistItemId(header.getOtChecklistId()));
        var result = new OtSurgerySignoutResponse();
        result.setOtBookingId(bookingId);
        result.setOtSurgeryExecutionId(execution.getOtSurgeryExecutionId());
        result.setOtChecklistId(header.getOtChecklistId());
        result.setChecklistStage(header.getChecklistStage());
        result.setChecklistStatus("COMPLETED".equals(header.getChecklistStatus()) ? "S" : "D");
        result.setItems(checklist.getItems());
        result.setSignoutRemarks(execution.getSignoutRemarks());
        result.setAdditionalSurgeryRemark(execution.getAdditionalSurgeryRemark());
        result.setSignoutVerifiedBy(execution.getSignoutVerifiedBy());
        result.setSignoutVerifiedDatetime(execution.getSignoutVerifiedDatetime());
        result.setFinalizedBy(execution.getFinalizedBy());
        result.setFinalizedDatetime(execution.getFinalizedDatetime());
        result.setStatus(execution.getStatus());
        result.setExecutionStatus(execution.getExecutionStatus());
        return ResponseUtils.createSuccessResponse(result, new TypeReference<>() {});
    }
}
