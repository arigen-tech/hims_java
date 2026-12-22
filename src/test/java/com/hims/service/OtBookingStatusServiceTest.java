package com.hims.service;

import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.exception.SDDException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OtBookingStatusServiceTest {
    @Mock OtBookingRepository bookingRepository;
    @Mock MasOtBookingStatusRepository statusRepository;
    @Mock OtBookingStatusLogRepository logRepository;
    @InjectMocks OtBookingStatusService service;

    @BeforeEach void configure() {
        ReflectionTestUtils.setField(service, "receivedInOtCode", "RECEIVED_IN_OT");
        ReflectionTestUtils.setField(service, "inProgressCode", "IN_PROGRESS");
        ReflectionTestUtils.setField(service, "completedCode", "COMPLETED");
        ReflectionTestUtils.setField(service, "underRecoveryCode", "UNDER_RECOVERY");
        ReflectionTestUtils.setField(service, "readyForTransferCode", "READY_FOR_TRANSFER");
        ReflectionTestUtils.setField(service, "patientTransferredCode", "PATIENT_TRANSFERRED");
    }

    private MasOtBookingStatus status(long id, String code) {
        return MasOtBookingStatus.builder().bookingStatusId(id).statusCode(code).status("Y").build();
    }

    private OtBooking booking(String code) {
        return OtBooking.builder().otBookingId(1L).bookingStatus(status(10L, code)).build();
    }

    @Test void progressionCreatesExactlyTwoAuditedTransitions() {
        OtBooking booking = booking("received_in_ot");
        MasOtBookingStatus received = booking.getBookingStatus();
        MasOtBookingStatus progress = status(20L, "IN_PROGRESS");
        MasOtBookingStatus completed = status(30L, "COMPLETED");
        when(statusRepository.findByStatusCodeIgnoreCase("IN_PROGRESS")).thenReturn(Optional.of(progress));
        when(statusRepository.findByStatusCodeIgnoreCase("COMPLETED")).thenReturn(Optional.of(completed));

        service.markInProgress(booking, "Surgeon");
        service.markInProgress(booking, "Surgeon");
        service.markCompleted(booking, "Surgeon");
        service.markInProgress(booking, "Late entry");

        ArgumentCaptor<OtBookingStatusLog> logs = ArgumentCaptor.forClass(OtBookingStatusLog.class);
        verify(logRepository, times(2)).save(logs.capture());
        verify(bookingRepository, times(2)).save(booking);
        assertSame(received, logs.getAllValues().get(0).getFromStatus());
        assertSame(progress, logs.getAllValues().get(0).getToStatus());
        OtBookingStatusLog last = logs.getAllValues().get(1);
        assertSame(progress, last.getFromStatus());
        assertSame(completed, last.getToStatus());
        assertSame(completed, booking.getBookingStatus());
        assertSame(booking, last.getOtBooking());
        assertEquals("Surgeon", last.getChangedBy());
        assertEquals("Surgeon", last.getLastChgBy());
        assertEquals("Y", last.getStatus());
        assertNotNull(last.getChangedDate());
        assertEquals(booking.getLastChgDate(), last.getChangedDate());
        assertEquals(last.getChangedDate(), last.getLastChgDate());
        assertEquals("OT Status updated from IN_PROGRESS to COMPLETED", last.getActionRemarks());
    }

    @ParameterizedTest
    @ValueSource(strings = {"IN_PROGRESS", "COMPLETED", "UNDER_RECOVERY", "READY_FOR_TRANSFER", "PATIENT_TRANSFERRED"})
    void supportingEntriesDoNotTouchExistingProgressOrCompletion(String code) {
        OtBooking booking = booking(code);
        service.markInProgress(booking, "Surgeon");
        assertNull(booking.getLastChgDate());
        verifyNoInteractions(bookingRepository, statusRepository, logRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"REQUESTED", "SCHEDULED", "SENT_TO_OT", "CANCELLED", "REJECTED"})
    void invalidStartIsRejected(String code) {
        assertEquals(400, assertThrows(SDDException.class,
                () -> service.markInProgress(booking(code), "Surgeon")).getStatus());
        verifyNoInteractions(bookingRepository, statusRepository, logRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RECEIVED_IN_OT", "COMPLETED", "SCHEDULED", "CANCELLED", "REJECTED"})
    void completionRequiresInProgress(String code) {
        assertEquals(400, assertThrows(SDDException.class,
                () -> service.markCompleted(booking(code), "Surgeon")).getStatus());
        verifyNoInteractions(bookingRepository, statusRepository, logRepository);
    }

    @Test void missingOrInactiveMasterPreventsTransition() {
        OtBooking booking = booking("IN_PROGRESS");
        when(statusRepository.findByStatusCodeIgnoreCase("COMPLETED")).thenReturn(Optional.empty());
        assertEquals(404, assertThrows(SDDException.class,
                () -> service.markCompleted(booking, "Surgeon")).getStatus());
        MasOtBookingStatus inactive = status(30L, "COMPLETED");
        inactive.setStatus("N");
        when(statusRepository.findByStatusCodeIgnoreCase("COMPLETED")).thenReturn(Optional.of(inactive));
        assertEquals(404, assertThrows(SDDException.class,
                () -> service.markCompleted(booking, "Surgeon")).getStatus());
        assertEquals("IN_PROGRESS", booking.getBookingStatus().getStatusCode());
        verifyNoInteractions(bookingRepository, logRepository);
    }

    @Test void sameStatusIsNoOpAndCompletionCannotRegress() {
        OtBooking booking = booking("COMPLETED");
        assertFalse(service.changeStatus(booking, booking.getBookingStatus(), "Surgeon", null));
        assertEquals(400, assertThrows(SDDException.class,
                () -> service.changeStatus(booking, status(20L, "IN_PROGRESS"), "Surgeon", null)).getStatus());
        verifyNoInteractions(bookingRepository, logRepository);
    }

    @Test void customRemarkIsTrimmed() {
        service.changeStatus(booking("SENT_TO_OT"), status(20L, "RECEIVED_IN_OT"), "Nurse", "  received  ");
        verify(logRepository).save(argThat(log -> "received".equals(log.getActionRemarks())));
    }

    @Test void lockUsesExistingRepositoryLockAndReportsMissingBooking() {
        OtBooking booking = booking("RECEIVED_IN_OT");
        when(bookingRepository.findLockedByOtBookingId(1L)).thenReturn(Optional.of(booking));
        assertSame(booking, service.lockBooking(1L));
        assertEquals(404, assertThrows(SDDException.class, () -> service.lockBooking(2L)).getStatus());
    }
}
