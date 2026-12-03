package com.hims.m2.entity.Repository;


import com.hims.m2.entity.MasFhirHiType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface MasFhirHiTypeRepository extends JpaRepository<MasFhirHiType, Long> {

    boolean existsByHiTypeCode(String hiTypeCode);

    List<MasFhirHiType> findAllByOrderByUpdatedDateDesc();

    List<MasFhirHiType> findByStatusIgnoreCaseOrderByHiTypeNameAsc(String status);
}
