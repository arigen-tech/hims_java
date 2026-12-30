package com.hims.service.impl;

import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.mapper.OtChecklistMapper;
import com.hims.request.OtChecklistSubmitRequest;
import com.hims.service.UserContextService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OtChecklistSubmissionServiceImplTest {
    @Mock OtBookingRepository bookings;
    @Mock OtChecklistRepository headers;
    @Mock OtChecklistItemRepository items;
    @Mock MasOtChecklistRepository masters;
    @Mock UserContextService users;
    @Mock OtChecklistMapper mapper;
    @InjectMocks OtChecklistSubmissionServiceImpl service;

    final MasOtChecklist master = MasOtChecklist.builder().checklistId(2L).checklistCode("CHECK")
            .allowNa("N").isMandatory("Y").build();
    final OtChecklistSubmitRequest request = new OtChecklistSubmitRequest();
    final OtChecklistSubmitRequest.OtChecklistItemSubmitRequest item =
            new OtChecklistSubmitRequest.OtChecklistItemSubmitRequest();

    @BeforeEach void setup() {
        when(bookings.findById(1L)).thenReturn(Optional.of(new OtBooking()));
        when(masters.findActiveByStageOrderByDisplayOrder("PRE_OP", "Y")).thenReturn(List.of(master));
        request.setOtBookingId(1L);
        request.setChecklistStage("PRE_OP");
        request.setRemarks("Header remarks");
        item.setChecklistId(2L);
        request.setItems(List.of(item));
    }

    @ParameterizedTest
    @CsvSource({"D,No,reason", "D,NA,reason", "Y,NO,reason", "Y,na,reason", "Y,YES,", "D,YES,"})
    void savesValidAnswers(String status, String answer, String remarks) {
        request.setChecklistStatus(status);
        item.setVerificationStatus(answer);
        item.setRemarks(remarks);
        when(headers.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        service.submit(request);
        verify(items).saveAll(argThat(rows -> {
            OtChecklistItem saved = rows.iterator().next();
            return answer.equalsIgnoreCase(saved.getVerificationStatus())
                    && java.util.Objects.equals(remarks, saved.getRemarks());
        }));
    }

    @ParameterizedTest
    @CsvSource({"D,NO,", "D,NA,'  '", "Y,NO,'  '", "Y,NA,"})
    void rejectsMissingItemRemarks(String status, String answer, String remarks) {
        request.setChecklistStatus(status);
        item.setVerificationStatus(answer);
        item.setRemarks(remarks);
        assertMissingRemarks();
    }

    @ParameterizedTest @ValueSource(strings = {"NO", "NA"})
    void completionChecksPreviouslySavedAnswers(String answer) {
        request.setChecklistStatus("Y");
        request.setItems(List.of());
        when(headers.findByOtBooking_OtBookingIdAndChecklistStage(1L, "PRE_OP"))
                .thenReturn(Optional.of(OtChecklist.builder().otChecklistId(3L).build()));
        when(items.findByOtChecklist_OtChecklistIdOrderByOtChecklistItemId(3L))
                .thenReturn(List.of(OtChecklistItem.builder().checklist(master).verificationStatus(answer).build()));
        assertMissingRemarks();
    }

    private void assertMissingRemarks() {
        var error = assertThrows(ResponseStatusException.class, () -> service.submit(request));
        assertEquals(400, error.getStatusCode().value());
        assertTrue(error.getReason().contains("Remarks"));
        verify(headers, never()).saveAndFlush(any());
    }
}
