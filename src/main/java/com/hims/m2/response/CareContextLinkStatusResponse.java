package com.hims.m2.response;
import lombok.Data;

@Data
public class CareContextLinkStatusResponse {
    private String requestId;
    private String state;
    private String message;
}
