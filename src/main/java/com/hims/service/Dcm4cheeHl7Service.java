package com.hims.service;

import ca.uhn.hl7v2.DefaultHapiContext;
import ca.uhn.hl7v2.HapiContext;
import ca.uhn.hl7v2.model.v231.message.ORM_O01;
import ca.uhn.hl7v2.parser.Parser;
import ca.uhn.hl7v2.parser.PipeParser;
import ca.uhn.hl7v2.util.Terser;
import com.hims.dto.Hl7OrderRequest;
import com.hims.response.Hl7OrderResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

@Service
public class Dcm4cheeHl7Service {
    private static final Logger log = LoggerFactory.getLogger(Dcm4cheeHl7Service.class);
    private static final byte VT = 0x0b, FS = 0x1c, CR = 0x0d;
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    @Value("${dcm4chee.hl7.host}") private String host;
    @Value("${dcm4chee.hl7.port}") private int port;
    @Value("${dcm4chee.hl7.connect-timeout-ms:5000}") private int connectTimeout;
    @Value("${dcm4chee.hl7.read-timeout-ms:15000}") private int readTimeout;

    /** Requires a receiver configured with only the MWL_COMPLETED ORU action. */
    public Hl7OrderResponse sendCompletion(Hl7OrderRequest request) throws Exception {
        if (blank(request.getPatientId()).isEmpty() || blank(request.getAccessionNumber()).isEmpty()
                || blank(request.getStudyInstanceUid()).isEmpty()) {
            throw new IllegalArgumentException("Existing patient, accession and Study Instance UID are required");
        }
        String controlId = UUID.randomUUID().toString().replace("-", "");
        try (HapiContext context = new DefaultHapiContext()) {
            context.getParserConfiguration().setValidating(false);
            Parser parser = context.getPipeParser();
            String outgoing = buildCompletionMessage(request, controlId);
            String ack = exchange(outgoing);
            Terser response = new Terser(parser.parse(ack));
            if (!controlId.equals(response.get("/MSA-2"))) {
                throw new java.io.IOException("HL7 ACK message control ID does not match completion request");
            }
            String code = response.get("/MSA-1");
            return new Hl7OrderResponse(code, code, request.getStudyInstanceUid(), outgoing, ack);
        }
    }

    String buildCompletionMessage(Hl7OrderRequest request, String controlId) throws Exception {
        try (HapiContext context = new DefaultHapiContext()) {
            context.getParserConfiguration().setValidating(false);
            Parser parser = context.getPipeParser();
            String accession = escape(request.getAccessionNumber());
            // HD Study Instance UID is consumed by the standard hl7-oru2dsr.xsl RAD-28 mapping.
            String message = "MSH|^~\\&|MESA_OF|XYZ_RADIOLOGY|MESA_IM|XYZ_IMAGE_MANAGER|"
                    + LocalDateTime.now().format(TS) + "||ORU^R01|" + controlId + "|P|2.3.1\r"
                    + "PID|||" + escape(request.getPatientId()) + "^^^ADT1||"
                    + escape(request.getLastName()) + "^" + escape(request.getFirstName()) + "||"
                    + escape(request.getDob()) + "|" + escape(request.getGender()) + "\r"
                    + "PV1||E\r"
                    + "ORC|SC|" + accession + "^MESA_ORDPLC|" + accession + "^MESA_ORDFIL||CM\r"
                    + "OBR|1|" + accession + "^MESA_ORDPLC|" + accession + "^MESA_ORDFIL|"
                    + escape(request.getProcedureCode()) + "^" + escape(request.getProcedureName()) + "\r"
                    + "OBX|1|HD|StudyUID^Study Instance UID^L||" + escape(request.getStudyInstanceUid()) + "||||||F\r";
            var parsed = parser.parse(message);
            Terser terser = new Terser(parsed);
            terser.set("/.PV1-19-1", blank(request.getVisitId()).isEmpty()
                    ? request.getAccessionNumber() : request.getVisitId());
            terser.set("/.OBR-18", request.getAccessionNumber());
            terser.set("/.OBR-19", request.getAccessionNumber());
            terser.set("/.OBR-25", "F");
            return parser.encode(parsed);
        }
    }

