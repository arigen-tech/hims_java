package com.hims.service;

import com.hims.request.OtSurgerySignoutRequest;
import com.hims.response.ApiResponse;
import com.hims.response.OtSurgerySignoutResponse;

public interface OtSurgerySignoutService {
    ApiResponse<OtSurgerySignoutResponse> save(OtSurgerySignoutRequest request);
    ApiResponse<OtSurgerySignoutResponse> getByBookingId(Long otBookingId);
}
