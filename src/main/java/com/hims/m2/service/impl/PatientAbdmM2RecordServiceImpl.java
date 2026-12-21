package com.hims.m2.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.hims.constants.AppConstants;
import com.hims.exception.SDDException;
import com.hims.m2.entity.Repository.AbdmHieRequestDtRepository;
import com.hims.m2.entity.Repository.AbdmPatientM2Repository;
import com.hims.m2.entity.Repository.MasFhirHiTypeRepository;
import com.hims.m2.mapper.AbdmM2Mapper;
import com.hims.m2.projection.AbdmHieProjection;
import com.hims.m2.projection.PatientAbdmM2RecordProjection;
import com.hims.m2.response.AbdmHieResponse;
import com.hims.m2.response.PatientAbdmM2RecordResponse;
import com.hims.m2.service.PatientAbdmM2RecordService;
import com.hims.projection.PatientAbdmM2RecordCountProjection;
import com.hims.response.ApiResponse;
import com.hims.utils.ResponseUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;


@Slf4j
@Service
@RequiredArgsConstructor
public class PatientAbdmM2RecordServiceImpl implements PatientAbdmM2RecordService {

    private final MasFhirHiTypeRepository masFhirHiTypeRepository;

    private final AbdmPatientM2Repository abdmPatientM2Repository;

    private final AbdmHieRequestDtRepository abdmHieRequestDtRepository;

    private final AbdmM2Mapper abdmM2Mapper;


    @Override
    public ApiResponse<PatientAbdmM2RecordCountProjection> getPatientRecordCountsForAbdmM2(
            Long patientId,
            String hiType
    ) {
        try {
            if (hiType == null || hiType.isBlank()) {
                throw new SDDException(
                        "hiType",
                        HttpStatus.BAD_REQUEST.value(),
                        "Please provide Document Type for Records"
                );
            }

            if (!masFhirHiTypeRepository.existsByHiTypeCode(hiType)) {
                throw new SDDException(
                        "hiType",
                        HttpStatus.NOT_FOUND.value(),
                        "Provided hiType is not correct"
                );
            }

            PatientAbdmM2RecordCountProjection counts;

            if (hiType.equalsIgnoreCase(AppConstants.FHIR_OPD_DOCUMENT_TYPE)) {

                counts = abdmPatientM2Repository.countOPDRecords(patientId);

            } else if (hiType.equalsIgnoreCase(AppConstants.FHIR_LAB_RADIO_DOCUMENT_TYPE)) {

                counts = abdmPatientM2Repository.countLabAndRadRecords(patientId);

            } else if (hiType.equalsIgnoreCase(
                    AppConstants.FHIR_IP_OPD_PRESCRIPTION_DOCUMENT_TYPE)) {

                counts = abdmPatientM2Repository.countPharmacyRecords(patientId);

            } else if (hiType.equalsIgnoreCase(
                    AppConstants.FHIR_IP_DISCHARGE_DOCUMENT_TYPE)) {

                counts = abdmPatientM2Repository.countIPDischargeRecords(patientId);

            } else {
                throw new SDDException(
                        "hiType",
                        HttpStatus.BAD_REQUEST.value(),
                        "Count is not configured for the provided Document Type"
                );
            }

            return ResponseUtils.createSuccessResponse(
                    counts,
                    new TypeReference<>() {}
            );

        } catch (SDDException e) {
            log.error("getPatientRecordCountsForAbdmM2 error", e);

            return ResponseUtils.createFailureResponse(
                    null,
                    new TypeReference<>() {},
                    e.getMessage(),
                    e.getStatus()
            );

        } catch (Exception e) {
            log.error("getPatientRecordCountsForAbdmM2 error", e);

            return ResponseUtils.createFailureResponse(
                    null,
                    new TypeReference<>() {},
                    e.getMessage(),
                    HttpStatus.INTERNAL_SERVER_ERROR.value()
            );
        }
    }


