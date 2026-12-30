package com.hims.response;

@lombok.Data
public class OtSurgeryExecutionListResponse {
    private Long otSurgeryExecutionId;
    private java.time.LocalDateTime surgeryStartDatetime;
    private java.time.LocalDateTime surgeryEndDatetime;
    private Long otBookingId;
    private String bookingNo;
    private Long surgeryId;
    private String surgeryName;
    private String surgeryLevel;
    private Long primarySurgeonId;
    private String isAnesthesiaRequired;
    private Long anaesthesiaTypeId;
    private String anaesthesiaTypeName;
    private Character complication;
    private String complicationRemarks;
    private Character isPacRequired;
    private Character isPacDone;
    private String priority;
    private Long otId;
    private String otName;
    private Long inpatientId;
    private String admissionNo;
    private java.time.LocalDate patientDob;
    private String gender;
    private String mobileNo;
    private Long wardId;
    private String wardName;
    private Long roomId;
    private String roomName;
    private Long bedId;
    private String bedNumber;
    private String handoverGivenBy;
    private String status;
    private Long statusId;
    private String statusCode;
    private String statusName;
    private String patientName;
    private String surgeonName;
}
