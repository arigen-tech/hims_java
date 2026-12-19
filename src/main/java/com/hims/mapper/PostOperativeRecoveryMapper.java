package com.hims.mapper;

import com.hims.entity.PostOperativeRecovery;
import com.hims.request.PostOperativeRecoveryRequest;
import com.hims.response.PostOperativeRecoveryResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.InheritConfiguration;

@Mapper(componentModel = "spring")
public interface PostOperativeRecoveryMapper {
    @Mapping(target = "postOperativeRecoveryId", ignore = true)
    @Mapping(target = "inpatient", ignore = true)
    @Mapping(target = "otBooking", ignore = true)
    @Mapping(target = "otSurgeryExecution", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "createdDate", ignore = true)
    @Mapping(target = "lastChgBy", ignore = true)
    @Mapping(target = "lastChgDate", ignore = true)
    @Mapping(target = "clearanceDatetime", ignore = true)
    PostOperativeRecovery toEntity(PostOperativeRecoveryRequest request);

    @InheritConfiguration(name = "toEntity")
    void updateEntity(PostOperativeRecoveryRequest request, @MappingTarget PostOperativeRecovery recovery);

    @Mapping(target = "inpatientId", source = "inpatient.inpatientId")
    @Mapping(target = "otBookingId", source = "otBooking.otBookingId")
    @Mapping(target = "otSurgeryExecutionId", source = "otSurgeryExecution.otSurgeryExecutionId")
    @Mapping(target = "receivedBy", source = "otSurgeryExecution.receivedBy")
    @Mapping(target = "receivedDatetime", source = "otSurgeryExecution.receivedDatetime")
    @Mapping(target = "receivingRemarks", source = "otSurgeryExecution.receivingRemarks")
    PostOperativeRecoveryResponse toResponse(PostOperativeRecovery recovery);
}
