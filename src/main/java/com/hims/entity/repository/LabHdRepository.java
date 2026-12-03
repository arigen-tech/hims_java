package com.hims.entity.repository;

import com.hims.entity.DgOrderHd;
import com.hims.entity.Inpatient;
import com.hims.entity.Visit;
import com.hims.m2.projection.PatientAbdmM2RecordProjection;
import com.hims.response.PendingSampleHeaderResponse;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface LabHdRepository extends JpaRepository<DgOrderHd,Long> {
    @Query(value = "SELECT MAX(CAST(SUBSTRING(order_no FROM '[0-9]+$') AS INTEGER)) FROM dg_orderhd WHERE order_no ~ '^ord-[0-9]+$'", nativeQuery = true)
    Integer findMaxOrderNo();
    Optional<DgOrderHd> findTopByOrderByIdDesc();

    List<DgOrderHd> findByPaymentStatusIn(List<String> paymentStatuses);

    List<DgOrderHd> findByPaymentStatusInAndOrderStatusIn(List<String> paymentStatuses, List<String> orderStatusFilter);


    List<DgOrderHd> findAllByVisitId(Visit visit);



//    @Query("SELECT h FROM DgOrderHd h " +
//            "WHERE h.paymentStatus IN :paymentStatuses " +
//            "AND h.orderStatus IN :orderStatusFilter " +
//            "AND h.appointmentDate BETWEEN :startDate AND :endDate")
//    List<DgOrderHd> findPendingOrdersByDateRange(
//            List<String> paymentStatuses,
//            List<String> orderStatusFilter,
//            LocalDate startDate,
//            LocalDate endDate
//    );

    @Query("SELECT h FROM DgOrderHd h " +
            "WHERE h.paymentStatus IN :paymentStatuses " +
            "AND h.orderStatus IN :orderStatusFilter " +
            "AND h.appointmentDate BETWEEN :startDate AND :endDate " +
            "ORDER BY h.lastChgDate DESC, h.lastChgTime DESC")
    List<DgOrderHd> findPendingOrdersByDateRange(
            List<String> paymentStatuses,
            List<String> orderStatusFilter,
            LocalDate startDate,
            LocalDate endDate
    );

    List<DgOrderHd> findById(DgOrderHd dgOrderHd);

    DgOrderHd findByVisitId(Visit visitId);

    Optional<DgOrderHd> findByPatientId_Id(Long patientId);


    List<DgOrderHd> findByPaymentStatusInAndSource(List<String> paymentStatuses, String source);



    @Transactional
    @Modifying
    @Query("UPDATE DgOrderHd h SET h.orderStatus = :status WHERE h.id = :id")
    void updateOrderStatus(Long id, String status);


//    @Query("SELECT h FROM DgOrderHd h WHERE h.patientId.patientId = :patientId AND h.visitId.visitId = :visitId")
//    DgOrderHd findByPatientIdAndVisitId(Long patientId, Long visitId);

//    @Query("SELECT h FROM DgOrderHd h " +
//            "WHERE h.patientId.id = :patientId  AND h.visitId.id = :visitId")
//    DgOrderHd findByPatientIdAndVisitId(Long patientId, Long visitId);




    DgOrderHd findByPatientId_IdAndVisitId_Id(Long patientId, Long visitId);

    DgOrderHd findByPatientId_IdAndInpatientId_InpatientId(Long patientId, Long inpatientId);

    List<DgOrderHd> findByPatientId_IdAndHospitalId(Long patientId, Long hospitalId);
    @Query(value = """
    SELECT d.orderHd_id
    FROM dg_orderhd d
    WHERE d.patient_id = :patientId
      AND d.hospital_id = :hospitalId
    """, nativeQuery = true)
    List<Long> findByDgOrderHdIdByPatient(@Param("patientId") Long patientId,
                                                   @Param("hospitalId") Long hospitalId);

    @Query("""
SELECT new com.hims.response.PendingSampleHeaderResponse(
    h.orderDate,
    CONCAT(
        COALESCE(p.patientFn, ''), ' ',
        COALESCE(p.patientMn, ''), ' ',
        COALESCE(p.patientLn, '')
    ),
    rel.relationName,
    p.patientAge,
    g.genderName,
    p.patientMobileNumber,
    d.departmentName,
    CONCAT(
        COALESCE(doc.firstName, ''), ' ',
        COALESCE(doc.middleName, ''), ' ',
        COALESCE(doc.lastName, '')
    ),
    h.orderStatus,
    CAST(h.id AS long),
    v.id,
    ip.inpatientId
)
FROM DgOrderHd h
LEFT JOIN h.patientId p
LEFT JOIN p.patientRelation rel
LEFT JOIN p.patientGender g
LEFT JOIN h.visitId v
LEFT JOIN h.inpatientId ip
LEFT JOIN MasDepartment d ON  d.id=h.departmentId
LEFT JOIN v.doctor doc
WHERE h.hospitalId = :hospitalId

AND (
    :patientName IS NULL OR
    LOWER(CONCAT(
        COALESCE(p.patientFn, ''), ' ',
        COALESCE(p.patientMn, ''), ' ',
        COALESCE(p.patientLn, '')
    )) LIKE :patientName
)

AND (
    :patientMobileNumber IS NULL OR p.patientMobileNumber = :patientMobileNumber
)

AND (
    (:patientName IS NOT NULL OR :patientMobileNumber IS NOT NULL)
    OR (h.appointmentDate BETWEEN :startDate AND :endDate)
)

AND LOWER(h.paymentStatus) IN :paymentStatuses
AND LOWER(h.orderStatus) IN :orderStatuses
""")
    Page<PendingSampleHeaderResponse> findPendingSamples(
            Long hospitalId,
            String patientName,
            String patientMobileNumber,
            LocalDate startDate,
            LocalDate endDate,
            List<String> paymentStatuses,
            List<String> orderStatuses,
            Pageable pageable
    );




    List<DgOrderHd> findAllByVisitId_Id(Long visitId);

    @Query(
            value = """
        SELECT *
        FROM (
            -- LAB RECORDS
            SELECT
                p.patient_id AS "patientId",
                v.visit_id AS "visitId",
                md.department_name AS "departmentName",
                CAST(v.visit_date AS DATE) AS "visitDate",
                v.abha_linked AS "abhaLinkedStatus",
                CAST(v.abha_linked_at AS DATE) AS "abhaLinkedDate",
                'LAB' AS "sourceType"

            FROM dg_orderhd doh

            INNER JOIN visit v
                ON v.visit_id = doh.visit_id

            INNER JOIN patient p
                ON p.patient_id = doh.patient_id

            LEFT JOIN mas_department md
                ON md.department_id = doh.department_id

            WHERE p.patient_id = :patientId
                AND UPPER(v.visit_status) = 'Y'
                AND UPPER(doh.source) = 'LAB SOURCE'
                AND UPPER(doh.result_validation_status) = 'Y'
                AND (
                    :abhaLinkedStatus IS NULL
                    OR :abhaLinkedStatus = ''
                    OR UPPER(v.abha_linked) = UPPER(:abhaLinkedStatus)
                )

            UNION ALL

            -- RADIOLOGY RECORDS
            SELECT
                p.patient_id AS "patientId",
                v.visit_id AS "visitId",
                md.department_name AS "departmentName",
                CAST(v.visit_date AS DATE) AS "visitDate",
                v.abha_linked AS "abhaLinkedStatus",
                CAST(v.abha_linked_at AS DATE) AS "abhaLinkedDate",
                'RAD' AS "sourceType"

            FROM rad_orderhd roh
            
            INNER JOIN visit v
                ON v.visit_id = roh.visit_id

            INNER JOIN patient p
                ON p.patient_id = roh.patient_id

            LEFT JOIN mas_department md
                ON md.department_id = roh.department_id

            WHERE p.patient_id = :patientId
                AND UPPER(v.visit_status) = 'Y'
                AND UPPER(roh.source) = 'RADIO'
                AND UPPER(roh.report_status) = 'Y'
                AND (
                    :abhaLinkedStatus IS NULL
                    OR :abhaLinkedStatus = ''
                    OR UPPER(v.abha_linked) = UPPER(:abhaLinkedStatus)
                )

        ) AS combined_records

        ORDER BY "abhaLinkedStatus" ASC,"visitDate" DESC, "visitId" DESC

        """,

            countQuery = """
        SELECT COUNT(*)
        FROM (
            -- LAB RECORDS
            SELECT doh.orderhd_id

            FROM dg_orderhd doh

            INNER JOIN visit v
                ON v.visit_id = doh.visit_id

            INNER JOIN patient p
                ON p.patient_id = doh.patient_id

            WHERE p.patient_id = :patientId
                AND UPPER(v.visit_status) = 'Y'
                AND UPPER(doh.source) = 'LAB SOURCE'
                AND UPPER(doh.result_validation_status) = 'Y'
                AND (
                    :abhaLinkedStatus IS NULL
                    OR :abhaLinkedStatus = ''
                    OR UPPER(v.abha_linked) = UPPER(:abhaLinkedStatus)
                )

            UNION ALL

            -- RADIOLOGY RECORDS
            SELECT roh.rad_orderhd_id

            FROM rad_orderhd roh

            INNER JOIN visit v
                ON v.visit_id = roh.visit_id

            INNER JOIN patient p
                ON p.patient_id = roh.patient_id

            WHERE p.patient_id = :patientId
                AND UPPER(v.visit_status) = 'Y'
                AND UPPER(roh.source) = 'RADIO'
                AND UPPER(roh.report_status) = 'Y'
                AND (
                    :abhaLinkedStatus IS NULL
                    OR :abhaLinkedStatus = ''
                    OR UPPER(v.abha_linked) = UPPER(:abhaLinkedStatus)
                )

        ) AS combined_count
        """,

            nativeQuery = true
    )
    Page<PatientAbdmM2RecordProjection> getLabAndRadPatientRecordsForAbdmM2(
            @Param("patientId") Long patientId,
            @Param("abhaLinkedStatus") String abhaLinkedStatus,
            Pageable pageable
    );
}
