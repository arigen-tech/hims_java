package com.hims.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.hims.entity.*;
import com.hims.entity.repository.IpVitalsRepository;
import com.hims.entity.repository.OtSurgeryExecutionRepository;
import com.hims.exception.SDDException;
import com.hims.mapper.PostRecoveryVitalMapper;
import com.hims.request.PostRecoveryVitalRequest;
import com.hims.response.ApiResponse;
import com.hims.response.PostRecoveryVitalResponse;
import com.hims.service.PostRecoveryVitalService;
import com.hims.service.UserContextService;
import com.hims.utils.ResponseUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class PostRecoveryVitalServiceImpl implements PostRecoveryVitalService {
    private final IpVitalsRepository vitalsRepository;
    private final OtSurgeryExecutionRepository executionRepository;
    private final PostRecoveryVitalMapper mapper;
    private final UserContextService userContextService;

    @Override
    @Transactional
    public ApiResponse<PostRecoveryVitalResponse> create(PostRecoveryVitalRequest request) {
        OtSurgeryExecution execution = executionRepository.findById(request.getOtSurgeryExecutionId())
                .orElseThrow(() -> new SDDException(404, "Surgery execution not found"));
        OtBookingRequestDt detail = execution.getOtBookingRequestDt();
        Inpatient inpatient = detail == null || detail.getOtBookingRequest() == null
                ? null : detail.getOtBookingRequest().getAdmissionId();
        if (inpatient == null || !inpatient.getInpatientId().equals(request.getInpatientId())) {
            throw new SDDException(400, "Inpatient does not match the surgery execution");
        }
        if (!"Y".equals(execution.getStatus())) {
            throw new SDDException(400, "Surgery execution is inactive");
        }
        IpVitals vital = mapper.toEntity(request);
        vital.setInpatient(inpatient);
        vital.setOtSurgeryExecution(execution);
        String actor = userContextService.getCurrentUserFullNameFromToken();
        vital.setCreatedBy(actor);
        vital.setLastUpdatedBy(actor);
        vital.setLastUpdateDate(LocalDateTime.now());
        return ResponseUtils.createSuccessResponse(mapper.toResponse(vitalsRepository.save(vital)),
                new TypeReference<>() {});
    }

    @Override
    @Transactional(readOnly = true)
    public ApiResponse<List<PostRecoveryVitalResponse>> getByExecutionId(Long otSurgeryExecutionId) {
        if (!executionRepository.existsById(otSurgeryExecutionId)) {
            throw new SDDException(404, "Surgery execution not found");
        }
        List<PostRecoveryVitalResponse> responses = vitalsRepository
                .findByOtSurgeryExecution_OtSurgeryExecutionIdOrderByObservationDatetimeDescIpVitalsIdDesc(otSurgeryExecutionId)
                .stream().map(mapper::toResponse).toList();
        return ResponseUtils.createSuccessResponse(responses, new TypeReference<>() {});
    }
}
