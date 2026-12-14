package com.hims.m2.entity.Repository;

import com.hims.entity.Patient;
import com.hims.m2.projection.PatientAbdmM2RecordProjection;
import com.hims.projection.PatientAbdmM2RecordCountProjection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AbdmPatientM2Repository extends JpaRepository<Patient, Long> {

    @Query(value = """
    SELECT
        p.patient_id AS "patientId",
        opd.opd_patient_details_id AS "sourceId",
        md.department_name AS "departmentName",
        CAST(opd.opd_date AS DATE) AS "orderDate",
        CAST(v.visit_date AS DATE) AS "visitDate",
        opd.abha_linked AS "abhaLinkedStatus",
        CAST(opd.abha_linked_at AS DATE) AS "abhaLinkedDate",
        'OPD' AS "source"

    FROM opd_patient_details opd

    INNER JOIN patient p
        ON p.patient_id = opd.patient_id

    INNER JOIN visit v
        ON v.visit_id = opd.visit_id

    LEFT JOIN mas_department md
        ON md.department_id = v.department_id

    WHERE p.patient_id = :patientId

    AND (
        :abhaLinkedStatus IS NULL
        OR :abhaLinkedStatus = ''
        OR LOWER(opd.abha_linked) = LOWER(:abhaLinkedStatus)
    )

    ORDER BY  opd.abha_linked ASC , opd.opd_date DESC

    """,
            countQuery = """
    SELECT COUNT(*)
    FROM opd_patient_details opd

    INNER JOIN patient p
        ON p.patient_id = opd.patient_id

    INNER JOIN visit v
        ON v.visit_id = opd.visit_id

    WHERE p.patient_id = :patientId

    AND (
        :abhaLinkedStatus IS NULL
        OR :abhaLinkedStatus = ''
        OR LOWER(opd.abha_linked) = LOWER(:abhaLinkedStatus)
    )
    """,
            nativeQuery = true)
    Page<PatientAbdmM2RecordProjection> getOPConsultationPatientRecordsForAbdmM2WrtPatient(
            @Param("patientId") Long patientId,
            @Param("abhaLinkedStatus") String abhaLinkedStatus,
            Pageable pageable
    );

    @Query(
            value = """
        SELECT *
        FROM (
            -- LAB RECORDS
            SELECT
                p.patient_id AS "patientId",
                doh.orderhd_id AS "sourceId",
                md.department_name AS "departmentName",
                CAST(doh.order_date AS DATE) AS "orderDate",
                CAST(v.visit_date AS DATE) AS "visitDate",
                doh.abha_linked AS "abhaLinkedStatus",
                CAST(doh.abha_linked_at AS DATE) AS "abhaLinkedDate",
                'LAB' AS "source"

            FROM dg_orderhd doh

            LEFT JOIN visit v
                ON v.visit_id = doh.visit_id

            INNER JOIN patient p
                ON p.patient_id = doh.patient_id

            LEFT JOIN mas_department md
                ON md.department_id = doh.department_id

            WHERE p.patient_id = :patientId
                AND UPPER(doh.result_validation_status) = 'Y'
                AND (
                    :abhaLinkedStatus IS NULL
                    OR :abhaLinkedStatus = ''
                    OR UPPER(doh.abha_linked) = UPPER(:abhaLinkedStatus)
                )

            UNION ALL

            -- RADIOLOGY RECORDS
            SELECT
                p.patient_id AS "patientId",
                roh.rad_orderhd_id AS "sourceId",
                md.department_name AS "departmentName",
                CAST(roh.order_date AS DATE) AS "orderDate",
                CAST(v.visit_date AS DATE) AS "visitDate",
                roh.abha_linked AS "abhaLinkedStatus",
                CAST(roh.abha_linked_at AS DATE) AS "abhaLinkedDate",
                'RADIO' AS "source"

            FROM rad_orderhd roh
            
            LEFT JOIN visit v
                ON v.visit_id = roh.visit_id

            INNER JOIN patient p
                ON p.patient_id = roh.patient_id

            LEFT JOIN mas_department md
                ON md.department_id = roh.department_id

            WHERE p.patient_id = :patientId
                AND UPPER(roh.report_status) = 'Y'
                AND (
                    :abhaLinkedStatus IS NULL
                    OR :abhaLinkedStatus = ''
                    OR UPPER(roh.abha_linked) = UPPER(:abhaLinkedStatus)
                )

        ) AS combined_records

        ORDER BY "abhaLinkedStatus" ASC,"orderDate" DESC, "sourceId" DESC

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
                AND UPPER(doh.result_validation_status) = 'Y'
                AND (
                    :abhaLinkedStatus IS NULL
                    OR :abhaLinkedStatus = ''
                    OR UPPER(doh.abha_linked) = UPPER(:abhaLinkedStatus)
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
                AND UPPER(roh.report_status) = 'Y'
                AND (
                    :abhaLinkedStatus IS NULL
                    OR :abhaLinkedStatus = ''
                    OR UPPER(roh.abha_linked) = UPPER(:abhaLinkedStatus)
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



    @Query(
            value = """
        SELECT *
        FROM (

            -- ==========================================
            -- OPD PHARMACY RECORDS
            -- ==========================================
            SELECT
                p.patient_id AS "patientId",
                pph.prescription_hd_id AS "sourceId",
                md.department_name AS "departmentName",
                CAST(pph.prescription_date AS DATE) AS "orderDate",
                CAST(v.visit_date AS DATE) AS "visitDate",
                pph.abha_linked AS "abhaLinkedStatus",
                CAST(pph.abha_linked_at AS DATE) AS "abhaLinkedDate",
                'OP_PHAR' AS "source"

            FROM patient_prescription_hd pph

            INNER JOIN patient p
                ON p.patient_id = pph.patient_id

            LEFT JOIN visit v
                ON v.visit_id = pph.visit_id

            LEFT JOIN mas_department md
                ON md.department_id = pph.department_id

            WHERE p.patient_id = :patientId
                AND UPPER(pph.status) = 'Y'
                AND (
                    :abhaLinkedStatus IS NULL
                    OR :abhaLinkedStatus = ''
                    OR UPPER(pph.abha_linked) = UPPER(:abhaLinkedStatus)
                )

            UNION ALL

           
-- ==========================================
-- IPD PHARMACY RECORDS
-- ==========================================
SELECT DISTINCT
    p.patient_id AS "patientId",
    ip.inpatient_id AS "sourceId",
    md.department_name AS "departmentName",
    CAST(ip.admission_date AS DATE) AS "orderDate",
    CAST(v.visit_date AS DATE) AS "visitDate",
    ip.abha_linked AS "abhaLinkedStatus",
    CAST(ip.abha_linked_at AS DATE) AS "abhaLinkedDate",
    'IP_PHAR' AS "source"

FROM inpatient ip

INNER JOIN patient p
    ON p.patient_id = ip.patient

LEFT JOIN visit v
    ON v.visit_id = ip.visit_id

LEFT JOIN mas_ward mw
    ON mw.ward_id = ip.admitting_ward_id

LEFT JOIN mas_department md
    ON md.department_id = mw.department_id

INNER JOIN mas_admission_status mas
    ON mas.admission_status_id = ip.admission_status

WHERE p.patient_id = :patientId

    -- At least one prescription must have an issue record
    AND EXISTS (
        SELECT 1
        FROM ip_medicine_prescription imp
        INNER JOIN ip_medicine_issue imi
            ON imi.prescription_id = imp.prescription_id
        WHERE imp.inpatient_id = ip.inpatient_id
    )

    -- Only discharged admissions
    AND mas.status_code IN (
        'DISCHARGED_HOME',
        'DISCHARGED_OTHER'
    )

    -- IPD ABHA filtering
    AND (
        :abhaLinkedStatus IS NULL
        OR :abhaLinkedStatus = ''
        OR UPPER(ip.abha_linked) = UPPER(:abhaLinkedStatus)
    )

        ) AS combined_records

        ORDER BY
            "abhaLinkedStatus" ASC NULLS LAST,
            "orderDate" DESC,
            "sourceId" DESC
        """,

            countQuery = """
        SELECT COUNT(*)
        FROM (

            -- ==========================================
            -- OPD PHARMACY COUNT
            -- ==========================================
            SELECT
                pph.prescription_hd_id

            FROM patient_prescription_hd pph

            INNER JOIN patient p
                ON p.patient_id = pph.patient_id

            WHERE p.patient_id = :patientId
                AND UPPER(pph.status) = 'Y'
                AND (
                    :abhaLinkedStatus IS NULL
                    OR :abhaLinkedStatus = ''
                    OR UPPER(pph.abha_linked) = UPPER(:abhaLinkedStatus)
                )

            UNION ALL

           
                 -- ==========================================
                 -- IPD PHARMACY COUNT
                 -- ==========================================
                 SELECT
                     ip.inpatient_id
                 
                 FROM inpatient ip
                 
                 INNER JOIN patient p
                     ON p.patient_id = ip.patient
                 
                 INNER JOIN mas_admission_status mas
                     ON mas.admission_status_id = ip.admission_status
                 
                 WHERE p.patient_id = :patientId
                 
                     AND EXISTS (
                         SELECT 1
                         FROM ip_medicine_prescription imp
                         INNER JOIN ip_medicine_issue imi
                             ON imi.prescription_id = imp.prescription_id
                         WHERE imp.inpatient_id = ip.inpatient_id
                     )
                 
                     AND mas.status_code IN (
                         'DISCHARGED_HOME',
                         'DISCHARGED_OTHER'
                     )
                     
                 
                     AND (
                         :abhaLinkedStatus IS NULL
                         OR :abhaLinkedStatus = ''
                         OR UPPER(ip.abha_linked) = UPPER(:abhaLinkedStatus)
                     )
                 

        ) AS combined_count
        """,

            nativeQuery = true
    )
    Page<PatientAbdmM2RecordProjection> getPharmacyPatientRecordsForAbdmM2(
            @Param("patientId") Long patientId,
            @Param("abhaLinkedStatus") String abhaLinkedStatus,
            Pageable pageable
    );


    @Query(value = """
    SELECT
        COUNT(*) AS "totalRecords",
        COUNT(*) FILTER (
            WHERE LOWER(COALESCE(opd.abha_linked, '')) = 'y'
        ) AS "linkedCount",
        COUNT(*) FILTER (
            WHERE LOWER(COALESCE(opd.abha_linked, '')) = 'n'
        ) AS "notLinkedCount"
    FROM opd_patient_details opd
    INNER JOIN patient p
        ON p.patient_id = opd.patient_id
    INNER JOIN visit v
        ON v.visit_id = opd.visit_id
    WHERE p.patient_id = :patientId
    """, nativeQuery = true)
    PatientAbdmM2RecordCountProjection countOPDRecords(
            @Param("patientId") Long patientId
    );

    @Query(value = """
    SELECT
        COUNT(*) AS "totalRecords",
        COUNT(*) FILTER (
            WHERE LOWER(COALESCE(records.abha_linked, '')) = 'y'
        ) AS "linkedCount",
        COUNT(*) FILTER (
            WHERE LOWER(COALESCE(records.abha_linked, '')) = 'n'
        ) AS "notLinkedCount"
    FROM (
        SELECT doh.abha_linked
        FROM dg_orderhd doh
        INNER JOIN patient p
            ON p.patient_id = doh.patient_id
        WHERE p.patient_id = :patientId
          AND UPPER(doh.result_validation_status) = 'Y'

        UNION ALL

        SELECT roh.abha_linked
        FROM rad_orderhd roh
        INNER JOIN patient p
            ON p.patient_id = roh.patient_id
        WHERE p.patient_id = :patientId
          AND UPPER(roh.report_status) = 'Y'
    ) records
    """, nativeQuery = true)
    PatientAbdmM2RecordCountProjection countLabAndRadRecords(
            @Param("patientId") Long patientId
    );


    @Query(value = """
    SELECT
        COUNT(*) AS "totalRecords",
        COUNT(*) FILTER (
            WHERE LOWER(COALESCE(records.abha_linked, '')) = 'y'
        ) AS "linkedCount",
        COUNT(*) FILTER (
            WHERE LOWER(COALESCE(records.abha_linked, '')) = 'n'
        ) AS "notLinkedCount"
    FROM (
        -- OPD PHARMACY
        SELECT
            pph.abha_linked
        FROM patient_prescription_hd pph
        INNER JOIN patient p
            ON p.patient_id = pph.patient_id
        WHERE p.patient_id = :patientId
          AND UPPER(pph.status) = 'Y'

        UNION ALL

        -- IPD PHARMACY
        SELECT
            ip.abha_linked
        FROM inpatient ip
        INNER JOIN patient p
            ON p.patient_id = ip.patient

        INNER JOIN mas_admission_status mas
            ON mas.admission_status_id = ip.admission_status

        WHERE p.patient_id = :patientId

          -- Only discharged admissions
          AND mas.status_code IN (
              'DISCHARGED_HOME',
              'DISCHARGED_OTHER'
          )

          -- At least one prescription must have an issue record
          AND EXISTS (
              SELECT 1
              FROM ip_medicine_prescription imp
              INNER JOIN ip_medicine_issue imi
                  ON imi.prescription_id = imp.prescription_id
              WHERE imp.inpatient_id = ip.inpatient_id
          )

    ) records
    """, nativeQuery = true)
    PatientAbdmM2RecordCountProjection countPharmacyRecords(
            @Param("patientId") Long patientId
    );





    @Query(
            value = """
            SELECT
                p.patient_id AS "patientId",
                ds.discharge_id AS "sourceId",
                md.department_name AS "departmentName",
                CAST(ds.discharge_date AS DATE) AS "orderDate",
                CAST(v.visit_date AS DATE) AS "visitDate",
                ds.abha_linked AS "abhaLinkedStatus",
                CAST(ds.abha_linked_at AS DATE) AS "abhaLinkedDate",
                'IP_DIS' AS "source"

            FROM ip_discharge_summary ds

            INNER JOIN inpatient ip
                ON ip.inpatient_id = ds.inpatient_id

            INNER JOIN patient p
                ON p.patient_id = ip.patient

            LEFT JOIN visit v
                ON v.visit_id = ip.visit_id

            LEFT JOIN mas_ward mw
                ON mw.ward_id = ip.admitting_ward_id

            LEFT JOIN mas_department md
                ON md.department_id = mw.department_id

            WHERE p.patient_id = :patientId

              AND UPPER(ds.status) = 'S'

              AND (
                  :abhaLinkedStatus IS NULL
                  OR :abhaLinkedStatus = ''
                  OR UPPER(ds.abha_linked) = UPPER(:abhaLinkedStatus)
              )

            ORDER BY
                ds.abha_linked ASC,
                ds.discharge_date DESC,
                ds.discharge_id DESC
            """,

            countQuery = """
            SELECT COUNT(*)

            FROM ip_discharge_summary ds

            INNER JOIN inpatient ip
                ON ip.inpatient_id = ds.inpatient_id

            INNER JOIN patient p
                ON p.patient_id = ip.patient

            WHERE p.patient_id = :patientId

              AND UPPER(ds.status) = 'S'

              AND (
                  :abhaLinkedStatus IS NULL
                  OR :abhaLinkedStatus = ''
                  OR UPPER(ds.abha_linked) = UPPER(:abhaLinkedStatus)
              )
            """,

            nativeQuery = true
    )
    Page<PatientAbdmM2RecordProjection> getIPDischargePatientRecordsForAbdmM2(
            @Param("patientId") Long patientId,
            @Param("abhaLinkedStatus") String abhaLinkedStatus,
            Pageable pageable
    );


    @Query(value = """
    SELECT
        COUNT(*) AS "totalRecords",

        COUNT(*) FILTER (
            WHERE UPPER(COALESCE(ds.abha_linked, '')) = 'Y'
        ) AS "linkedCount",

        COUNT(*) FILTER (
            WHERE UPPER(COALESCE(ds.abha_linked, '')) = 'N'
        ) AS "notLinkedCount"

    FROM ip_discharge_summary ds

    INNER JOIN inpatient ip
        ON ip.inpatient_id = ds.inpatient_id

    INNER JOIN patient p
        ON p.patient_id = ip.patient

    WHERE p.patient_id = :patientId
      AND UPPER(ds.status) = 'S'
    """, nativeQuery = true)
    PatientAbdmM2RecordCountProjection countIPDischargeRecords(
            @Param("patientId") Long patientId
    );


}