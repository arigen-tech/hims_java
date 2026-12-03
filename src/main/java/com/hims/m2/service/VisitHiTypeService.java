package com.hims.m2.service;

public interface VisitHiTypeService {

    boolean hasOpdRecord(Long visitId);

    boolean hasVerifiedLab(Long visitId);

     String primaryType(Long visitId);


}
