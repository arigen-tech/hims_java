package com.hims.response;
import lombok.Data;

@Data
public class OtRecoveryTransferResponse {
    private Long transferId;
    private String transferNo;
    private Long inpatientId;
    private Long otBookingId;
    private Long wardId;
    private Long roomId;
    private Long bedId;
    private String transferStatus;
    private String handoverGivenBy;
}
