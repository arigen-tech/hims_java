package com.hims.entity.repository;

import com.hims.entity.OtBookingRequestDt;
import com.hims.entity.OtBookingRequestHd;
import com.hims.projection.InpatientOtBookingProjection;
import com.hims.projection.PendingForOtSurgeryProjection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface OtBookingRequestDtRepository extends JpaRepository<OtBookingRequestDt, Long> {

    String INPATIENT_BOOKING_SURGERIES = """
        FROM ot_booking ob
        JOIN mas_ot_booking_status bs ON bs.booking_status_id = ob.booking_status_id
        JOIN ot_booking_request_hd h ON h.ot_booking_request_id = ob.ot_booking_request_id
        JOIN ot_booking_request_dt d ON d.ot_booking_request_id = h.ot_booking_request_id
        LEFT JOIN mas_surgery s ON s.surgery_id = d.surgery_id
        LEFT JOIN mas_operation_theatre ot ON ot.ot_id = ob.ot_id
        LEFT JOIN users surgeon ON surgeon.user_id = h.primary_surgeon_id
        WHERE h.admission_id = :inpatientId
          AND UPPER(bs.status_code) NOT IN ('REJECTED', 'CANCELLED', 'PATIENT_TRANSFERRED')
        """;

    @Query(value = """
        SELECT ob.ot_booking_id AS "otBookingId",
               ob.booking_no as "otBookingNo",
               d.surgery_id AS "surgeryId",
               s.surgery_name AS "surgeryName",
               ob.scheduled_date AS "surgeryDate",
               ob.ot_id AS "otId",
               bs.booking_status_id as "bookingStatusId",
               bs.status_name as "statusName",
               ot.ot_name AS "otName",
               h.priority AS priority,
               h.primary_surgeon_id AS "surgeonId",
               NULLIF(CONCAT_WS(' ', NULLIF(TRIM(surgeon.first_name), ''),
                                 NULLIF(TRIM(surgeon.middle_name), ''),
                                 NULLIF(TRIM(surgeon.last_name), '')), '') AS "surgeonName",
               h.admission_id AS "inpatientId"
        """ + INPATIENT_BOOKING_SURGERIES + """
        ORDER BY ob.booked_date DESC, ob.ot_booking_id DESC, d.sequence_no, d.ot_booking_request_dt_id
        """,
        countQuery = "SELECT COUNT(*) " + INPATIENT_BOOKING_SURGERIES,
        nativeQuery = true)
    Page<InpatientOtBookingProjection> findInpatientBookingSurgeries(
            @Param("inpatientId") Long inpatientId, Pageable pageable);

    @Query(value = """
        SELECT dt.*
        FROM ot_booking_request_dt dt
        WHERE dt.ot_booking_request_id = :otBookingRequestId
        ORDER BY dt.sequence_no, dt.ot_booking_request_dt_id
        """,  nativeQuery = true)
    List<OtBookingRequestDt> findByOtBookingRequest_OtBookingRequestId(
            @Param("otBookingRequestId") Long otBookingRequestId);

    List<OtBookingRequestDt> findByOtBookingRequest(
            OtBookingRequestHd otBookingRequest
    );

    @Query(value = """
        SELECT
            d.ot_booking_request_dt_id AS otBookingDtId,
            d.ot_booking_request_id AS otBookingRequestId,
            d.surgery_id AS surgeryId,
            s.surgery_name AS surgeryName,
            COALESCE(d.surgery_type_id, s.surgery_type_id) AS "surgeryTypeId",
            st.surgery_type_name AS "surgeryTypeName",
            s.surgery_level AS "surgeryLevel",
            s.is_anesthesia_required AS anesthesiaRequired,
            pricing.amount AS "surgeryPrice"

        FROM ot_booking_request_dt d

        LEFT JOIN mas_surgery s
            ON s.surgery_id = d.surgery_id
        LEFT JOIN mas_surgery_type st
            ON st.surgery_type_id = COALESCE(d.surgery_type_id, s.surgery_type_id)

        LEFT JOIN LATERAL (
            SELECT sp.amount
            FROM public.mas_surgery_pricing sp
            WHERE sp.surgery_id = d.surgery_id
              AND UPPER(sp.status) = 'Y'
              AND (sp.effective_from IS NULL OR sp.effective_from <= CURRENT_DATE)
              AND (sp.effective_to IS NULL OR sp.effective_to >= CURRENT_DATE)
            ORDER BY sp.effective_from DESC NULLS LAST, sp.surgery_pricing_id DESC
            LIMIT 1
        ) pricing ON TRUE
        WHERE d.ot_booking_request_id IN (:requestIds)
         ORDER BY d.sequence_no
        """,
            nativeQuery = true)
    List<PendingForOtSurgeryProjection> findSurgeriesByRequestIds(
            @Param("requestIds") List<Long> requestIds
    );

    @Query(value = """
        SELECT d.ot_booking_request_dt_id AS otBookingDtId,
               d.ot_booking_request_id AS otBookingRequestId,
               current_booking.ot_booking_id AS otBookingId,
               d.surgery_id AS surgeryId,
               s.surgery_name AS surgeryName,
               COALESCE(d.surgery_type_id, s.surgery_type_id) AS "surgeryTypeId",
               st.surgery_type_name AS "surgeryTypeName",
               s.surgery_level AS "surgeryLevel",
               s.is_anesthesia_required AS anesthesiaRequired,
               pricing.amount AS "surgeryPrice"
        FROM public.ot_booking_request_hd h
        JOIN public.ot_booking_request_dt d
          ON d.ot_booking_request_id = h.ot_booking_request_id
        LEFT JOIN public.mas_surgery s ON s.surgery_id = d.surgery_id
        LEFT JOIN public.mas_surgery_type st
          ON st.surgery_type_id = COALESCE(d.surgery_type_id, s.surgery_type_id)
        LEFT JOIN LATERAL (
            SELECT sp.amount
            FROM public.mas_surgery_pricing sp
            WHERE sp.surgery_id = d.surgery_id
              AND UPPER(sp.status) = 'Y'
              AND (sp.effective_from IS NULL OR sp.effective_from <= CURRENT_DATE)
              AND (sp.effective_to IS NULL OR sp.effective_to >= CURRENT_DATE)
            ORDER BY sp.effective_from DESC NULLS LAST, sp.surgery_pricing_id DESC
            LIMIT 1
        ) pricing ON TRUE
        LEFT JOIN LATERAL (
            SELECT ob.ot_booking_id, ob.booking_status_id
            FROM public.ot_booking ob
            WHERE ob.ot_booking_request_id = h.ot_booking_request_id
              AND UPPER(COALESCE(ob.status, 'Y')) = 'Y'
            ORDER BY ob.ot_booking_id DESC
            LIMIT 1
        ) current_booking ON TRUE
        JOIN public.mas_ot_booking_status bs
          ON bs.booking_status_id = COALESCE(current_booking.booking_status_id, h.booking_status_id)
        WHERE h.admission_id = :inpatientId
          AND UPPER(bs.status_code) IN ('REQUESTED', 'SCHEDULED', 'SENT_TO_OT', 'RECEIVED_IN_OT')
        ORDER BY h.ot_booking_request_id DESC, d.sequence_no ASC, d.ot_booking_request_dt_id ASC
        """, nativeQuery = true)
    List<PendingForOtSurgeryProjection> findSurgeriesByInpatientIdAndAllowedBookingStatus(
            @Param("inpatientId") Long inpatientId);

    @Modifying
    @Query("""
            DELETE FROM OtBookingRequestDt dt
            WHERE dt.otBookingRequest.otBookingRequestId = :bookingId
            """)
    void deleteByBookingId(
            @Param("bookingId") Long bookingId
    );
}

