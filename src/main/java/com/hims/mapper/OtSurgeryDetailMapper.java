package com.hims.mapper;

import com.hims.entity.OtSurgeryDetail;
import com.hims.request.OtSurgeryDetailRequest;
import com.hims.response.OtSurgeryDetailResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

@Mapper(componentModel = "spring")
public interface OtSurgeryDetailMapper {
    @Mapping(target = "otSurgeryDetailId", ignore = true)
    @Mapping(target = "otSurgeryExecution", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "lastChgBy", ignore = true)
    @Mapping(target = "lastChgDate", ignore = true)
    OtSurgeryDetail toEntity(OtSurgeryDetailRequest request);

    @Mapping(target = "otSurgeryDetailId", ignore = true)
    @Mapping(target = "otSurgeryExecution", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "lastChgBy", ignore = true)
    @Mapping(target = "lastChgDate", ignore = true)
    void updateEntity(OtSurgeryDetailRequest request, @MappingTarget OtSurgeryDetail detail);

    @Mapping(target = "otBookingId", source = "otSurgeryExecution.otBooking.otBookingId")
    @Mapping(target = "otSurgeryExecutionId", source = "otSurgeryExecution.otSurgeryExecutionId")
    @Mapping(target = "surgeryStartDatetime", source = "otSurgeryExecution.surgeryStartDatetime")
    @Mapping(target = "surgeryEndDatetime", source = "otSurgeryExecution.surgeryEndDatetime")
    @Mapping(target = "executionStatus", source = "otSurgeryExecution.executionStatus")
    OtSurgeryDetailResponse toResponse(OtSurgeryDetail detail);
}
