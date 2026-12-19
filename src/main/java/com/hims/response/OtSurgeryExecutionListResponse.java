package com.hims.response;

@lombok.Data
public class OtSurgeryExecutionListResponse {
    private Long otSurgeryExecutionId;
    private java.time.LocalDateTime surgeryStartDatetime;
    private java.time.LocalDateTime surgeryEndDatetime;
    private Long otBookingId;
    private String bookingNo;
    private String surgeryName;
    private Long primarySurgeonId;
    private String isAnesthesiaRequired;
    private String anaesthesiaTypeName;
    private Long otId;
    private String otName;
    private Long inpatientId;
    private String admissionNo;
    private java.time.LocalDate patientDob;
    private String mobileNo;
    private Long wardId;
    private String wardName;
    private Long roomId;
    private String roomName;
    private Long bedId;
    private String bedNumber;
    private String handoverGivenBy;
    private String status;
    private String recoveryStatus;
    private String patientName;
    private String surgeonName;
}
