package com.hims.m2.entity.Repository;

import com.hims.entity.PatientAbhaMapping;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/** ABDM-only queries on patient_abha_mapping (kept apart from your existing repositories). */
public interface AbdmAbhaMappingRepository extends JpaRepository<PatientAbhaMapping, Long> {

    Optional<PatientAbhaMapping> findFirstByPatient_Id(Long patientId);

    /** Saves the ABHA address on the patient's mapping row; never overwrites an existing value. */
    @Transactional
    @Modifying
    @Query("update PatientAbhaMapping m set m.abhaAddress = :abha, m.updatedAt = :now "
            + "where m.patient.id = :patientId and (m.abhaAddress is null or m.abhaAddress = '')")
    int setAbhaAddressIfEmpty(@Param("patientId") Long patientId,
                              @Param("abha") String abha,
                              @Param("now") LocalDateTime now);
}