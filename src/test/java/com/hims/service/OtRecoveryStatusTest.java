package com.hims.service;

import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.exception.SDDException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OtRecoveryStatusTest {
    @Mock OtBookingRepository bookings;
    @Mock MasOtBookingStatusRepository masters;
    @Mock OtBookingStatusLogRepository logs;
    @InjectMocks OtBookingStatusService service;

    @BeforeEach void configure() {
        ReflectionTestUtils.setField(service, "completedCode", "COMPLETED");
        ReflectionTestUtils.setField(service, "underRecoveryCode", "UNDER_RECOVERY");
        ReflectionTestUtils.setField(service, "readyForTransferCode", "READY_FOR_TRANSFER");
        ReflectionTestUtils.setField(service, "patientTransferredCode", "PATIENT_TRANSFERRED");
    }

    private MasOtBookingStatus status(long id, String code) {
        return MasOtBookingStatus.builder().bookingStatusId(id).statusCode(code).status("Y").build();
    }

    @ParameterizedTest
    @CsvSource({"COMPLETED,UNDER_RECOVERY", "COMPLETED,READY_FOR_TRANSFER", "UNDER_RECOVERY,READY_FOR_TRANSFER"})
    void assessmentsCreateOneTransitionAndAudit(String current, String target) {
        MasOtBookingStatus from = status(1L, current);
        MasOtBookingStatus to = status(2L, target);
        OtBooking booking = OtBooking.builder().bookingStatus(from).build();
        when(masters.findByStatusCodeIgnoreCase(target)).thenReturn(Optional.of(to));
        assertSame(to, service.validateRecoveryAssessment(booking, " " + target.toLowerCase() + " "));
        service.changeStatus(booking, to, "Clinician", null);
        assertSame(to, booking.getBookingStatus());
        verify(logs).save(org.mockito.ArgumentMatchers.argThat(log -> log.getFromStatus() == from
                && log.getToStatus() == to && "Clinician".equals(log.getChangedBy())));
    }

    @Test void underRecoveryEditDoesNotCreateAnotherLog() {
        MasOtBookingStatus current = status(1L, "UNDER_RECOVERY");
        OtBooking booking = OtBooking.builder().bookingStatus(current).build();
        when(masters.findByStatusCodeIgnoreCase("UNDER_RECOVERY")).thenReturn(Optional.of(current));
        service.changeStatus(booking, service.validateRecoveryAssessment(booking, "UNDER_RECOVERY"), "Clinician", null);
        verifyNoInteractions(bookings, logs);
    }

    @ParameterizedTest
    @CsvSource({"IN_PROGRESS,UNDER_RECOVERY", "COMPLETED,R", "COMPLETED,U", "COMPLETED,P",
            "READY_FOR_TRANSFER,UNDER_RECOVERY", "READY_FOR_TRANSFER,READY_FOR_TRANSFER",
            "PATIENT_TRANSFERRED,UNDER_RECOVERY"})
    void invalidOrFinalizedAssessmentIsRejected(String current, String target) {
        OtBooking booking = OtBooking.builder().bookingStatus(status(1L, current)).build();
        assertThrows(SDDException.class, () -> service.validateRecoveryAssessment(booking, target));
        verifyNoInteractions(bookings, masters, logs);
    }

    @Test void transferRequiresReadinessAndBecomesTerminal() {
        OtBooking booking = OtBooking.builder().bookingStatus(status(1L, "READY_FOR_TRANSFER")).build();
        MasOtBookingStatus transferred = status(2L, "PATIENT_TRANSFERRED");
        when(masters.findByStatusCodeIgnoreCase("PATIENT_TRANSFERRED")).thenReturn(Optional.of(transferred));
        service.changeStatus(booking, service.validatePatientTransfer(booking), "Nurse", null);
        assertEquals(409, assertThrows(SDDException.class,
                () -> service.validatePatientTransfer(booking)).getStatus());
        assertThrows(SDDException.class,
                () -> service.changeStatus(booking, status(3L, "COMPLETED"), "Nurse", null));
        verify(logs, times(1)).save(org.mockito.ArgumentMatchers.any());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"COMPLETED", "UNDER_RECOVERY"})
    void transferCannotSkipReadiness(String current) {
        OtBooking booking = OtBooking.builder().bookingStatus(status(1L, current)).build();
        assertThrows(SDDException.class, () -> service.validatePatientTransfer(booking));
        verifyNoInteractions(bookings, masters, logs);
    }
}