    @Override
    public ApiResponse<Page<PatientAbdmM2RecordResponse>> getPatientRecordsForAbdmM2WrtPatient(
            Long patientId,
            int page,
            int size,
            String hiType,
            String abhaLinkedStatus
    ) {
        try {
            log.info("getPatientRecordsForAbdmM2WrtPatient method started for patientId - {}" +
                    ",page - {}, size - {},hiType - {} , abhaLinkedStatus - {}",patientId,page,size,hiType,abhaLinkedStatus);

            if(hiType == null){
                throw  new SDDException("hiType",HttpStatus.BAD_REQUEST.value(), "Please provide Document Type for Records");
            }else{
                if(! masFhirHiTypeRepository.existsByHiTypeCode(hiType)){
                    throw  new SDDException("hiType",HttpStatus.NOT_FOUND.value(), "Provided hiTypes is not correct ");
                }
                Pageable pageable;
                Page<PatientAbdmM2RecordResponse> responsePage = null;


                if(hiType.equalsIgnoreCase(AppConstants.FHIR_OPD_DOCUMENT_TYPE)){

                    pageable=PageRequest.of(page,size);

                    Page<PatientAbdmM2RecordProjection> patientProjection
                            = abdmPatientM2Repository.getOPConsultationPatientRecordsForAbdmM2WrtPatient(
                            patientId,
                            abhaLinkedStatus,
                            pageable
                    );

                    responsePage = patientProjection.map(
                            projection -> abdmM2Mapper.mapToPatientOPConsultationRecordResponse(projection, hiType)
                    );
                    

                } else if (hiType.equalsIgnoreCase(AppConstants.FHIR_LAB_RADIO_DOCUMENT_TYPE)) {

                    pageable=PageRequest.of(page,size);

                    Page<PatientAbdmM2RecordProjection> labProjection =
                            abdmPatientM2Repository.getLabAndRadPatientRecordsForAbdmM2(
                                    patientId,
                                    abhaLinkedStatus,
                                    pageable
                            );

                    responsePage = labProjection.map(
                            projection -> abdmM2Mapper.mapToLabRadRecordResponse(projection, hiType)
                    );
                    
                }else if (AppConstants.FHIR_IP_OPD_PRESCRIPTION_DOCUMENT_TYPE.equalsIgnoreCase(hiType)){

                    pageable=PageRequest.of(page,size);

                    Page<PatientAbdmM2RecordProjection> prescriptionProjection =
                            abdmPatientM2Repository  .getPharmacyPatientRecordsForAbdmM2(
                                    patientId,
                                    abhaLinkedStatus,
                                    pageable
                            );

                    responsePage = prescriptionProjection.map(
                            projection -> abdmM2Mapper.mapToPrescriptionRecordResponse(projection, hiType)
                    );
                }else if (hiType.equalsIgnoreCase(AppConstants.FHIR_IP_DISCHARGE_DOCUMENT_TYPE)) {

                    pageable = PageRequest.of(page, size);

                    Page<PatientAbdmM2RecordProjection> ipDischargeProjection =
                            abdmPatientM2Repository.getIPDischargePatientRecordsForAbdmM2(
                                    patientId,
                                    abhaLinkedStatus,
                                    pageable
                            );

                    responsePage = ipDischargeProjection.map(
                            projection -> abdmM2Mapper.mapToIPDischargeRecordResponse(
                                    projection, hiType
                            )
                    );
                }

                log.info("getPatientRecordsForAbdmM2WrtPatient method ended for patientId - {}" +
                        ",page - {}, size - {},hiType - {} , abhaLinkedStatus - {}",patientId,page,size,hiType,abhaLinkedStatus);
                return  ResponseUtils.createSuccessResponse(responsePage, new TypeReference<>() {});

            }
            
        }catch (SDDException e){
            log.error("getPatientRecordsForAbdmM2WrtPatient method error :: ",e);
            return ResponseUtils.createFailureResponse(null,
                    new TypeReference<>(){},
                    e.getMessage(),
                    e.getStatus()
            );
        } catch (Exception e){
            log.error("getPatientRecordsForAbdmM2WrtPatient method error :: ",e);
            return ResponseUtils.createFailureResponse(null,
                    new TypeReference<>() {},
                    e.getMessage(),
                    HttpStatus.INTERNAL_SERVER_ERROR.value()
            );
        }
    }

    @Override
    public ApiResponse<AbdmHieResponse> getAbdmHieDetails(String source, Long sourceId) {
        AbdmHieProjection abdmHieProjection = abdmHieRequestDtRepository
                .findBySourceAndSourceId(source, sourceId)
                .orElseThrow(() ->
                        new SDDException(
                                "AbdmHieDetails",
                                HttpStatus.NOT_FOUND.value(),
                                "No ABDM HIE details found for the given source and sourceId"
                        )
                );
        return ResponseUtils.createSuccessResponse(
                abdmM2Mapper.mapToAbdmHieResponse(abdmHieProjection),
                new TypeReference<>() {}
        );
    }


}
