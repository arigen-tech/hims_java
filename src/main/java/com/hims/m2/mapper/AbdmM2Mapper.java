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
        response.setSourceId(projection.getSourceId());
        response.setDocumentType(hiType);
        response.setSource(projection.getSource());
        response.setDepartmentName(projection.getDepartmentName());
        response.setOrderDate(projection.getOrderDate());
        response.setVisitDate(projection.getVisitDate());

        response.setReferenceNo(projection.getSource() + "-" + projection.getSourceId());

        response.setAbhaLinkedDate(projection.getAbhaLinkedDate());
        response.setAbhaLinkedStatus(projection.getAbhaLinkedStatus());


        return response;
    }

    public PatientAbdmM2RecordResponse mapToPatientOPConsultationRecordResponse(PatientAbdmM2RecordProjection projection,String hiType){
        PatientAbdmM2RecordResponse response=new PatientAbdmM2RecordResponse();
        response.setPatientId(projection.getPatientId());
        response.setSourceId(projection.getSourceId());
        response.setDocumentType(hiType);
        response.setSource(projection.getSource());
        response.setDepartmentName(projection.getDepartmentName());
        response.setOrderDate(projection.getOrderDate());
        response.setVisitDate(projection.getVisitDate());
        response.setReferenceNo(projection.getSource()+"-"+projection.getSourceId());
        response.setAbhaLinkedDate(projection.getAbhaLinkedDate());
        response.setAbhaLinkedStatus(projection.getAbhaLinkedStatus());
        return response;
    }

    public PatientAbdmM2RecordResponse mapToPrescriptionRecordResponse(PatientAbdmM2RecordProjection projection, String hiType) {
        PatientAbdmM2RecordResponse response=new PatientAbdmM2RecordResponse();
        response.setPatientId(projection.getPatientId());
        response.setSourceId(projection.getSourceId());
        response.setDocumentType(hiType);
        response.setSource(projection.getSource());
        response.setDepartmentName(projection.getDepartmentName());
        response.setOrderDate(projection.getOrderDate());
        response.setVisitDate(projection.getVisitDate());
        response.setReferenceNo(response.getSource()+"-"+projection.getSourceId());
        response.setAbhaLinkedDate(projection.getAbhaLinkedDate());
        response.setAbhaLinkedStatus(projection.getAbhaLinkedStatus());
        return response;
    }

    public PatientAbdmM2RecordResponse mapToIPDischargeRecordResponse(PatientAbdmM2RecordProjection projection, String hiType) {

        PatientAbdmM2RecordResponse response=new PatientAbdmM2RecordResponse();
        response.setPatientId(projection.getPatientId());
        response.setSourceId(projection.getSourceId());
        response.setDocumentType(hiType);
        response.setSource(projection.getSource());
        response.setDepartmentName(projection.getDepartmentName());
        response.setOrderDate(projection.getOrderDate());
        response.setVisitDate(projection.getVisitDate());
        response.setReferenceNo(response.getSource()+"-"+projection.getSourceId());
        response.setAbhaLinkedDate(projection.getAbhaLinkedDate());
        response.setAbhaLinkedStatus(projection.getAbhaLinkedStatus());
        return response;
    }
}
