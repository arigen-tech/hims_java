package com.hims.m1.service.serviceImpl;

import com.hims.m1.apiResponse.ApiResponse;
import com.hims.m1.apiResponse.ResponseUtils;
import com.hims.m1.enumData.ErrorCodeEnum;
import com.hims.m1.exception.HeaderValidationException;
import com.hims.m1.exception.SDDException;
import com.hims.m1.response.MasterResponse;
import com.hims.m1.service.MasterService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.hims.m2.entity.Repository.MasFhirHiTypeRepository;
import com.hims.m2.mapper.AbdmM2Mapper;
import com.hims.m2.response.MasFhirHiTypeResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class MasterServiceImpl implements MasterService {

private final MasFhirHiTypeRepository masFhirHiTypeRepository;

private final AbdmM2Mapper abdmM2Mapper;

    @Override
    public ApiResponse<List<MasterResponse>> getVerificationType() {
        try {

            List<MasterResponse> responseList = new ArrayList<>();

            MasterResponse m1 = new MasterResponse();
            m1.setId("1001");
            m1.setMaster_name("Aadhaar Number");
            m1.setMaster_description("Aadhaar Number");

            MasterResponse m2 = new MasterResponse();
            m2.setId("1002");
            m2.setMaster_name("Mobile Number");
            m2.setMaster_description("Mobile Number");

            MasterResponse m3 = new MasterResponse();
            m3.setId("1003");
            m3.setMaster_name("Abha Address");
            m3.setMaster_description("Abha Address");

            MasterResponse m4 = new MasterResponse();
            m4.setId("1004");
            m4.setMaster_name("Abha Number");
            m4.setMaster_description("Abha register Mobile Number");


            responseList.add(m1);
            responseList.add(m2);
            responseList.add(m3);
            responseList.add(m4);

            log.info("Verification types fetched successfully, total: {}", responseList.size());

            return ResponseUtils.createSuccessResponse(
                    responseList,
                    new TypeReference<List<MasterResponse>>() {
                    },
                    true,
                    ErrorCodeEnum.PR1097.getMessage()
            );

        } catch (HeaderValidationException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Error while fetching verification types", ex);
            throw new SDDException(
                    false,
                    "Internal error while fetching verification types",
                    ex
            );
        }
    }

    @Override
    public com.hims.response.ApiResponse<List<MasFhirHiTypeResponse>> getFhirHiTypes(int flag) {
        try {
            List<MasFhirHiTypeResponse> responseList ;
            if(flag == 0) {

                 responseList
                        = masFhirHiTypeRepository.findAllByOrderByUpdatedDateDesc()
                        .stream()
                        .map(abdmM2Mapper::mapToMasFhirHiTypeResponse)
                        .toList();
            } else if (flag==1) {
                responseList
                        = masFhirHiTypeRepository.findByStatusIgnoreCaseOrderByHiTypeNameAsc("y")
                        .stream()
                        .map(abdmM2Mapper::mapToMasFhirHiTypeResponse)
                        .toList();
            }else{
                throw new com.hims.exception.SDDException(
                        "flag",
                        HttpStatus.BAD_REQUEST.value(),
                        "Invalid flag value. Must be either 0 or 1."
                );
            }
            return com.hims.utils.ResponseUtils.createSuccessResponse(
                    responseList,
                    new TypeReference<>() {}
            );
        }catch (com.hims.exception.SDDException e){
            log.error("Error while fetching FHIR HI types", e);
            return com.hims.utils.ResponseUtils.createFailureResponse(
                    null,
                    new TypeReference<>() {},
                    e.getMessage(),
                    e.getStatus()
            );
        }catch (Exception e){
            log.error("Error while fetching FHIR HI types", e);
           return com.hims.utils.ResponseUtils.createFailureResponse(
                   null,
                    new TypeReference<>() {},
                   e.getMessage(),
                   HttpStatus.INTERNAL_SERVER_ERROR.value()
            );
        }
    }


}
