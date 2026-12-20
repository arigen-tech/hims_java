package com.hims.service.impl;

import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.exception.SDDException;
import com.hims.response.UserContext;
import com.hims.service.OtBookingStatusService;
import com.hims.service.UserContextService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@ExtendWith(MockitoExtension.class)
class OtPatientTransactionStatusTest {
    @Mock OtBookingStatusService bookingStatusService;
    @Mock UserContextService userContextService;
    @Mock InpatientRepository inpatientRepository;
    @Mock MasIpdInternalStatusRepository masIpdInternalStatusRepository;
    @InjectMocks OtServiceImpl service;

    @BeforeEach void configure() {
        ReflectionTestUtils.setField(service, "userContextService", userContextService);
        ReflectionTestUtils.setField(service, "otBookingStatusScheduled", "SCHEDULED");
        ReflectionTestUtils.setField(service, "otBookingStatusSentToOt", "SENT_TO_OT");
        ReflectionTestUtils.setField(service, "otBookingStatusReceivedInOt", "RECEIVED_IN_OT");
        ReflectionTestUtils.setField(service, "otBookingStatusCancelled", "CANCELLED");
        ReflectionTestUtils.setField(service, "otBookingStatusRejected", "REJECTED");
    }

    private OtBooking prepare(String from, String to) {
        OtBooking booking = OtBooking.builder().bookingStatus(MasOtBookingStatus.builder()
                .bookingStatusId(1L).statusCode(from).build()).build();
        when(bookingStatusService.lockBooking(1L)).thenReturn(booking);
        when(bookingStatusService.findActiveStatus(to)).thenReturn(MasOtBookingStatus.builder()
                .bookingStatusId(from.equals(to) ? 1L : 2L).statusCode(to).build());
        return booking;
    }

    @ParameterizedTest
    @CsvSource({"SCHEDULED,SENT_TO_OT", "SCHEDULED,CANCELLED", "SCHEDULED,REJECTED", "SENT_TO_OT,RECEIVED_IN_OT"})
    void existingTransitionsUseSharedHelper(String from, String to) {
        OtBooking booking = prepare(from, to);
        UserContext context = new UserContext();
        context.setUserFullName("Nurse");
        when(userContextService.getCurrentUserContext()).thenReturn(context);
        if ("SENT_TO_OT".equals(to)) {
            Inpatient admission = new Inpatient();
            admission.setInpatientId(3L);
            OtBookingRequestHd header = new OtBookingRequestHd();
            header.setAdmissionId(admission);
            booking.setOtBookingRequest(header);
            when(inpatientRepository.getById(3L)).thenReturn(admission);
            service.updateOtPatientTransaction(1L, to, "Transfer");
            verify(masIpdInternalStatusRepository).findByStatusCode("IOT");
            verify(inpatientRepository).save(admission);
        } else {
            service.updateOtPatientTransaction(1L, to, "Transfer");
            verifyNoInteractions(inpatientRepository);
        }
        verify(bookingStatusService).changeStatus(eq(booking), any(), eq("Nurse"), eq("Transfer"));
    }

    @ParameterizedTest
    @CsvSource({"COMPLETED,IN_PROGRESS", "RECEIVED_IN_OT,COMPLETED", "RECEIVED_IN_OT,IN_PROGRESS"})
    void patientTransactionDoesNotGainSurgeryTransitions(String from, String to) {
        prepare(from, to);
        assertEquals(400, assertThrows(SDDException.class,
                () -> service.updateOtPatientTransaction(1L, to, null)).getStatus());
        verify(bookingStatusService, never()).changeStatus(any(), any(), any(), any());
    }

    @Test void repeatedStatusDoesNotWriteAgain() {
        prepare("SENT_TO_OT", "SENT_TO_OT");
        service.updateOtPatientTransaction(1L, "SENT_TO_OT", null);
        verify(bookingStatusService, never()).changeStatus(any(), any(), any(), any());
        verifyNoInteractions(userContextService, inpatientRepository);
    }
}
