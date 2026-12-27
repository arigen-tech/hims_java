package com.hims.response;

import java.time.LocalDate;

public record InpatientOtBookingResponse(
        Long otBookingId,
        String otBookingNo, Long surgeryId,
        String surgeryName,
        LocalDate surgeryDate,
        IdName operationTheatre,
        IdName bookingStatus,
        String priority,
        IdName surgeon,
        Long inpatientId) {

    public record IdName(Long id, String name) {
    }
}
