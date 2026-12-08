package com.hims.service;

import ca.uhn.hl7v2.DefaultHapiContext;
import ca.uhn.hl7v2.util.Terser;
import com.hims.dto.Hl7OrderRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class Dcm4cheeHl7CompletionTest {
    @Test
    void completionPreservesIdentityAndUsesOruInsteadOfAnUpsertOrder() throws Exception {
        Hl7OrderRequest request = new Hl7OrderRequest();
        request.setPatientId("UHID123");
        request.setAccessionNumber("RAD/26-27/322");
        request.setStudyInstanceUid("2.25.123456");
        request.setFirstName("Test|Name");
        request.setLastName("Patient");
        request.setProcedureCode("123");
        request.setProcedureName("Chest");
        String wire = new Dcm4cheeHl7Service().buildCompletionMessage(request, "completion123");
        try (var context = new DefaultHapiContext()) {
            context.getParserConfiguration().setValidating(false);
            Terser parsed = new Terser(context.getPipeParser().parse(wire));
            assertEquals("ORU", parsed.get("/MSH-9-1"));
            assertEquals("R01", parsed.get("/MSH-9-2"));
            assertEquals("UHID123", parsed.get("/.PID-3-1"));
            assertEquals("ADT1", parsed.get("/.PID-3-4"));
            assertEquals("Test|Name", parsed.get("/.PID-5-2"));
            assertEquals("RAD/26-27/322", parsed.get("/.OBR-18"));
            assertEquals("RAD/26-27/322", parsed.get("/.OBR-19"));
            assertEquals("CM", parsed.get("/.ORC-5"));
            assertEquals("F", parsed.get("/.OBR-25"));
            assertEquals("HD", parsed.get("/.OBX-2"));
            assertEquals("Study Instance UID", parsed.get("/.OBX-3-2"));
            assertEquals("2.25.123456", parsed.get("/.OBX-5-1"));
        }
    }

    @Test
    void completionNeverGeneratesAMissingStudyUid() {
        assertThrows(IllegalArgumentException.class,
                () -> new Dcm4cheeHl7Service().sendCompletion(new Hl7OrderRequest()));
    }
}
