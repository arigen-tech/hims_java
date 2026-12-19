package com.hims.service;
import com.hims.request.OtRecoveryTransferRequest;
import com.hims.response.ApiResponse;
import com.hims.response.OtRecoveryTransferResponse;

public interface OtRecoveryTransferService {
    ApiResponse<OtRecoveryTransferResponse> transfer(OtRecoveryTransferRequest request);
}
