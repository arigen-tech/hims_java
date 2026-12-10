package com.hims.service;

import com.hims.dto.Hl7OrderRequest;
import com.hims.response.Hl7OrderResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class Dcm4cheeMwlCompletionServiceTest {
    private Dcm4cheeHl7Service hl7;
    private Dcm4cheeMwlCompletionService service;
    private MockRestServiceServer server;
    private Hl7OrderRequest request;

    @BeforeEach
    void setup() {
        hl7 = mock(Dcm4cheeHl7Service.class);
        service = new Dcm4cheeMwlCompletionService(hl7, new RestTemplateBuilder());
        ReflectionTestUtils.setField(service, "enabled", true);
        ReflectionTestUtils.setField(service, "rsUrl", "http://localhost/rs");
        server = MockRestServiceServer.bindTo((RestTemplate) ReflectionTestUtils.getField(service, "rest")).build();
        request = new Hl7OrderRequest();
        request.setPatientId("U1");
        request.setAccessionNumber("RAD/26-27/322");
        request.setStudyInstanceUid("2.25.123");
    }

    @Test
    void lookupFailureMustNotBeTreatedAsAbsentOrder() {
        server.expect(anything()).andRespond(withServerError());
        assertThrows(org.springframework.web.client.HttpServerErrorException.class, () -> service.findOrder(request));
        verifyNoInteractions(hl7);
        server.verify();
    }

    @Test
    void lookupRejectsDuplicateRemoteOrders() {
        server.expect(anything()).andRespond(withSuccess("[" + item("SCHEDULED") + "," + item("SCHEDULED") + "]", MediaType.APPLICATION_JSON));
        assertThrows(IllegalStateException.class, () -> service.findOrder(request));
        verifyNoInteractions(hl7);
    }

    @Test
    void lookupUsesRemoteMetadataForCompletedOrder() {
        String remote = item("COMPLETED").replace("\"00400009\"", "\"00080060\":{\"Value\":[\"CT\"]},\"00400002\":{\"Value\":[\"20261210\"]},\"00400003\":{\"Value\":[\"123000\"]},\"00400009\"");
        server.expect(anything()).andRespond(withSuccess("[" + remote + "]", MediaType.APPLICATION_JSON));
        var study = service.findOrder(request);
        assertEquals("2.25.123", study.getStudyInstanceUid());
        assertEquals("COMPLETED", study.getStudyStatus());
        assertEquals("CT", study.getModality());
        verifyNoInteractions(hl7);
    }

    private String item(String status) {
        return """
                {"00100020":{"Value":["U1"]},"00100021":{"Value":["ADT1"]},
                 "00080050":{"Value":["RAD/26-27/322"]},"0020000D":{"Value":["2.25.123"]},
                 "00201208":{"Value":[1]},"00400100":{"Value":[{
                   "00400009":{"Value":["RAD/26-27/322"]},"00400020":{"Value":["%s"]}}]}}
                """.formatted(status);
    }

    private void expect(String resource, String json) {
        String statusFilter = "mwlitems".equals(resource)
                ? "&ScheduledProcedureStepSequence.ScheduledProcedureStepStatus=*" : "";
        server.expect(requestTo("http://localhost/rs/" + resource + "?StudyInstanceUID=2.25.123&includefield=all&limit=2" + statusFilter))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    @Test
    void sendsOnlyForExistingUniqueStudyWithImagesAndVerifiesCompletion() throws Exception {
        expect("mwlitems", "[" + item("SCHEDULED") + "]");
        expect("studies", "[" + item("SCHEDULED") + "]");
        expect("mwlitems", "[" + item("COMPLETED") + "]");
        when(hl7.sendCompletion(request)).thenReturn(new Hl7OrderResponse("AA", "AA", "2.25.123", "", ""));
        service.complete(request);
        verify(hl7).sendCompletion(request);
        verify(hl7, never()).sendOrder(any());
        server.verify();
    }

    @Test
    void missingOrAmbiguousMwlNeverSendsHl7() {
        expect("mwlitems", "[]");
        assertThrows(IllegalStateException.class, () -> service.complete(request));
        verifyNoInteractions(hl7);
        server.verify();
    }

    @Test
    void multipleStepsNeverCompletesOtherRows() {
        expect("mwlitems", "[" + item("SCHEDULED") + "," + item("SCHEDULED") + "]");
        assertThrows(IllegalStateException.class, () -> service.complete(request));
        verifyNoInteractions(hl7);
    }

    @Test
    void patientMismatchNeverSendsHl7() {
        expect("mwlitems", "[" + item("SCHEDULED").replace("U1", "OTHER") + "]");
        assertThrows(IllegalStateException.class, () -> service.complete(request));
        verifyNoInteractions(hl7);
    }

    @Test
    void missingImagesNeverSendsHl7() {
        expect("mwlitems", "[" + item("SCHEDULED") + "]");
        expect("studies", "[]");
        assertThrows(IllegalStateException.class, () -> service.complete(request));
        verifyNoInteractions(hl7);
    }

    @Test
    void ackWithoutStatusChangeIsNotSuccess() throws Exception {
        expect("mwlitems", "[" + item("SCHEDULED") + "]");
        expect("studies", "[" + item("SCHEDULED") + "]");
        expect("mwlitems", "[" + item("SCHEDULED") + "]");
        when(hl7.sendCompletion(request)).thenReturn(new Hl7OrderResponse("AA", "AA", "2.25.123", "", ""));
        assertThrows(IllegalStateException.class, () -> service.complete(request));
    }

    @Test
    void retryAfterCompletionDoesNotResend() throws Exception {
        expect("mwlitems", "[" + item("COMPLETED") + "]");
        service.complete(request);
        verifyNoInteractions(hl7);
        server.verify();
    }

    @Test
    void completedSiblingIsIncludedInAmbiguityCheck() {
        expect("mwlitems", "[" + item("SCHEDULED") + "," + item("COMPLETED") + "]");
        assertThrows(IllegalStateException.class, () -> service.complete(request));
        verifyNoInteractions(hl7);
        server.verify();
    }

    @Test
    void missingMwlAfterAckIsStillNotAssumedCompleted() throws Exception {
        expect("mwlitems", "[" + item("SCHEDULED") + "]");
        expect("studies", "[" + item("SCHEDULED") + "]");
        expect("mwlitems", "[]");
        when(hl7.sendCompletion(request)).thenReturn(new Hl7OrderResponse("AA", "AA", "2.25.123", "", ""));
        assertThrows(IllegalStateException.class, () -> service.complete(request));
        server.verify();
    }

    @Test
    void negativeAckIsFailure() throws Exception {
        expect("mwlitems", "[" + item("SCHEDULED") + "]");
        expect("studies", "[" + item("SCHEDULED") + "]");
        when(hl7.sendCompletion(request)).thenReturn(new Hl7OrderResponse("AE", "AE", "2.25.123", "", ""));
        assertThrows(IllegalStateException.class, () -> service.complete(request));
        server.verify();
    }

    @Test
    void zeroInstancesDoesNotSendCompletion() {
        expect("mwlitems", "[" + item("SCHEDULED") + "]");
        expect("studies", "[" + item("SCHEDULED").replace("\"00201208\":{\"Value\":[1]}",
                "\"00201208\":{\"Value\":[0]}") + "]");
        assertThrows(IllegalStateException.class, () -> service.complete(request));
        verifyNoInteractions(hl7);
    }

    @Test
    void unconfiguredReceiverNeverSendsHl7() {
        ReflectionTestUtils.setField(service, "enabled", false);
        var failure = assertThrows(IllegalStateException.class, () -> service.complete(request));
        assertTrue(failure.getMessage().contains("completion-enabled=false"));
        verifyNoInteractions(hl7);
        server.verify();
    }

    @Test
    void missingUrlIsReportedSeparatelyFromDisabledCompletion() {
        ReflectionTestUtils.setField(service, "rsUrl", "");
        var failure = assertThrows(IllegalStateException.class, () -> service.complete(request));
        assertTrue(failure.getMessage().contains("DICOMweb URL is missing"));
        verifyNoInteractions(hl7);
        server.verify();
    }
}
