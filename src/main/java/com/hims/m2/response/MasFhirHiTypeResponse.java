package com.hims.m2.response;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
public class MasFhirHiTypeResponse {

    private Long id;
    private String hiTypeCode;
    private String hiTypeName;
    private String hiTypeDesc;
}
