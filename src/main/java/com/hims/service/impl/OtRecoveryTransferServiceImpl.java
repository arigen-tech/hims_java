package com.hims.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.hims.constants.AppConstants;
import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.exception.SDDException;
import com.hims.mapper.OtRecoveryTransferMapper;
import com.hims.request.BedTransferRequest;
import com.hims.request.OtRecoveryTransferRequest;
import com.hims.response.ApiResponse;
import com.hims.response.OtRecoveryTransferResponse;
import com.hims.service.*;
import com.hims.utils.ResponseUtils;
import org.springframework.http.HttpStatus;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OtRecoveryTransferServiceImpl implements OtRecoveryTransferService {
    private final PostOperativeRecoveryRepository recoveryRepository;
    private final OtBookingStatusService bookingStatusService;
    private final OtBookingRepository bookingRepository;
    private final InpatientRepository inpatientRepository;
    private final MasBedRepository bedRepository;
    private final OtSurgeryExecutionRepository executionRepository;
    private final IPDPatientService ipdPatientService;
    private final IpTransferRequestRepository transferRepository;
    private final UserContextService userContextService;
    private final OtRecoveryTransferMapper transferMapper;

    @Value("${ot.recovery.ward.id}")
    private Long recoveryWardId;
    @Value("${ot.recovery.room.id}")
    private Long recoveryRoomId;
    @Value("${ot.recovery.transfer-reason.id}")
    private Long transferReasonId;
    @Value("${bed.status.available.id}")
    private Long availableBedStatusId;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ApiResponse<OtRecoveryTransferResponse> transfer(OtRecoveryTransferRequest request) {
        OtBooking booking = bookingRepository.findLockedByOtBookingId(request.getOtBookingId())
                .orElseThrow(() -> new SDDException(HttpStatus.NOT_FOUND.value(), "OT booking not found"));
        List<OtSurgeryExecution> executions = executionRepository.findByOtBooking_OtBookingIdAndStatus(
                request.getOtBookingId(), AppConstants.STATUS_Y);
        if (executions.isEmpty()) {
            throw new SDDException(HttpStatus.NOT_FOUND.value(), "Active surgery execution not found");
        }
        Inpatient inpatient = getInpatientForTransfer(booking);
        MasBed bed = bedRepository.findLockedByBedId(request.getBedId())
                .orElseThrow(() -> new SDDException(HttpStatus.NOT_FOUND.value(), "Selected bed not found"));
        validateDestination(bed);
        if (inpatient.getBed().getBedId().equals(request.getBedId())) {
            throw new SDDException(HttpStatus.CONFLICT.value(), "Patient is already allocated to the selected bed");
        }
        bedRepository.findLockedByBedId(inpatient.getBed().getBedId())
                .orElseThrow(() -> new SDDException(HttpStatus.NOT_FOUND.value(), "Current bed not found"));
        User doctor = booking.getOtBookingRequest().getPrimarySurgeonId();
        if (doctor == null) {
            doctor = inpatient.getDoctor();
        }
        if (doctor == null) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "No surgeon or inpatient doctor is assigned");
        }
        String handoverGivenBy = userContextService.getCurrentUserFullNameFromToken();
        if (handoverGivenBy == null || handoverGivenBy.isBlank() || handoverGivenBy.length() > 50) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "Handover user name must contain 1 to 50 characters");
        }

        BedTransferRequest transfer = buildTransferRequest(inpatient, bed, doctor);
        IpTransferRequest saved = createAndAcceptTransfer(transfer);
        for (OtSurgeryExecution execution : executions) {
            execution.setHandoverGivenBy(handoverGivenBy);
            execution.setRoom(bed.getRoomId());
            execution.setBed(bed);
            execution.setLastChgBy(handoverGivenBy);
        }
        executionRepository.saveAll(executions);
        return ResponseUtils.createSuccessResponse(
                transferMapper.toResponse(saved, booking.getOtBookingId(), handoverGivenBy), new TypeReference<>() {});
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ApiResponse<com.hims.response.PostRecoveryPatientTransferResponse> transferFromRecovery(
            com.hims.request.PostRecoveryPatientTransferRequest request) {
        Long bookingId = recoveryRepository.findBookingIdByExecutionId(request.getOtSurgeryExecutionId())
                .orElseThrow(() -> new SDDException(404, "Post-operative recovery not found"));
        OtBooking booking = bookingStatusService.lockBooking(bookingId);
        PostOperativeRecovery recovery = findRecovery(request.getOtSurgeryExecutionId());
        MasOtBookingStatus targetStatus = bookingStatusService.validatePatientTransfer(booking);
        if (!bookingId.equals(recovery.getOtBooking().getOtBookingId())
                || !bookingStatusService.isReadyForTransfer(recovery.getBookingStatus())
                || !java.util.Objects.equals(recovery.getBookingStatus().getBookingStatusId(),
                        booking.getBookingStatus().getBookingStatusId())) {
            throw new SDDException(409, "Recovery and booking status do not match");
        }
        if (recovery.getClearanceDatetime() == null || request.getTransferDatetime().isBefore(recovery.getClearanceDatetime())) {
            throw new SDDException(400, "Transfer time cannot precede clearance");
        }
        Inpatient inpatient = getInpatientForTransfer(booking);
        if (!recovery.getInpatient().getInpatientId().equals(inpatient.getInpatientId())
                || !recoveryWardId.equals(inpatient.getAdmittingWardId().getWardId())) {
            throw new SDDException(409, "Patient is not currently in the recovery ward");
        }
        MasBed bed = bedRepository.findLockedByBedId(request.getToBedId())
                .orElseThrow(() -> new SDDException(404, "Destination bed not found"));
        MasRoom room = bed.getRoomId();
        if (room == null || room.getMasWard() == null
                || !request.getToWardId().equals(room.getMasWard().getWardId())
                || !AppConstants.STATUS_Y.equalsIgnoreCase(room.getMasWard().getStatus())
                || !AppConstants.STATUS_Y.equalsIgnoreCase(room.getStatus())
                || !AppConstants.STATUS_Y.equalsIgnoreCase(bed.getStatus())
                || bed.getBedStatusId() == null
                || !availableBedStatusId.equals(bed.getBedStatusId().getBedStatusId())
                || inpatient.getBed().getBedId().equals(bed.getBedId())) {
            throw new SDDException(409, "Destination ward/bed is invalid or unavailable");
        }
        MasBed source = bedRepository.findLockedByBedId(inpatient.getBed().getBedId())
                .orElseThrow(() -> new SDDException(404, "Current bed not found"));
        if (source.getRoomId() == null) throw new SDDException(409, "Current bed has no room");
        User doctor = booking.getOtBookingRequest().getPrimarySurgeonId();
        if (doctor == null) doctor = inpatient.getDoctor();
        if (doctor == null) throw new SDDException(400, "No doctor assigned");
        String actor = userContextService.getCurrentUserFullNameFromToken();
        if (actor == null || actor.isBlank() || actor.length() > 200) {
            throw new SDDException(400, "Transferred by must contain 1 to 200 characters");
        }
        recovery.setFromWardId(inpatient.getAdmittingWardId().getWardId());
        recovery.setFromBedId(source.getBedId());
        BedTransferRequest transfer = buildTransferRequest(inpatient, bed, doctor);
        transfer.setToWard(request.getToWardId());
        transfer.setClinicalNotes(request.getTransferRemarks());
        createAndAcceptTransfer(transfer);
        recovery.setToWardId(request.getToWardId());
        recovery.setToBedId(bed.getBedId());
        recovery.setTransferDatetime(request.getTransferDatetime());
        recovery.setAccompaniedBy(request.getAccompaniedBy());
        recovery.setTransferMode(request.getTransferMode());
        recovery.setReasonForTransfer(request.getReasonForTransfer());
        recovery.setTransferRemarks(request.getTransferRemarks());
        recovery.setBookingStatus(targetStatus);
        recovery.setTransferredBy(actor);
        recovery.setLastChgBy(actor);
        recovery.setLastChgDate(java.time.LocalDateTime.now());
        bookingStatusService.changeStatus(booking, targetStatus, actor, null);
        recoveryRepository.save(recovery);
        return ResponseUtils.createSuccessResponse(patientTransferResponse(recovery), new TypeReference<>() {});
    }

    private PostOperativeRecovery findRecovery(Long executionId) {
        return recoveryRepository.findFirstByOtSurgeryExecution_OtSurgeryExecutionIdOrderByPostOperativeRecoveryIdDesc(executionId)
                .orElseThrow(() -> new SDDException(404, "Post-operative recovery not found"));
    }

    @Override
    @Transactional(readOnly = true)
    public ApiResponse<com.hims.response.PostRecoveryPatientTransferResponse> getPatientTransfer(Long executionId) {
        return ResponseUtils.createSuccessResponse(patientTransferResponse(findRecovery(executionId)), new TypeReference<>() {});
    }

    private com.hims.response.PostRecoveryPatientTransferResponse patientTransferResponse(PostOperativeRecovery recovery) {
        var response = new com.hims.response.PostRecoveryPatientTransferResponse();
        response.setOtSurgeryExecutionId(recovery.getOtSurgeryExecution().getOtSurgeryExecutionId());
        response.setTransferDatetime(recovery.getTransferDatetime());
        response.setAccompaniedBy(recovery.getAccompaniedBy());
        response.setTransferMode(recovery.getTransferMode());
        response.setReasonForTransfer(recovery.getReasonForTransfer());
        response.setTransferRemarks(recovery.getTransferRemarks());
        response.setStatusId(recovery.getBookingStatus().getBookingStatusId());
        response.setStatusCode(recovery.getBookingStatus().getStatusCode());
        response.setStatusName(recovery.getBookingStatus().getStatusName());
        response.setTransferredBy(recovery.getTransferredBy());
        response.setFromWardId(recovery.getFromWardId());
        response.setFromBedId(recovery.getFromBedId());
        response.setToWardId(recovery.getToWardId());
        response.setToBedId(recovery.getToBedId());
        return response;
    }


    private IpTransferRequest createAndAcceptTransfer(BedTransferRequest transfer) {
        requireSuccess(ipdPatientService.saveBedTransferRequest(transfer));
        IpTransferRequest saved = transferRepository.findByInpatient_InpatientIdAndTransferStatusIgnoreCase(
                transfer.getInpatientId(), AppConstants.IPD_BED_TRANSFER_REQUEST)
                .orElseThrow(() -> new SDDException(HttpStatus.CONFLICT.value(), "Transfer request was not created"));
        requireSuccess(ipdPatientService.wardPendingToTransferRequestStatusCompleteAndReject(
                transfer.getInpatientId(), AppConstants.IPD_BED_TRANSFER_STATUS_COMPLETE));
        return saved;
    }

    private Inpatient getInpatientForTransfer(OtBooking booking) {
        Inpatient inpatient = booking.getOtBookingRequest() == null
                ? null : booking.getOtBookingRequest().getAdmissionId();
        if (inpatient == null) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "OT booking has no inpatient admission");
        }
        inpatient = inpatientRepository.findLockedByInpatientId(inpatient.getInpatientId())
                .orElseThrow(() -> new SDDException(HttpStatus.NOT_FOUND.value(), "Inpatient not found"));
        if (inpatient.getBed() == null || inpatient.getAdmittingWardId() == null || inpatient.getPatient() == null) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "Inpatient has no current ward, bed or patient");
        }
        if (transferRepository.findByInpatient_InpatientIdAndTransferStatusIgnoreCase(
                inpatient.getInpatientId(), AppConstants.IPD_BED_TRANSFER_REQUEST).isPresent()) {
            throw new SDDException(HttpStatus.CONFLICT.value(), "Inpatient already has a pending transfer request");
        }
        return inpatient;
    }

    private BedTransferRequest buildTransferRequest(Inpatient inpatient, MasBed bed, User doctor) {
        BedTransferRequest transfer = new BedTransferRequest();
        transfer.setInpatientId(inpatient.getInpatientId());
        transfer.setPatientId(inpatient.getPatient().getId());
        transfer.setFromWard(inpatient.getAdmittingWardId().getWardId());
        transfer.setFromBed(inpatient.getBed().getBedId());
        transfer.setToWard(recoveryWardId);
        transfer.setToBed(bed.getBedId());
        transfer.setDoctorId(doctor.getUserId());
        transfer.setTransferReasonId(transferReasonId);
        return transfer;
    }

    private void validateDestination(MasBed bed) {
        MasRoom room = bed.getRoomId();
        if (room == null || !recoveryRoomId.equals(room.getRoomId())
                || room.getMasWard() == null || !recoveryWardId.equals(room.getMasWard().getWardId())) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "Selected bed does not belong to the configured recovery ward and room");
        }
        if (!AppConstants.STATUS_Y.equalsIgnoreCase(bed.getStatus()) || !AppConstants.STATUS_Y.equalsIgnoreCase(room.getStatus())
                || bed.getBedStatusId() == null
                || !availableBedStatusId.equals(bed.getBedStatusId().getBedStatusId())) {
            throw new SDDException(HttpStatus.CONFLICT.value(), "Selected recovery bed is not available");
        }
    }

    private void requireSuccess(ApiResponse<?> response) {
        // Existing IPD APIs return failures; throwing here rolls back the entire transfer.
        if (response == null || !Integer.valueOf(HttpStatus.OK.value()).equals(response.getStatus())) {
            throw new SDDException(HttpStatus.CONFLICT.value(), response == null ? "Bed transfer failed" : response.getMessage());
        }
    }
}
