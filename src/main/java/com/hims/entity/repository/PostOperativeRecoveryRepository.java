package com.hims.entity.repository;

import com.hims.entity.PostOperativeRecovery;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface PostOperativeRecoveryRepository extends JpaRepository<PostOperativeRecovery, Long> {
    boolean existsByOtSurgeryExecution_OtSurgeryExecutionId(Long executionId);
    Optional<PostOperativeRecovery> findFirstByOtSurgeryExecution_OtSurgeryExecutionIdOrderByPostOperativeRecoveryIdDesc(
            Long executionId);
}
