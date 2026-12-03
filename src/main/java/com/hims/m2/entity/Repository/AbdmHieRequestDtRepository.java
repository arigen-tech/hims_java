package com.hims.m2.entity.Repository;

import com.hims.m2.entity.AbdmHieRequestDt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AbdmHieRequestDtRepository extends JpaRepository<AbdmHieRequestDt, Long> {
    List<AbdmHieRequestDt> findByTransactionId(String transactionId);
}