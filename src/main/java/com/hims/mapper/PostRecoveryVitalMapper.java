package com.hims.mapper;

import com.hims.entity.IpVitals;
import com.hims.request.PostRecoveryVitalRequest;
import com.hims.response.PostRecoveryVitalResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface PostRecoveryVitalMapper {
    @Mapping(target = "ipVitalsId", ignore = true)
    @Mapping(target = "inpatient", ignore = true)
    @Mapping(target = "otSurgeryExecution", ignore = true)
    @Mapping(target = "weight", ignore = true)
    @Mapping(target = "bmi", ignore = true)
    @Mapping(target = "lastUpdateDate", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "lastUpdatedBy", ignore = true)
    IpVitals toEntity(PostRecoveryVitalRequest request);

    @Mapping(target = "inpatientId", source = "inpatient.inpatientId")
    @Mapping(target = "otSurgeryExecutionId", source = "otSurgeryExecution.otSurgeryExecutionId")
    @Mapping(target = "recordedBy", source = "createdBy")
    PostRecoveryVitalResponse toResponse(IpVitals vital);
}
