package com.hims.m2.source;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

/** One kind of record that can become an ABDM care context. */
public interface CareContextSource {

    /** A record the patient could still link. */
    record Candidate(Long id, String display) {}

    String code();                                   // OPD, LAB, RADIO, OP_PHAR ...

    String hiType();                                 // ABDM health information type

    /** false until the bundle builder for this source exists. */
    default boolean enabled() { return true; }

    boolean belongsToPatient(Long sourceId, Long patientId);

    /** The source table's own status column says the record is final (result validated, report done ...). */
    boolean isReady(Long sourceId);

    /** Final records of this patient that are not linked to ABDM yet. Used by patient-initiated discovery. */
    default List<Candidate> findUnlinked(Long patientId) { return List.of(); }

    /** Sets abha_linked = 'Y'. @return rows changed */
    int markLinked(Long sourceId, Long patientId, LocalDateTime at);

    /** @return the FHIR bundle as JSON, or null when there is nothing to send */
    String buildBundleJson(Long sourceId, Instant from, Instant to);


    /** The visit this record belongs to, or null when it has none (for example an IPD-referred order). */
    default Long visitIdOf(Long sourceId) { return null; }
}