package com.hims.entity.repository;

import com.hims.entity.RadOrderHd;
import com.hims.entity.Visit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

public interface RadOrderHdRepository extends JpaRepository<RadOrderHd, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select hd from RadOrderHd hd where hd.id = :id")
    Optional<RadOrderHd> findByIdForReportUpdate(@Param("id") Long id);

    List<RadOrderHd> findAllByVisit_Id(Long visitId);

    List<RadOrderHd> findAllByVisitId(Long visitId);
}
