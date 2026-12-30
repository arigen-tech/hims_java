package com.hims.response;

import java.time.LocalDateTime;

public record OtBookingStatusLogResponse(
        Long otBookingStatusLogId,
        Long otBookingId,
        Long fromStatusId,
        String fromStatusCode,
        String fromStatusName,
        Long toStatusId,
        String toStatusCode,
        String toStatusName,
        String actionRemarks,
        String changedBy,
        LocalDateTime changedDate,
        String status,
        String lastChgBy,
        LocalDateTime lastChgDate) {
}
