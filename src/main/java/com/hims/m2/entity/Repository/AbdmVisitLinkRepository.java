package com.hims.m2.entity.Repository;

import com.hims.entity.Visit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/** ABDM-only queries on the visit table (kept apart from your existing VisitRepository). */
public interface AbdmVisitLinkRepository extends JpaRepository<Visit, Long> {

    boolean existsByIdAndPatient_Id(Long visitId, Long patientId);

    /** Marks one visit as linked. The patient condition makes sure the visit really belongs to that patient. */
    @Transactional
    @Modifying
    @Query("update Visit v set v.abhaLinked = 'Y', v.abhaLinkedAt = :now "
            + "where v.id = :visitId and v.patient.id = :patientId")
    int markVisitLinked(@Param("visitId") Long visitId,
                        @Param("patientId") Long patientId,
                        @Param("now") LocalDateTime now);

    @Query("select v from Visit v where v.patient.id = :pid and (v.abhaLinked is null or v.abhaLinked <> 'Y') order by v.visitDate desc")
    List<Visit> findUnlinked(@Param("pid") Long patientId);
}