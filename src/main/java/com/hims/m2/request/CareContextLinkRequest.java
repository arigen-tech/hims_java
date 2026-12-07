package com.hims.m2.request;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.hims.m2.source.CareContextRef;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class CareContextLinkRequest {

    @NotBlank
    private String abhaAddress;
    private String abhaNumber;
    @NotBlank
    private String patientId;
    @NotBlank
    private String patientName;
    @NotBlank
    private String gender;
    private Integer yearOfBirth;

    @Valid
    @NotEmpty
    private List<Ctx> careContexts;

    @Data
    public static class Ctx {
        /** OPD | LAB | RADIO | OP_PHAR | IP_PHAR | IPD */
        @NotBlank
        private String source;
        /** visit id / dg_orderhd id / rad_orderhd id / prescription_hd id / inpatient id */
        @NotBlank
        private String sourceId;
        @NotBlank
        private String display;

        @JsonIgnore
        public String getReferenceNumber() { return CareContextRef.of(source, sourceId); }
        @JsonIgnore
        public String getHiType() { return CareContextRef.hiTypeOf(source); }
    }
}