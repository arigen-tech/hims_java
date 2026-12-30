package com.hims.entity.repository;

import com.hims.entity.OtBookingStatusLog;
import com.hims.response.OtBookingStatusLogResponse;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OtBookingStatusLogRepository extends JpaRepository<OtBookingStatusLog, Long> {

    @Query("""
            SELECT new com.hims.response.OtBookingStatusLogResponse(
                statusLog.otBookingStatusLogId, statusLog.otBooking.otBookingId,
                previousStatus.bookingStatusId, previousStatus.statusCode, previousStatus.statusName,
                nextStatus.bookingStatusId, nextStatus.statusCode, nextStatus.statusName,
                statusLog.actionRemarks, statusLog.changedBy, statusLog.changedDate,
                statusLog.status, statusLog.lastChgBy, statusLog.lastChgDate)
            FROM OtBookingStatusLog statusLog
            LEFT JOIN statusLog.fromStatus previousStatus
            JOIN statusLog.toStatus nextStatus
            WHERE statusLog.otBooking.otBookingId = :otBookingId
            ORDER BY statusLog.otBookingStatusLogId, statusLog.changedDate DESC
            """)
    List<OtBookingStatusLogResponse> findStatusHistoryByOtBookingId(@Param("otBookingId") Long otBookingId);
}
