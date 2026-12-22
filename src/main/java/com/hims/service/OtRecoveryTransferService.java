package com.hims.service;
import com.hims.request.OtRecoveryTransferRequest;
import com.hims.response.ApiResponse;
import com.hims.response.OtRecoveryTransferResponse;

public interface OtRecoveryTransferService {
    ApiResponse<com.hims.response.PostRecoveryPatientTransferResponse> transferFromRecovery(com.hims.request.PostRecoveryPatientTransferRequest request);
    ApiResponse<com.hims.response.PostRecoveryPatientTransferResponse> getPatientTransfer(Long executionId);
    ApiResponse<OtRecoveryTransferResponse> transfer(OtRecoveryTransferRequest request);
}
