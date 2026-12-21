package com.hims.response;

import lombok.Data;

import java.time.LocalDate;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

@Data
public class OtBookingHistoryResponse {
    private Long otBookingId;
    private Long otBookingRequestId;
    private Long patientId;
    private String uhidNo;
    private String patientName;
    private LocalDate dob;
    private Long genderId;
    private String gender;
    private Long wardId;
    private String wardName;
    private Long bedId;
    private String bedName;
    private Long departmentId;
    private String departmentName;
    private List<SurgeryDetail> surgeries;
    private LocalDate preferredDate;
    private LocalTime preferredStartTime;
    private LocalTime preferredEndTime;
    private Long otId;
    private String otName;
    private String pacRequired;
    private String pacDone;
    private String isChecklistDone;
    private LocalDate scheduledDate;
    private LocalTime scheduledStartTime;
    private LocalDateTime receivedTime;
    private LocalDateTime bookedDate;
    private String bookingNo;
    private Long primarySurgeonId;
    private String surgeonName;
    private String priority;
    private LocalDateTime cancelledDate;
    private String cancelledBy;
    private Long bookingStatusId;
    private String statusName;

    @Data
    public static class SurgeryDetail {
        private Long otBookingId;
        private Long otBookingRequestDtId;
        private Long surgeryId;
        private String surgeryName;
        private BigDecimal surgeryPrice;
        private Long surgeryTypeId;
        private String surgeryTypeName;
        private String surgeryLevel;
        private String anesthesiaRequired;
    }
}
