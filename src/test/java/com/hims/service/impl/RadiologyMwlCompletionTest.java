package com.hims.service.impl;

import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.request.RadiologyReportRequest;
import com.hims.response.UserContext;
import com.hims.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import jakarta.validation.Validation;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@ExtendWith(MockitoExtension.class)
class RadiologyMwlCompletionTest {
    @Mock UserContextService userContextService;
    @Mock RadOrderDtRepository radOrderDtRepository;
    @Mock RadStudyReportRepository radStudyReportRepository;
    @Mock PacsHmisStudyRepository pacsHmisStudyRepository;
    @Mock Dcm4cheeMwlCompletionService dcm4cheeMwlCompletionService;
    @Mock Dcm4cheeHl7Service dcm4cheeHl7Service;
    @InjectMocks RadiologyServiceImpl service;
    RadOrderDt detail;
    RadiologyReportRequest request;

    @BeforeEach
    void setup() {
        when(userContextService.getCurrentUserContext()).thenReturn(mock(UserContext.class));
        detail = new RadOrderDt();
        detail.setId(1L);
        detail.setReportStatus("s");
        detail.setOrderAccessionNo("RAD/26-27/322");
        Patient patient = new Patient();
        patient.setUhidNo("U1");
        RadOrderHd header = new RadOrderHd();
        header.setPatient(patient);
        detail.setRadOrderhd(header);
        DgMasInvestigation investigation = new DgMasInvestigation();
        investigation.setInvestigationId(1L);
        detail.setInvestigation(investigation);
        request = new RadiologyReportRequest();
        request.setRadOrderDtId(1L);
        request.setReportDesc("Report");
        when(radOrderDtRepository.findById(1L)).thenReturn(Optional.of(detail));
    }

    private PacsHmisStudy existingStudy() {
        PacsHmisStudy study = new PacsHmisStudy();
        study.setId(5L);
        study.setStudyInstanceUid("2.25.123");
        study.setStudyStatus("Scheduled");
        when(pacsHmisStudyRepository.findAllByUhidAndOrderNo("U1", "RAD/26-27/322"))
                .thenReturn(List.of(study));
        return study;
    }

    @Test
    void draftNeverTouchesPacs() {
        assertEquals(200, service.saveDetailsReportForRadiology(request, "S").getStatus());
        verifyNoInteractions(pacsHmisStudyRepository, dcm4cheeMwlCompletionService, dcm4cheeHl7Service);
        verify(radStudyReportRepository).save(any());
    }

    @Test
    void finalUpdatesOnlyExistingStudyAndReusesStoredUid() throws Exception {
        PacsHmisStudy study = existingStudy();
        assertEquals(200, service.saveDetailsReportForRadiology(request, " Y ").getStatus());
        verify(dcm4cheeMwlCompletionService).complete(argThat(r -> "2.25.123".equals(r.getStudyInstanceUid())
                && "U1".equals(r.getPatientId()) && "RAD/26-27/322".equals(r.getAccessionNumber())));
        assertEquals("Completed", study.getStudyStatus());
        assertEquals("Y", detail.getPacsCompletionStatus());
        assertEquals("y", detail.getReportStatus());
        verify(pacsHmisStudyRepository, never()).save(any());
        verifyNoInteractions(dcm4cheeHl7Service);
    }

    @Test
    void missingStudyDoesNotCreateOrFinalizeAnything() {
        assertEquals(409, service.saveDetailsReportForRadiology(request, "Y").getStatus());
        verifyNoInteractions(radStudyReportRepository, dcm4cheeMwlCompletionService, dcm4cheeHl7Service);
        assertEquals("s", detail.getReportStatus());
        verify(pacsHmisStudyRepository, never()).save(any());
    }

    @Test
    void failedCompletionLeavesReportDraftAndCanBeRetried() throws Exception {
        PacsHmisStudy study = existingStudy();
        doThrow(new IllegalStateException("PACS rejected completion")).when(dcm4cheeMwlCompletionService).complete(any());
        assertEquals(502, service.saveDetailsReportForRadiology(request, "Y").getStatus());
        assertEquals("s", detail.getReportStatus());
        assertEquals("Scheduled", study.getStudyStatus());
        assertEquals("F", detail.getPacsCompletionStatus());
        assertEquals("PACS rejected completion", detail.getPacsFailureReason());
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertTrue(factory.getValidator().validateProperty(detail, "pacsCompletionStatus").isEmpty());
            detail.setPacsCompletionStatus("Failed");
            assertFalse(factory.getValidator().validateProperty(detail, "pacsCompletionStatus").isEmpty());
        }
        verifyNoInteractions(radStudyReportRepository);
    }

    @Test
    void retryFinalizesHimsWhenPacsCompletedButPreviousVerificationFailed() {
        PacsHmisStudy study = existingStudy();
        detail.setPacsCompletionStatus("F");
        detail.setPacsFailureReason("Previous MWL verification returned no record");
        var completion = new Dcm4cheeMwlCompletionService(dcm4cheeHl7Service, new RestTemplateBuilder());
        ReflectionTestUtils.setField(completion, "enabled", true);
        ReflectionTestUtils.setField(completion, "rsUrl", "http://localhost/rs");
        ReflectionTestUtils.setField(service, "dcm4cheeMwlCompletionService", completion);
        var server = MockRestServiceServer.bindTo(
                (RestTemplate) ReflectionTestUtils.getField(completion, "rest")).build();
        server.expect(requestTo("http://localhost/rs/mwlitems?StudyInstanceUID=2.25.123&includefield=all&limit=2"
                        + "&ScheduledProcedureStepSequence.ScheduledProcedureStepStatus=*"))
                .andRespond(withSuccess("""
                        [{"00100020":{"Value":["U1"]},"00100021":{"Value":["ADT1"]},
                          "00080050":{"Value":["RAD/26-27/322"]},"0020000D":{"Value":["2.25.123"]},
                          "00400100":{"Value":[{"00400009":{"Value":["RAD/26-27/322"]},
                                                  "00400020":{"Value":["COMPLETED"]}}]}}]
                        """, MediaType.APPLICATION_JSON));

        assertEquals(200, service.saveDetailsReportForRadiology(request, "y").getStatus());
        assertEquals("y", detail.getReportStatus());
        assertEquals("Y", detail.getPacsCompletionStatus());
        assertNull(detail.getPacsFailureReason());
        assertEquals("Completed", study.getStudyStatus());
        verify(radStudyReportRepository).save(argThat(report -> "Report".equals(report.getReportDesc())
                && "y".equals(report.getReportStatus())));
        verifyNoInteractions(dcm4cheeHl7Service);
        verify(pacsHmisStudyRepository, never()).save(any());
        server.verify();
    }

}
