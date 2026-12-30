package com.hims.service;

import com.hims.request.PostRecoveryVitalRequest;
import com.hims.response.ApiResponse;
import com.hims.response.PostRecoveryVitalResponse;
import java.util.List;

public interface PostRecoveryVitalService {
    ApiResponse<PostRecoveryVitalResponse> create(PostRecoveryVitalRequest request);
    ApiResponse<List<PostRecoveryVitalResponse>> getByExecutionId(Long otSurgeryExecutionId);
}
