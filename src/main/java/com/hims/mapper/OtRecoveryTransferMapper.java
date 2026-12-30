package com.hims.mapper;
import com.hims.entity.IpTransferRequest;
import com.hims.response.OtRecoveryTransferResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface OtRecoveryTransferMapper {
    @Mapping(target = "inpatientId", source = "transfer.inpatient.inpatientId")
    @Mapping(target = "wardId", source = "transfer.toWard.wardId")
    @Mapping(target = "roomId", source = "transfer.toBed.roomId.roomId")
    @Mapping(target = "bedId", source = "transfer.toBed.bedId")
    @Mapping(target = "otBookingId", source = "bookingId")
    @Mapping(target = "handoverGivenBy", source = "actor")
    OtRecoveryTransferResponse toResponse(IpTransferRequest transfer, Long bookingId, String actor);
}
