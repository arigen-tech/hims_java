package com.hims.service;

import com.hims.request.PostOperativeRecoveryRequest;
import com.hims.response.ApiResponse;
import com.hims.response.PostOperativeRecoveryResponse;

public interface PostOperativeRecoveryService {
    ApiResponse<PostOperativeRecoveryResponse> create(PostOperativeRecoveryRequest request);
    ApiResponse<PostOperativeRecoveryResponse> getByExecutionId(Long otSurgeryExecutionId);
}
