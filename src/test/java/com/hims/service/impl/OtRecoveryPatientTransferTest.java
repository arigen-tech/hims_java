package com.hims.service.impl;

import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.exception.SDDException;
import com.hims.request.PostRecoveryPatientTransferRequest;
import com.hims.service.IPDPatientService;
import com.hims.service.OtBookingStatusService;
import com.hims.service.UserContextService;
import com.hims.response.ApiResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OtRecoveryPatientTransferTest {
    @Mock PostOperativeRecoveryRepository recoveryRepository;
    @Mock IPDPatientService ipdPatientService;
    @Mock OtBookingRepository bookings;
    @Mock MasOtBookingStatusRepository masters;
    @Mock OtBookingStatusLogRepository logs;
    @Mock InpatientRepository inpatients;
    @Mock MasBedRepository beds;
    @Mock IpTransferRequestRepository transfers;
    @Mock UserContextService users;
    @InjectMocks OtRecoveryTransferServiceImpl service;

    private final PostOperativeRecovery recovery = new PostOperativeRecovery();
    private final OtBooking booking = new OtBooking();
    private final PostRecoveryPatientTransferRequest request = new PostRecoveryPatientTransferRequest();

    @BeforeEach void setup() {
        var statuses = new OtBookingStatusService(bookings, masters, logs);
        ReflectionTestUtils.setField(statuses, "readyForTransferCode", "READY_FOR_TRANSFER");
        ReflectionTestUtils.setField(statuses, "patientTransferredCode", "PATIENT_TRANSFERRED");
        ReflectionTestUtils.setField(service, "bookingStatusService", statuses);
        ReflectionTestUtils.setField(service, "recoveryWardId", 10L);
        ReflectionTestUtils.setField(service, "availableBedStatusId", 1L);
        booking.setOtBookingId(1L);
        recovery.setOtBooking(booking);
        recovery.setOtSurgeryExecution(OtSurgeryExecution.builder().otSurgeryExecutionId(2L).build());
        request.setOtSurgeryExecutionId(2L);
        when(recoveryRepository.findBookingIdByExecutionId(2L)).thenReturn(Optional.of(1L));
        when(recoveryRepository.findFirstByOtSurgeryExecution_OtSurgeryExecutionIdOrderByPostOperativeRecoveryIdDesc(2L))
                .thenReturn(Optional.of(recovery));
        when(bookings.findLockedByOtBookingId(1L)).thenReturn(Optional.of(booking));
    }

    @ParameterizedTest @ValueSource(strings = {"PATIENT_TRANSFERRED", "UNDER_RECOVERY"})
    void duplicateOrUnclearedTransferCannotMoveBed(String current) {
        booking.setBookingStatus(MasOtBookingStatus.builder().statusCode(current).build());
        recovery.setBookingStatus(booking.getBookingStatus());
        assertEquals(409, assertThrows(SDDException.class, () -> service.transferFromRecovery(request)).getStatus());
        verifyNoInteractions(ipdPatientService, logs);
        verify(recoveryRepository, never()).save(any());
    }

    private void prepareTransfer() {
        booking.setBookingStatus(MasOtBookingStatus.builder().bookingStatusId(91L).statusCode("READY_FOR_TRANSFER").build());
        recovery.setBookingStatus(booking.getBookingStatus());
        recovery.setClearanceDatetime(LocalDateTime.now().minusMinutes(5));
        request.setTransferDatetime(LocalDateTime.now());
        request.setToWardId(20L);
        request.setToBedId(4L);
        when(masters.findByStatusCodeIgnoreCase("PATIENT_TRANSFERRED")).thenReturn(Optional.of(
                MasOtBookingStatus.builder().bookingStatusId(92L).status("Y").statusCode("PATIENT_TRANSFERRED")
                        .statusName("Patient transferred").build()));
        var admission = new Inpatient();
        admission.setInpatientId(5L);
        admission.setPatient(new Patient());
        var source = new MasBed();
        source.setBedId(3L);
        source.setRoomId(new MasRoom());
        admission.setBed(source);
        var ward = new MasWard();
        ward.setWardId(10L);
        admission.setAdmittingWardId(ward);
        var header = new OtBookingRequestHd();
        header.setAdmissionId(admission);
        header.setPrimarySurgeonId(new User());
        booking.setOtBookingRequest(header);
        recovery.setInpatient(admission);
        when(inpatients.findLockedByInpatientId(5L)).thenReturn(Optional.of(admission));
        var destination = new MasBed();
        destination.setBedId(4L);
        destination.setStatus("Y");
        var room = new MasRoom();
        room.setStatus("Y");
        var newWard = new MasWard();
        newWard.setStatus("Y");
        newWard.setWardId(20L);
        room.setMasWard(newWard);
        destination.setRoomId(room);
        var available = new MasBedStatus();
        available.setBedStatusId(1L);
        destination.setBedStatusId(available);
        when(beds.findLockedByBedId(4L)).thenReturn(Optional.of(destination));
        when(beds.findLockedByBedId(3L)).thenReturn(Optional.of(source));
        when(users.getCurrentUserFullNameFromToken()).thenReturn("Nurse");
        when(transfers.findByInpatient_InpatientIdAndTransferStatusIgnoreCase(eq(5L), anyString()))
                .thenReturn(Optional.empty()).thenReturn(Optional.of(new IpTransferRequest()));
        when(ipdPatientService.saveBedTransferRequest(any())).thenReturn(new ApiResponse<>(200, "ok"));
    }

    @Test void failedBedAcceptanceLeavesStatusAndLogUntouched() {
        prepareTransfer();
        when(ipdPatientService.wardPendingToTransferRequestStatusCompleteAndReject(5L, "C"))
                .thenReturn(new ApiResponse<>(409, "Bed unavailable"));
        assertEquals(409, assertThrows(SDDException.class, () -> service.transferFromRecovery(request)).getStatus());
        assertEquals("READY_FOR_TRANSFER", recovery.getBookingStatus().getStatusCode());
        verifyNoInteractions(logs);
        verify(recoveryRepository, never()).save(any());
    }

    @Test void successfulTransferReturnsMasterStatusAndLogsOnlyOnce() {
        prepareTransfer();
        when(ipdPatientService.wardPendingToTransferRequestStatusCompleteAndReject(5L, "C"))
                .thenReturn(new ApiResponse<>(200, "ok"));
        var result = service.transferFromRecovery(request).getResponse();
        assertEquals(92L, result.getStatusId());
        assertEquals("PATIENT_TRANSFERRED", result.getStatusCode());
        assertEquals("Patient transferred", result.getStatusName());
        assertEquals(result, service.getPatientTransfer(2L).getResponse());
        assertSame(booking.getBookingStatus(), recovery.getBookingStatus());
        assertEquals(409, assertThrows(SDDException.class, () -> service.transferFromRecovery(request)).getStatus());
        verify(ipdPatientService).saveBedTransferRequest(any());
        verify(logs).save(argThat(log -> log.getFromStatus().getBookingStatusId() == 91L
                && log.getToStatus().getBookingStatusId() == 92L && "Nurse".equals(log.getChangedBy())));
    }
}
