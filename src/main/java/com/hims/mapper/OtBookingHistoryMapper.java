package com.hims.mapper;

import com.hims.projection.OtBookingHistoryProjection;
import com.hims.projection.PendingForOtSurgeryProjection;
import com.hims.response.OtBookingHistoryResponse;
import com.hims.response.OtBookingHistoryExecutionResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface OtBookingHistoryMapper {
    @Mapping(target = "otBookingId", source = "id")
    @Mapping(target = "otBookingRequestId", source = "headerid")
    @Mapping(target = "isChecklistDone", source = "checklistDone")
    @Mapping(target = "surgeries", ignore = true)
    OtBookingHistoryResponse toResponse(OtBookingHistoryProjection projection);

    @Mapping(target = "otBookingId", source = "id")
    @Mapping(target = "otBookingRequestId", source = "headerid")
    @Mapping(target = "isChecklistDone", source = "checklistDone")
    @Mapping(target = "surgeries", ignore = true)
    @Mapping(target = "roomId", source = "roomId")
    @Mapping(target = "bedId", source = "bedId")
    OtBookingHistoryExecutionResponse toExecutionResponse(OtBookingHistoryProjection projection);

    @Mapping(target = "otBookingRequestDtId", source = "otBookingDtId")
    @Mapping(target = "otBookingId", source = "otBookingId")
    @Mapping(target = "surgeryTypeId", source = "surgeryTypeId")
    @Mapping(target = "surgeryTypeName", source = "surgeryTypeName")
    @Mapping(target = "surgeryLevel", source = "surgeryLevel")
    @Mapping(target = "surgeryPrice", source = "surgeryPrice")
    OtBookingHistoryResponse.SurgeryDetail toSurgeryResponse(PendingForOtSurgeryProjection projection);
}
