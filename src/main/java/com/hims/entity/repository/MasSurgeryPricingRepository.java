package com.hims.entity.repository;

import com.hims.entity.MasSurgeryPricing;
import com.hims.projection.MasSurgeryPricingProjection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.time.LocalDate;
import java.util.List;

@Repository
public interface MasSurgeryPricingRepository extends JpaRepository<MasSurgeryPricing, Long> {

    @Query(value = """
            SELECT DISTINCT ON (p.surgery_id) p.*
            FROM mas_surgery_pricing p
            WHERE p.surgery_id IN (:surgeryIds)
              AND UPPER(p.status) = 'Y'
              AND (p.effective_from IS NULL OR p.effective_from <= :pricingDate)
              AND (p.effective_to IS NULL OR p.effective_to >= :pricingDate)
            ORDER BY p.surgery_id, p.effective_from DESC NULLS LAST, p.surgery_pricing_id DESC
            """, nativeQuery = true)
    List<MasSurgeryPricing> findLatestApplicablePricesBySurgeryIds(
            @Param("surgeryIds") List<Long> surgeryIds, @Param("pricingDate") LocalDate pricingDate);

    @Query("""
            SELECT p FROM MasSurgeryPricing p
            WHERE p.surgery.surgeryId = :surgeryId
              AND UPPER(p.status) = 'Y'
              AND (p.effectiveFrom IS NULL OR p.effectiveFrom <= :pricingDate)
              AND (p.effectiveTo IS NULL OR p.effectiveTo >= :pricingDate)
            ORDER BY p.effectiveFrom DESC NULLS LAST, p.surgeryPricingId DESC
            """)
    List<MasSurgeryPricing> findApplicablePrices(@Param("surgeryId") Long surgeryId,
            @Param("pricingDate") LocalDate pricingDate,
            Pageable pageable);

    @Query("""
SELECT
    p.surgeryPricingId AS surgeryPricingId,
    s.surgeryId AS surgeryId,
    s.surgeryName AS surgeryName,
    p.amount AS amount,
    p.effectiveFrom AS effectiveFrom,
    p.effectiveTo AS effectiveTo,
    p.remarks AS remarks,
    p.status AS status,
    bt.billingTypeId AS billingTypeId,
    bt.billingTypeName AS billingTypeName
FROM MasSurgeryPricing p
LEFT JOIN p.surgery s
LEFT JOIN p.billingType bt
WHERE (:billingTypeId IS NULL OR bt.billingTypeId = :billingTypeId)
AND (:surgeryName IS NULL OR LOWER(s.surgeryName) LIKE :surgeryName)
""")
    Page<MasSurgeryPricingProjection> getAllMasSurgeryPricing(
            @Param("billingTypeId") Long billingTypeId,
            @Param("surgeryName") String surgeryName,
            Pageable pageable
    );
}
