package com.hims.m2.entity.Repository;

import com.hims.m2.entity.AbdmLinkToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

public interface AbdmLinkTokenRepository extends JpaRepository<AbdmLinkToken, String> {

    Optional<AbdmLinkToken> findByPatientIdAndAbhaAddress(String patientId, String abhaAddress);

    @Transactional
    void deleteByPatientIdAndAbhaAddress(String patientId, String abhaAddress);
}