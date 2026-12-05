package com.hims.m2.mapper;

import com.hims.m2.entity.MasFhirHiType;
import com.hims.m2.projection.PatientAbdmM2RecordProjection;
import com.hims.m2.response.MasFhirHiTypeResponse;
import com.hims.m2.response.PatientAbdmM2RecordResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AbdmM2Mapper {

    public MasFhirHiTypeResponse mapToMasFhirHiTypeResponse(MasFhirHiType masFhirHiType) {
        MasFhirHiTypeResponse response = new MasFhirHiTypeResponse();
        response.setId(masFhirHiType.getHiTypeId());
        response.setHiTypeCode(masFhirHiType.getHiTypeCode());
        response.setHiTypeName(masFhirHiType.getHiTypeName());
        response.setHiTypeDesc(masFhirHiType.getDescription());
        return response;
    }

    public PatientAbdmM2RecordResponse mapToLabRadRecordResponse(
            PatientAbdmM2RecordProjection projection,
            String hiType
    ) {
        PatientAbdmM2RecordResponse response =
                new PatientAbdmM2RecordResponse();

        response.setPatientId(projection.getPatientId());
        response.setVisitId(projection.getVisitId());
        response.setDocumentType(hiType);
        response.setDepartmentName(projection.getDepartmentName());
        response.setVisitDate(projection.getVisitDate());

        response.setReferenceNo(projection.getSourceType() + "-" + projection.getVisitId());

        response.setAbhaLinkedDate(projection.getAbhaLinkedDate());
        response.setAbhaLinkedStatus(projection.getAbhaLinkedStatus());


        return response;
    }

    public PatientAbdmM2RecordResponse mapToPatientOPConsultationRecordResponse(PatientAbdmM2RecordProjection projection,String hiType){
        PatientAbdmM2RecordResponse response=new PatientAbdmM2RecordResponse();
        response.setPatientId(projection.getPatientId());
        response.setVisitId(projection.getVisitId());
        response.setDocumentType(hiType);
        response.setDepartmentName(projection.getDepartmentName());
        response.setVisitDate(projection.getVisitDate());
        response.setReferenceNo("OPD-"+projection.getVisitId());
        response.setAbhaLinkedDate(projection.getAbhaLinkedDate());
        response.setAbhaLinkedStatus(projection.getAbhaLinkedStatus());
        return response;
    }
}