    private String exchange(String outgoing) throws Exception {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), connectTimeout);
            socket.setSoTimeout(readTimeout);
            OutputStream out = socket.getOutputStream();
            out.write(VT);
            out.write(outgoing.getBytes(StandardCharsets.UTF_8));
            out.write(FS);
            out.write(CR);
            out.flush();
            return readMllpFrame(socket.getInputStream());
        }
    }

    public Hl7OrderResponse sendOrder(Hl7OrderRequest request) throws Exception {
        String uid = blank(request.getStudyInstanceUid()).isEmpty()
                ? generateUid(request.getPatientId(), request.getAccessionNumber())
                : request.getStudyInstanceUid();
        String timestamp = LocalDateTime.now().format(TS);
        String accession = request.getAccessionNumber();
        String doctor = component(request.getDoctorId()) + "^" + component(request.getDoctorName()) + "^^^^DR";

        // Build the v2.3.1 ER7 skeleton, then let HAPI parse/serialize it so ZDS can be added with Terser.
        String er7 = "MSH|^~\\&|MESA_OF|XYZ_RADIOLOGY|MESA_IM|XYZ_IMAGE_MANAGER|" + timestamp + "||ORM^O01|" +
                UUID.randomUUID().toString().replace("-", "").substring(0, 12) + "|P|2.3.1\r" +
                "PID|||" + escape(request.getPatientId()) + "^^^ADT1||" + escape(request.getLastName()) + "^" + escape(request.getFirstName()) +
                "||" + escape(request.getDob()) + "|" + escape(request.getGender()) + "||||||||||||||||||||||" + escape(request.getPhone()) + "\r" +
                // Keep the patient identifier stable in PID-3; put each visit/admission identifier in PV1-19.
                "PV1||E|ED||||" + doctor + "|||" + escape(request.getDepartment()) + "|||||AS||" + doctor + "||" +
                escape(request.getVisitId()) + "^^^ADT1\r" +
                // XO makes a retry for the same placer/filler order an update rather than a second MWL item.
                "ORC|XO|" + escape(accession) + "^MESA_ORDPLC|" + escape(accession) + "^MESA_ORDFIL||SC||1^once^^^^S||" + timestamp +
                "|^ROSEWOOD^RANDOLPH||" + doctor + "|Enterer^^Location^EL^00000|" + escape(request.getPhone()) + "|" + timestamp +
                "||922229-10^IHE-RAD^IHE-CODE-231\r" +
                "OBR|1|" + escape(accession) + "^MESA_ORDPLC|" + escape(accession) + "^MESA_ORDFIL|" + escape(request.getProcedureCode()) + "^" +
                escape(request.getProcedureName()) + "^ERL_MESA^" + escape(request.getProcedureCode()) + "^" + escape(request.getProcedureName()) +
                "^DSS_MESA|||||||||xxx||Radiology^^^^R|" + doctor + "||" + escape(accession) + "|" + escape(accession) + "|" + escape(accession) +
                "||||" + escape(request.getModality()) + "|||1^once^^^^S|||WALK|||||||||||A|||PROC001\r";

        HapiContext context = new DefaultHapiContext();
        context.getParserConfiguration().setValidating(false);
        Parser parser = context.getPipeParser();
        ORM_O01 message = (ORM_O01) parser.parse(er7);
        message.addNonstandardSegment("ZDS");
        Terser terser = new Terser(message);
        terser.set("/.ZDS-1-1", uid);
        terser.set("/.ZDS-2", "100");
        terser.set("/.ZDS-3", "Application");
        terser.set("/.ZDS-4", "DICOM");
        String outgoing = parser.encode(message);
        log.info("Outgoing dcm4chee ORM^O01 HL7: {}", outgoing.replace('\r', '\n'));

        Socket socket = null;
        String ackText;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), connectTimeout);
            socket.setSoTimeout(readTimeout);
            OutputStream out = socket.getOutputStream();
            out.write(VT);
            out.write(outgoing.getBytes(StandardCharsets.UTF_8));
            out.write(FS);
            out.write(CR);
            out.flush();
            ackText = readMllpFrame(socket.getInputStream());
        } finally {
            if (socket != null) try { socket.close(); } catch (Exception e) { log.warn("Error closing HL7 socket", e); }
            context.close();
        }
        log.info("Incoming dcm4chee HL7 ACK: {}", ackText.replace('\r', '\n'));
        String code = "UNKNOWN";
        try { code = new Terser(parser.parse(ackText)).get("MSA-1"); } catch (Exception e) { log.warn("Could not parse HL7 ACK", e); }
        String requestControlId = new Terser(parser.parse(outgoing)).get("/MSH-10");
        String ackControlId = new Terser(parser.parse(ackText)).get("/MSA-2");
        if (!requestControlId.equals(ackControlId)) {
            throw new java.io.IOException("HL7 ACK control ID does not match order request");
        }
        return new Hl7OrderResponse(code, code, uid, outgoing, ackText);
    }

    private String readMllpFrame(InputStream in) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int value;
        while ((value = in.read()) != -1 && value != VT) { /* skip bytes before frame */ }
        if (value == -1) throw new java.io.EOFException("Connection closed before MLLP ACK frame");
        while ((value = in.read()) != -1) {
            if (value == FS) { if (in.read() != CR) throw new java.io.IOException("Malformed MLLP frame terminator"); break; }
            bytes.write(value);
        }
        if (value == -1) throw new java.io.EOFException("Connection closed before MLLP frame terminator");
        return bytes.toString(StandardCharsets.UTF_8);
    }

    private static String generateUid(String patientId, String accession) {
        UUID stableId = UUID.nameUUIDFromBytes((blank(patientId) + "|" + blank(accession)).getBytes(StandardCharsets.UTF_8));
        byte[] uuidBytes = java.nio.ByteBuffer.allocate(16)
                .putLong(stableId.getMostSignificantBits())
                .putLong(stableId.getLeastSignificantBits())
                .array();
        return "2.25." + new java.math.BigInteger(1, uuidBytes);
    }
    private static String blank(String value) { return value == null ? "" : value.trim(); }
    private static String component(String value) { return escape(blank(value)); }
    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\E\\").replace("|", "\\F\\").replace("^", "\\S\\").replace("&", "\\T\\").replace("~", "\\R\\").replace("\r", " ").replace("\n", " ");
    }
}
