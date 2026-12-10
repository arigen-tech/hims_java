package com.hims.entity.repository;

import com.hims.entity.OtSurgeryExecution;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface OtSurgeryExecutionRepository extends JpaRepository<OtSurgeryExecution, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select e from OtSurgeryExecution e where e.otBooking.otBookingId = :bookingId")
    Optional<OtSurgeryExecution> findForSurgeryDetailUpdate(
            @org.springframework.data.repository.query.Param("bookingId") Long bookingId);

    Optional<OtSurgeryExecution> findByOtBooking_OtBookingId(Long otBookingId);
}
