package com.hims.m2.service.impl;

import com.hims.m2.entity.AbdmRequestMap;
import com.hims.m2.entity.Repository.AbdmRequestMapRepository;
import com.hims.m2.service.AbdmRequestMapService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Permanent requestId -> local patientId mapping. Never throws: a failure here must not break an ABDM call. */
@Slf4j
@Service
@RequiredArgsConstructor
public class AbdmRequestMapServiceImpl implements AbdmRequestMapService {

    private final AbdmRequestMapRepository repository;

    @Override
    public void save(String requestId, Object patientId, String abhaAddress, String callType) {
        if (requestId == null || patientId == null) return;
        try {
            AbdmRequestMap row = new AbdmRequestMap();
            row.setRequestId(requestId);
            row.setPatientId(String.valueOf(patientId));
            row.setAbhaAddress(abhaAddress);
            row.setCallType(callType);
            repository.save(row);
        } catch (Exception e) {
            log.error("Could not store request map {}: {}", requestId, e.getMessage());
        }
    }

    @Override
    public String findPatientId(String requestId) {
        if (requestId == null) return null;
        try {
            return repository.findById(requestId).map(AbdmRequestMap::getPatientId).orElse(null);
        } catch (Exception e) {
            log.error("Could not read request map {}: {}", requestId, e.getMessage());
            return null;
        }
    }
}