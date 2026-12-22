package com.hims.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.hims.entity.Inpatient;
import com.hims.entity.OtBooking;
import com.hims.entity.OtSurgeryExecution;
import com.hims.entity.PostOperativeRecovery;
import com.hims.entity.MasOtBookingStatus;
import com.hims.entity.repository.OtSurgeryExecutionRepository;
import com.hims.entity.repository.PostOperativeRecoveryRepository;
import com.hims.exception.SDDException;
import com.hims.mapper.PostOperativeRecoveryMapper;
import com.hims.request.PostOperativeRecoveryRequest;
import com.hims.response.ApiResponse;
import com.hims.response.PostOperativeRecoveryResponse;
import com.hims.service.PostOperativeRecoveryService;
import com.hims.service.OtBookingStatusService;
import com.hims.service.UserContextService;
import com.hims.utils.ResponseUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class PostOperativeRecoveryServiceImpl implements PostOperativeRecoveryService {
    private final OtBookingStatusService bookingStatusService;
    private final PostOperativeRecoveryRepository recoveryRepository;
    private final OtSurgeryExecutionRepository executionRepository;
    private final PostOperativeRecoveryMapper recoveryMapper;
    private final UserContextService userContextService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ApiResponse<PostOperativeRecoveryResponse> create(PostOperativeRecoveryRequest request) {
        OtBooking booking = bookingStatusService.lockBooking(request.getOtBookingId());
        OtSurgeryExecution execution = executionRepository
                .findLockedByOtSurgeryExecutionId(request.getOtSurgeryExecutionId())
                .orElseThrow(() -> new SDDException(HttpStatus.NOT_FOUND.value(), "Surgery execution not found"));
        Inpatient inpatient = validateAssociation(request, execution);
        PostOperativeRecovery recovery = recoveryRepository
                .findFirstByOtSurgeryExecution_OtSurgeryExecutionIdOrderByPostOperativeRecoveryIdDesc(
                        request.getOtSurgeryExecutionId())
                .orElse(null);
        if (recovery != null && (!request.getOtBookingId().equals(recovery.getOtBooking().getOtBookingId())
                || !request.getInpatientId().equals(recovery.getInpatient().getInpatientId())
                || recovery.getBookingStatus() == null
                || !java.util.Objects.equals(recovery.getBookingStatus().getBookingStatusId(),
                        booking.getBookingStatus().getBookingStatusId()))) {
            throw new SDDException(409, "Recovery and booking status do not match");
        }
        MasOtBookingStatus targetStatus = bookingStatusService.validateRecoveryAssessment(booking, request.getStatusCode());
        String userName = userContextService.getCurrentUserFullNameFromToken();
        if (userName == null || userName.isBlank() || userName.length() > 50) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "Received by must contain 1 to 50 characters");
        }
        LocalDateTime now = LocalDateTime.now();
        validateClearance(request, now);
        execution.setReceivedBy(userName);
        execution.setReceivedDatetime(request.getReceivedDatetime());
        execution.setReceivingRemarks(request.getReceivingRemarks());
        execution.setLastChgBy(userName);
        executionRepository.save(execution);

        if (recovery == null) {
            recovery = recoveryMapper.toEntity(request);
            recovery.setCreatedBy(userName);
            recovery.setCreatedDate(now);
        } else {
            recoveryMapper.updateEntity(request, recovery);
        }
        recovery.setInpatient(inpatient);
        recovery.setOtBooking(execution.getOtBooking());
        recovery.setOtSurgeryExecution(execution);
        recovery.setLastChgBy(userName);
        recovery.setLastChgDate(now);
        recovery.setBookingStatus(targetStatus);
        recovery.setClearanceDatetime(bookingStatusService.isReadyForTransfer(targetStatus) ? now : null);
        bookingStatusService.changeStatus(booking, targetStatus, userName, null);
        return ResponseUtils.createSuccessResponse(
                recoveryMapper.toResponse(recoveryRepository.save(recovery)), new TypeReference<>() {});
    }

    private Inpatient validateAssociation(PostOperativeRecoveryRequest request, OtSurgeryExecution execution) {
        OtBooking booking = execution.getOtBooking();
        if (booking == null || !request.getOtBookingId().equals(booking.getOtBookingId())) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "Booking does not match the surgery execution");
        }
        Inpatient inpatient = booking.getOtBookingRequest() == null
                ? null : booking.getOtBookingRequest().getAdmissionId();
        if (inpatient == null || !request.getInpatientId().equals(inpatient.getInpatientId())) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "Inpatient does not match the OT booking");
        }
        return inpatient;
    }

    private void validateClearance(PostOperativeRecoveryRequest request, LocalDateTime clearanceDatetime) {
        if (clearanceDatetime.isBefore(request.getReceivedDatetime())) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "Clearance cannot precede recovery admission");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public ApiResponse<PostOperativeRecoveryResponse> getByExecutionId(Long otSurgeryExecutionId) {
        PostOperativeRecovery recovery = recoveryRepository
                .findFirstByOtSurgeryExecution_OtSurgeryExecutionIdOrderByPostOperativeRecoveryIdDesc(otSurgeryExecutionId)
                .orElseThrow(() -> new SDDException(HttpStatus.NOT_FOUND.value(), "Post-operative recovery not found"));
        return ResponseUtils.createSuccessResponse(recoveryMapper.toResponse(recovery), new TypeReference<>() {});
    }
}
