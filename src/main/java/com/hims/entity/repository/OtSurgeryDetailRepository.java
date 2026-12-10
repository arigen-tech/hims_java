package com.hims.entity.repository;

import com.hims.entity.OtSurgeryDetail;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface OtSurgeryDetailRepository extends JpaRepository<OtSurgeryDetail, Long> {
    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM public.ot_surgery_detail d
                JOIN public.ot_surgery_execution e
                    ON e.ot_surgery_execution_id = d.ot_surgery_execution_id
                WHERE e.ot_booking_id = :otBookingId
            )
            """, nativeQuery = true)
    boolean existsByOtSurgeryExecution_OtBooking_OtBookingId(@Param("otBookingId") Long otBookingId);

    @Query(value = """
            SELECT d.*
            FROM public.ot_surgery_detail d
            JOIN public.ot_surgery_execution e
                ON e.ot_surgery_execution_id = d.ot_surgery_execution_id
            WHERE e.ot_booking_id = :otBookingId
            """, nativeQuery = true)
    Optional<OtSurgeryDetail> findByOtSurgeryExecution_OtBooking_OtBookingId(
            @Param("otBookingId") Long otBookingId);

    @Query(value = """
            SELECT d.*
            FROM public.ot_surgery_detail d
            JOIN public.ot_surgery_execution e
                ON e.ot_surgery_execution_id = d.ot_surgery_execution_id
            WHERE e.ot_booking_id = :otBookingId
            """, nativeQuery = true)
    Optional<OtSurgeryDetail> findByOtSurgeryExecution_OtBooking_OtBookingIdAndStatus(
            @Param("otBookingId") Long otBookingId);
}
