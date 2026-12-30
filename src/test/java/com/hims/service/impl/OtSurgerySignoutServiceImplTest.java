package com.hims.service.impl;

import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.mapper.OtChecklistMapper;
import com.hims.request.OtSurgerySignoutRequest;
import com.hims.service.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OtSurgerySignoutServiceImplTest {
    @Mock OtSurgeryExecutionRepository executionRepository;
    @Mock OtChecklistRepository checklistRepository;
    @Mock OtChecklistItemRepository itemRepository;
    @Mock OtChecklistSubmissionService checklistService;
    @Spy OtChecklistMapper checklistMapper = new OtChecklistMapper();
    @Mock OtSignoutBillingService billingService;
    @Mock UserContextService userContextService;
    @InjectMocks OtSurgerySignoutServiceImpl service;

    private OtSurgeryExecution prepare(String code) {
        OtBooking booking = new OtBooking();
        booking.setOtBookingId(15L);
        OtSurgeryExecution execution = new OtSurgeryExecution();
        execution.setOtBooking(booking);
        execution.setStatus("N");
        execution.setExecutionStatus("COMPLETE");
        when(executionRepository.findForSurgeryDetailUpdate(15L)).thenReturn(Optional.of(execution));
        when(userContextService.getCurrentUserFullNameFromToken()).thenReturn("Test User");
        OtChecklist header = OtChecklist.builder().otChecklistId(2L).otBooking(booking)
                .checklistStage("POST_OP").checklistStatus("S".equals(code) ? "COMPLETED" : "DRAFT").build();
        when(checklistRepository.findByOtBooking_OtBookingIdAndChecklistStage(15L, "POST_OP"))
                .thenReturn(Optional.of(header));
        when(itemRepository.findByOtChecklist_OtChecklistIdOrderByOtChecklistItemId(2L)).thenReturn(List.of());
        return execution;
    }

    private OtSurgerySignoutRequest request(String code) {
        var request = new OtSurgerySignoutRequest();
        request.setOtBookingId(15L);
        request.setChecklistStatus(code);
        request.setSignoutRemarks("Sign-out notes");
        request.setItems(List.of());
        return request;
    }

    @Test void draftSetsDraftStatusWithoutFinalizing() {
        var execution = prepare("D");
        var response = service.save(request("D")).getResponse();
        assertEquals("Sign-out notes", execution.getSignoutRemarks());
        verifyNoInteractions(billingService);
        assertNull(execution.getFinalizedDatetime());
        assertNull(execution.getFinalizedBy());
        assertNull(execution.getSignoutVerifiedBy());
        assertNull(execution.getSignoutVerifiedDatetime());
        assertEquals("D", response.getChecklistStatus());
        assertEquals("Y", execution.getStatus());
        assertEquals("Y", response.getStatus());
        assertEquals("COMPLETE", execution.getExecutionStatus());
        verify(checklistService).submitSignout(argThat(r -> "D".equals(r.getChecklistStatus())
                && "POST_OP".equals(r.getChecklistStage())));
    }

    @Test void submitSetsTokenActorAndSameTimestampForBothAuditFields() {
        var execution = prepare("S");
        var response = service.save(request("S")).getResponse();
        assertEquals("Test User", execution.getSignoutVerifiedBy());
        verify(billingService).addCharges(execution.getOtBooking(), "Test User", null);
        assertEquals("Test User", execution.getFinalizedBy());
        assertNotNull(execution.getFinalizedDatetime());
        assertEquals(execution.getFinalizedDatetime(), execution.getSignoutVerifiedDatetime());
        assertEquals("S", response.getChecklistStatus());
        assertEquals("Y", execution.getStatus());
        assertEquals("Y", response.getStatus());
        assertEquals("COMPLETE", execution.getExecutionStatus());
        verify(checklistService).submitSignout(argThat(r -> "Y".equals(r.getChecklistStatus())));
    }

    @Test void finalizedSurgeryRejectsEdits() {
        var execution = new OtSurgeryExecution();
        execution.setFinalizedDatetime(LocalDateTime.now());
        when(executionRepository.findForSurgeryDetailUpdate(15L)).thenReturn(Optional.of(execution));
        var exception = assertThrows(ResponseStatusException.class, () -> service.save(request("D")));
        assertEquals(409, exception.getStatusCode().value());
        verifyNoInteractions(checklistService);
        verify(executionRepository, never()).save(any());
    }

    @Test void submittedStatusRejectsDraftEvenWithoutFinalizedTimestamp() {
        OtSurgeryExecution execution = new OtSurgeryExecution();
        execution.setStatus("S");
        when(executionRepository.findForSurgeryDetailUpdate(15L)).thenReturn(Optional.of(execution));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.save(request("D")));

        assertEquals(409, exception.getStatusCode().value());
        assertEquals("S", execution.getStatus());
        verifyNoInteractions(checklistService, billingService);
        verify(executionRepository, never()).save(any());
    }

    @Test void missingExecutionReturnsNotFound() {
        when(executionRepository.findByOtBooking_OtBookingId(15L)).thenReturn(Optional.empty());
        var exception = assertThrows(ResponseStatusException.class, () -> service.getByBookingId(15L));
        assertEquals(404, exception.getStatusCode().value());
    }
}
