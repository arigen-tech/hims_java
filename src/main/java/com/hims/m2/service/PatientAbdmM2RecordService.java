package com.hims.m2.service;


import com.hims.m2.response.PatientAbdmM2RecordResponse;
import com.hims.response.ApiResponse;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.RequestParam;

public interface PatientAbdmM2RecordService {

    public ApiResponse<Page<PatientAbdmM2RecordResponse>> getPatientRecordsForAbdmM2WrtPatient(
            Long patientId,
            int page,
            int size,
            String hiType,
            String abhaLinkedStatus
    );
}
