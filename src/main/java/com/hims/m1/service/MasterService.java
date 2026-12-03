package com.hims.m1.service;


import com.hims.m1.apiResponse.ApiResponse;
import com.hims.m1.response.MasterResponse;
import com.hims.m2.entity.MasFhirHiType;
import com.hims.m2.response.MasFhirHiTypeResponse;

import java.util.List;

public interface MasterService {

    ApiResponse<List<MasterResponse>> getVerificationType();

    com.hims.response.ApiResponse<List<MasFhirHiTypeResponse>> getFhirHiTypes(int flag);

}
