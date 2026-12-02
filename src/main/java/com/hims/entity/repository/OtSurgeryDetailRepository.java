package com.hims.entity.repository;

import com.hims.entity.OtSurgeryDetail;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface OtSurgeryDetailRepository extends JpaRepository<OtSurgeryDetail, Long> {
    boolean existsByOtSurgeryExecution_OtBooking_OtBookingId(Long otBookingId);
    Optional<OtSurgeryDetail> findByOtSurgeryExecution_OtBooking_OtBookingId(Long otBookingId);
    Optional<OtSurgeryDetail> findByOtSurgeryExecution_OtBooking_OtBookingIdAndStatus(Long otBookingId, String status);
}
