package com.hims.service.impl;

import com.hims.entity.repository.OtBookingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.repository.query.Param;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OtBookingHistoryFilterTest {
    @Mock OtBookingRepository repository;
    @InjectMocks OtServiceImpl service;

    private void preparePage() {
        when(repository.findBookingHistory(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Page.empty(PageRequest.of(0, 5)));
    }

    @ParameterizedTest
    @CsvSource(value = {"23,901", "null,901", "23,null", "null,null"}, nullValues = "null")
    void historyBindsDepartmentAndAdmissionToTheirOwnSqlParameters(Long departmentId, Long inPatientId) {
        preparePage();
        service.getOtBookingHistory(null, null, null, null, null, null, departmentId, inPatientId, 0, 5);
        Map<String, Object> bindings = sqlBindings();
        assertEquals(departmentId, bindings.get("departmentId"));
        assertEquals(inPatientId, bindings.get("inPatientId"));
    }

    @ParameterizedTest
    @CsvSource(value = {"false,23,null", "false,null,901", "false,23,901", "true,23,null"}, nullValues = "null")
    void receiptListsBindDepartmentAndOptionalInpatientFilters(boolean received, Long departmentId, Long inpatientId) {
        preparePage();
        ReflectionTestUtils.setField(service, "otBookingStatusSentToOt", "SENT_TO_OT");
        ReflectionTestUtils.setField(service, "otBookingStatusReceivedInOt", "RECEIVED_IN_OT");
        when(repository.findActiveBookingStatusId(received ? "RECEIVED_IN_OT" : "SENT_TO_OT"))
                .thenReturn(Optional.of(received ? 6L : 5L));
        if (received) {
            service.getPatientReceivedInOtList(null, departmentId, "Y", 0, 5);
        } else {
            service.getPatientReceiptList(null, departmentId, inpatientId, 0, 5);
        }
        Map<String, Object> bindings = sqlBindings();
        assertEquals(departmentId, bindings.get("departmentId"));
        assertEquals(inpatientId, bindings.get("inPatientId"));
        assertEquals(received ? 6L : 5L, bindings.get("statusId"));
    }

    @Test
    void surgeryWorklistIncludesReceivedInProgressAndCompletedBookings() {
        ReflectionTestUtils.setField(service, "otBookingStatusReceivedInOt", "RECEIVED_IN_OT");
        ReflectionTestUtils.setField(service, "otBookingStatusInProgress", "IN_PROGRESS");
        ReflectionTestUtils.setField(service, "otBookingStatusCompleted", "COMPLETED");
        var pageable = PageRequest.of(0, 5);
        var codes = List.of("RECEIVED_IN_OT", "IN_PROGRESS", "COMPLETED");
        when(repository.findBookingHistoryWithExecutionStatus("ABC", null, null, null, codes, "N", null, 23L, pageable))
                .thenReturn(Page.empty(pageable));

        service.getPatientReceivedInOtListWithExecutionStatus(" ABC ", 23L, "pending", 0, 5);

        verify(repository).findBookingHistoryWithExecutionStatus("ABC", null, null, null, codes, "N", null, 23L, pageable);
    }

    // Inspect actual @Param bindings: positional Mockito verification alone misses swapped Long parameters.
    private Map<String, Object> sqlBindings() {
        var calls = mockingDetails(repository).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("findBookingHistory")).toList();
        assertEquals(1, calls.size());
        var call = calls.get(0);
        var parameters = call.getMethod().getParameters();
        Map<String, Object> bindings = new HashMap<>();
        for (int index = 0; index < parameters.length; index++) {
            Param parameter = parameters[index].getAnnotation(Param.class);
            if (parameter != null) {
                bindings.put(parameter.value(), call.getArgument(index));
            }
        }
        return bindings;
    }
}
