package com.hims.service;

import com.hims.entity.MasOtBookingStatus;
import com.hims.entity.OtBooking;
import com.hims.entity.OtBookingStatusLog;
import com.hims.entity.repository.MasOtBookingStatusRepository;
import com.hims.entity.repository.OtBookingRepository;
import com.hims.entity.repository.OtBookingStatusLogRepository;
import com.hims.exception.SDDException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Locale;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OtBookingStatusService {
    private final OtBookingRepository bookingRepository;
    private final MasOtBookingStatusRepository statusRepository;
    private final OtBookingStatusLogRepository logRepository;

    @Value("${ot.booking.status-code.received-in-ot}")
    private String receivedInOtCode;
    @Value("${ot.booking.status-code.in-progress}")
    private String inProgressCode;
    @Value("${ot.booking.status-code.completed}")
    private String completedCode;
    @Value("${ot.booking.status-code.under-recovery}")
    private String underRecoveryCode;
    @Value("${ot.booking.status-code.ready-for-transfer}")
    private String readyForTransferCode;
    @Value("${ot.booking.status-code.patient-transferred}")
    private String patientTransferredCode;

    public OtBooking lockBooking(Long bookingId) {
        return bookingRepository.findLockedByOtBookingId(bookingId)
                .orElseThrow(() -> new SDDException("otBookingId", 404, "OT booking not found"));
    }

    public MasOtBookingStatus findActiveStatus(String code) {
        return statusRepository.findByStatusCodeIgnoreCase(code)
                .filter(status -> "Y".equalsIgnoreCase(status.getStatus()))
                .orElseThrow(() -> new SDDException("status", 404,
                        "Active OT booking status not found: " + code));
    }

    /** The caller must hold the booking lock until its clinical transaction commits. */
    public void markInProgress(OtBooking booking, String actor) {
        if (hasStatus(booking, inProgressCode) || hasStatus(booking, completedCode)
                || hasStatus(booking, underRecoveryCode) || hasStatus(booking, readyForTransferCode)
                || hasStatus(booking, patientTransferredCode)) {
            return;
        }
        requireStatus(booking, receivedInOtCode, inProgressCode);
        changeStatus(booking, findActiveStatus(inProgressCode), actor, null);
    }

    public void markCompleted(OtBooking booking, String actor) {
        requireStatus(booking, inProgressCode, completedCode);
        changeStatus(booking, findActiveStatus(completedCode), actor, null);
    }

    public boolean changeStatus(OtBooking booking, MasOtBookingStatus toStatus, String actor, String remark) {
        MasOtBookingStatus fromStatus = booking.getBookingStatus();
        if (fromStatus != null && Objects.equals(fromStatus.getBookingStatusId(), toStatus.getBookingStatusId())) {
            return false;
        }
        validateRecoveryTransition(booking, toStatus.getStatusCode());
        LocalDateTime now = LocalDateTime.now();
        booking.setBookingStatus(toStatus);
        booking.setLastChgBy(actor);
        booking.setLastChgDate(now);
        bookingRepository.save(booking);
        logRepository.save(OtBookingStatusLog.builder()
                .otBooking(booking)
                .fromStatus(fromStatus)
                .toStatus(toStatus)
                .actionRemarks(remark == null || remark.isBlank()
                        ? "OT Status updated from " + (fromStatus == null ? "null" : fromStatus.getStatusCode())
                            + " to " + toStatus.getStatusCode()
                        : remark.trim())
                .changedBy(actor).changedDate(now).status("Y")
                .lastChgBy(actor).lastChgDate(now)
                .build());
        return true;
    }

    private boolean hasStatus(OtBooking booking, String code) {
        return booking.getBookingStatus() != null
                && code != null && code.equalsIgnoreCase(booking.getBookingStatus().getStatusCode());
    }

    public boolean isReadyForTransfer(MasOtBookingStatus status) {
        return status != null && readyForTransferCode.equalsIgnoreCase(status.getStatusCode());
    }

    public MasOtBookingStatus validateRecoveryAssessment(OtBooking booking, String requestedCode) {
        String code = normalizeCode(requestedCode);
        if (!code.equalsIgnoreCase(underRecoveryCode) && !code.equalsIgnoreCase(readyForTransferCode)) {
            throw new SDDException("statusCode", 400, "Recovery status must be UNDER_RECOVERY or READY_FOR_TRANSFER");
        }
        if (hasStatus(booking, readyForTransferCode) || hasStatus(booking, patientTransferredCode)) {
            throw new SDDException(409, "Recovery is ready for transfer or already transferred and cannot be updated");
        }
        validateRecoveryTransition(booking, code);
        return findActiveStatus(code);
    }

    public MasOtBookingStatus validatePatientTransfer(OtBooking booking) {
        if (hasStatus(booking, patientTransferredCode)) {
            throw new SDDException(409, "Recovery patient transfer has already been completed");
        }
        if (!hasStatus(booking, readyForTransferCode)) {
            throw new SDDException(409, "Recovery is not ready for transfer");
        }
        return findActiveStatus(patientTransferredCode);
    }

    private String normalizeCode(String code) {
        if (code == null || code.isBlank()) {
            throw new SDDException("statusCode", 400, "Status code is required");
        }
        return code.trim().toUpperCase(Locale.ROOT);
    }

    private void validateRecoveryTransition(OtBooking booking, String target) {
        boolean underRecovery = target.equalsIgnoreCase(underRecoveryCode);
        boolean ready = target.equalsIgnoreCase(readyForTransferCode);
        boolean transferred = target.equalsIgnoreCase(patientTransferredCode);
        if (((underRecovery || ready) && (hasStatus(booking, completedCode) || hasStatus(booking, underRecoveryCode)))
                || (transferred && hasStatus(booking, readyForTransferCode))) {
            return;
        }
        if (underRecovery || ready || transferred || hasStatus(booking, completedCode)
                || hasStatus(booking, underRecoveryCode) || hasStatus(booking, readyForTransferCode)
                || hasStatus(booking, patientTransferredCode)) {
            throw new SDDException("statusCode", 400, "Invalid OT booking status transition to " + target);
        }
    }

    private void requireStatus(OtBooking booking, String expectedCode, String targetCode) {
        if (!hasStatus(booking, expectedCode)) {
            String currentCode = booking.getBookingStatus() == null ? "null" : booking.getBookingStatus().getStatusCode();
            throw new SDDException("status", 400,
                    "Invalid OT booking status transition from " + currentCode + " to " + targetCode);
        }
    }
}
