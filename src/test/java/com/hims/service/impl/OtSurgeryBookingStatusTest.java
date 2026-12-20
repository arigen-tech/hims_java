package com.hims.service.impl;

import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.exception.SDDException;
import com.hims.mapper.OtSurgeryDetailMapper;
import com.hims.mapper.OtSurgeryDrugMapper;
import com.hims.request.*;
import com.hims.response.UserContext;
import com.hims.service.OtBookingStatusService;
import com.hims.service.UserContextService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.List;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OtSurgeryBookingStatusTest {
    @Mock OtBookingRepository bookingRepository;
    @Mock MasOtBookingStatusRepository statusRepository;
    @Mock OtBookingStatusLogRepository logRepository;
    @Mock OtSurgeryExecutionRepository executionRepository;
    @Mock OtSurgeryDetailRepository surgeryDetailRepository;
    @Mock OtSurgeryDetailMapper surgeryDetailMapper;
    @Mock OtSurgeryDrugMapper surgeryDrugMapper;
    @Mock OtBookingRequestDtRepository bookingRequestDtRepository;
    @Mock OtSurgeryAnaesthesiaRepository anaesthesiaRepository;
    @Mock OtSurgeryDrugRepository surgeryDrugRepository;
    @Mock OtSurgeryConsumableRepository surgeryConsumableRepository;
    @Mock MasStoreItemRepository storeItemRepository;
    @Mock StoreItemBatchStockRepository batchStockRepository;
    @Mock UserContextService userContextService;
    @InjectMocks OtSurgeryExecutionServiceImpl service;
    OtBookingStatusService statusService;
    OtBooking booking;

    @BeforeEach void setup() {
        statusService = new OtBookingStatusService(bookingRepository, statusRepository, logRepository);
        ReflectionTestUtils.setField(statusService, "receivedInOtCode", "RECEIVED_IN_OT");
        ReflectionTestUtils.setField(statusService, "inProgressCode", "IN_PROGRESS");
        ReflectionTestUtils.setField(statusService, "completedCode", "COMPLETED");
        ReflectionTestUtils.setField(service, "bookingStatusService", statusService);
        booking = OtBooking.builder().otBookingId(1L).bookingStatus(
                MasOtBookingStatus.builder().bookingStatusId(6L).statusCode("RECEIVED_IN_OT").build()).build();
        when(bookingRepository.findLockedByOtBookingId(1L)).thenReturn(Optional.of(booking));
        when(userContextService.getCurrentUserFullNameFromToken()).thenReturn("Surgeon");
    }

    private OtSurgeryDetailRequest detailRequest(String status) {
        OtSurgeryDetailRequest request = new OtSurgeryDetailRequest();
        request.setOtBookingId(1L);
        request.setStatus(status);
        when(executionRepository.findForSurgeryDetailUpdate(1L))
                .thenReturn(Optional.of(OtSurgeryExecution.builder().otBooking(booking).build()));
        return request;
    }

    @Test void directCompletionIsRejectedBeforeClinicalWrites() {
        OtSurgeryDetailRequest request = detailRequest("Y");
        assertEquals(400, assertThrows(SDDException.class, () -> service.saveSurgeryDetail(request)).getStatus());
        verify(surgeryDetailRepository, never()).saveAndFlush(any());
        verify(executionRepository, never()).save(any());
        verifyNoInteractions(statusRepository, logRepository, surgeryDetailMapper);
    }

    @Test void finalSubmissionCompletesInProgressBooking() {
        OtSurgeryDetailRequest request = detailRequest("Y");
        booking.getBookingStatus().setStatusCode("IN_PROGRESS");
        MasOtBookingStatus completed = MasOtBookingStatus.builder()
                .bookingStatusId(8L).statusCode("COMPLETED").status("Y").build();
        when(statusRepository.findByStatusCodeIgnoreCase("COMPLETED")).thenReturn(Optional.of(completed));
        when(surgeryDetailMapper.toEntity(request)).thenReturn(new OtSurgeryDetail());
        when(surgeryDetailRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        service.saveSurgeryDetail(request);
        assertSame(completed, booking.getBookingStatus());
        verify(logRepository).save(argThat(log -> log.getToStatus() == completed));
        verify(executionRepository).save(argThat(execution -> "COMPLETE".equals(execution.getExecutionStatus())));
        InOrder order = inOrder(bookingRepository, executionRepository);
        order.verify(bookingRepository).findLockedByOtBookingId(1L);
        order.verify(executionRepository).findForSurgeryDetailUpdate(1L);
    }

    @ParameterizedTest @ValueSource(strings = {"D", "N"})
    void draftsAndPendingDetailsDoNotChangeBooking(String state) {
        OtSurgeryDetailRequest request = detailRequest(state);
        when(surgeryDetailMapper.toEntity(request)).thenReturn(new OtSurgeryDetail());
        when(surgeryDetailRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        service.saveSurgeryDetail(request);
        assertEquals("RECEIVED_IN_OT", booking.getBookingStatus().getStatusCode());
        verifyNoInteractions(statusRepository, logRepository);
        verify(bookingRepository, never()).save(any());
    }

    @Test void duplicateFinalSubmissionPreservesConflictResponse() {
        OtSurgeryDetailRequest request = detailRequest("Y");
        booking.getBookingStatus().setStatusCode("COMPLETED");
        when(surgeryDetailRepository.findByOtSurgeryExecution_OtBooking_OtBookingId(1L))
                .thenReturn(Optional.of(OtSurgeryDetail.builder().status("Y").build()));
        assertEquals(409, assertThrows(SDDException.class, () -> service.saveSurgeryDetail(request)).getStatus());
        verifyNoInteractions(statusRepository, logRepository);
        verify(surgeryDetailRepository, never()).saveAndFlush(any());
    }

    @ParameterizedTest @ValueSource(strings = {"anaesthesia", "drug", "consumable"})
    void supportingApisRejectInvalidStatusBeforeExecutionOrStockWrites(String api) {
        booking.getBookingStatus().setStatusCode("SCHEDULED");
        assertEquals(400, assertThrows(SDDException.class, () -> {
            switch (api) {
                case "anaesthesia" -> {
                    OtSurgeryAnaesthesiaRequest request = new OtSurgeryAnaesthesiaRequest();
                    request.setOtBookingId(1L);
                    service.saveAnaesthesia(request);
                }
                case "drug" -> {
                    OtSurgeryDrugRequest request = new OtSurgeryDrugRequest();
                    request.setOtBookingId(1L);
                    service.saveDrug(request);
                }
                default -> {
                    OtSurgeryConsumableRequest request = new OtSurgeryConsumableRequest();
                    request.setOtBookingId(1L);
                    service.saveConsumables(request);
                }
            }
        }).getStatus());
        verifyNoInteractions(executionRepository, statusRepository, logRepository);
        verify(bookingRepository, never()).save(any());
    }

    @ParameterizedTest
    @CsvSource({"anaesthesia,RECEIVED_IN_OT", "anaesthesia,IN_PROGRESS", "anaesthesia,COMPLETED",
            "drug,RECEIVED_IN_OT", "drug,IN_PROGRESS", "drug,COMPLETED",
            "consumable,RECEIVED_IN_OT", "consumable,IN_PROGRESS", "consumable,COMPLETED"})
    void supportingSavesAllowRepeatEntriesWithoutDuplicateLogs(String api, String currentStatus) {
        booking.getBookingStatus().setStatusCode(currentStatus);
        OtBookingRequestHd header = new OtBookingRequestHd();
        header.setOtBookingRequestId(10L);
        booking.setOtBookingRequest(header);
        OtBookingRequestDt detail = new OtBookingRequestDt();
        detail.setOtBookingRequestDtId(11L);
        detail.setOtBookingRequest(header);
        OtSurgeryExecution execution = OtSurgeryExecution.builder().otBooking(booking)
                .otBookingRequestDt(detail).otSurgeryExecutionId(2L).build();
        when(executionRepository.findByOtBooking_OtBookingId(1L)).thenReturn(Optional.of(execution));
        if ("RECEIVED_IN_OT".equals(currentStatus)) {
            when(statusRepository.findByStatusCodeIgnoreCase("IN_PROGRESS"))
                    .thenReturn(Optional.of(MasOtBookingStatus.builder().bookingStatusId(7L)
                            .statusCode("IN_PROGRESS").status("Y").build()));
        }
        if ("anaesthesia".equals(api)) {
            when(bookingRepository.findById(1L)).thenReturn(Optional.of(booking));
            when(bookingRequestDtRepository.findById(11L)).thenReturn(Optional.of(detail));
            when(executionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
            when(anaesthesiaRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
            OtSurgeryAnaesthesiaRequest request = new OtSurgeryAnaesthesiaRequest();
            request.setOtBookingId(1L);
            request.setOtBookingRequestDtId(11L);
            service.saveAnaesthesia(request);
            service.saveAnaesthesia(request);
            verify(anaesthesiaRepository, times(2)).save(any());
        } else {
            UserContext context = new UserContext();
            context.setHospitalId(1L);
            context.setDepartmentId(1L);
            when(userContextService.getCurrentUserContext()).thenReturn(context);
            MasStoreItem item = new MasStoreItem();
            item.setItemId(3L);
            when(storeItemRepository.findById(3L)).thenReturn(Optional.of(item));
            StoreItemBatchStock stock = new StoreItemBatchStock();
            stock.setClosingStock(10L);
            when(batchStockRepository.findAvailableBatchesForUpdate(eq(3L), eq(1L), eq(1L), any()))
                    .thenReturn(List.of(stock));
            if ("drug".equals(api)) {
                when(surgeryDrugRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
                OtSurgeryDrugRequest request = new OtSurgeryDrugRequest();
                request.setOtBookingId(1L);
                OtSurgeryDrugRequest.DrugItem entry = new OtSurgeryDrugRequest.DrugItem();
                entry.setItemId(3L);
                entry.setQuantity(BigDecimal.ONE);
                request.setItems(List.of(entry, entry));
                service.saveDrug(request);
                service.saveDrug(request);
                verify(surgeryDrugRepository, times(4)).save(any());
            } else {
                when(surgeryConsumableRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
                OtSurgeryConsumableRequest request = new OtSurgeryConsumableRequest();
                request.setOtBookingId(1L);
                OtSurgeryConsumableRequest.ConsumableItem entry = new OtSurgeryConsumableRequest.ConsumableItem();
                entry.setItemId(3L);
                entry.setQuantity(BigDecimal.ONE);
                request.setItems(List.of(entry, entry));
                service.saveConsumables(request);
                service.saveConsumables(request);
                verify(surgeryConsumableRepository, times(4)).save(any());
            }
            assertEquals(6L, stock.getClosingStock());
        }
        int transitions = "RECEIVED_IN_OT".equals(currentStatus) ? 1 : 0;
        verify(logRepository, times(transitions)).save(any());
        assertEquals("COMPLETED".equals(currentStatus) ? "COMPLETED" : "IN_PROGRESS",
                booking.getBookingStatus().getStatusCode());
    }
}
