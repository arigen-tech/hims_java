package com.hims.entity.repository;

import com.hims.entity.PostOperativeRecovery;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PostOperativeRecoveryRepository extends JpaRepository<PostOperativeRecovery, Long> {
    @Query("select r.otBooking.otBookingId from PostOperativeRecovery r "
            + "where r.otSurgeryExecution.otSurgeryExecutionId = :executionId")
    Optional<Long> findBookingIdByExecutionId(@Param("executionId") Long executionId);

    boolean existsByOtSurgeryExecution_OtSurgeryExecutionId(Long executionId);
    @EntityGraph(attributePaths = "bookingStatus")
    Optional<PostOperativeRecovery> findFirstByOtSurgeryExecution_OtSurgeryExecutionIdOrderByPostOperativeRecoveryIdDesc(
            Long executionId);
}
