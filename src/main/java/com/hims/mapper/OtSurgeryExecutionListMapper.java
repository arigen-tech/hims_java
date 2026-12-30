package com.hims.mapper;
import com.hims.entity.Patient;
import com.hims.entity.User;
import com.hims.projection.OtSurgeryExecutionListProjection;
import com.hims.response.OtSurgeryExecutionListResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface OtSurgeryExecutionListMapper {
    @Mapping(target = "patientName", expression = "java(patientName(row))")
    @Mapping(target = "surgeonName", expression = "java(surgeonName(row))")
    @Mapping(target = "handoverGivenBy", source = "handoverGivenBy")
    @Mapping(target = "statusCode", expression = "java(row.getStatusCode())")
    @Mapping(target = "statusName", expression = "java(row.getStatusName())")
    OtSurgeryExecutionListResponse toResponse(OtSurgeryExecutionListProjection row);

    default String patientName(OtSurgeryExecutionListProjection row) {
        Patient patient = new Patient();
        patient.setPatientFn(clean(row.getPatientFirstName()));
        patient.setPatientMn(clean(row.getPatientMiddleName()));
        patient.setPatientLn(clean(row.getPatientLastName()));
        return patient.getFullName().trim().replaceAll("\\s+", " ");
    }

    default String surgeonName(OtSurgeryExecutionListProjection row) {
        User surgeon = new User();
        surgeon.setFirstName(clean(row.getSurgeonFirstName()));
        surgeon.setMiddleName(clean(row.getSurgeonMiddleName()));
        surgeon.setLastName(clean(row.getSurgeonLastName()));
        return surgeon.getFullName();
    }

    default String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
