package com.hims.entity.repository;

import com.hims.entity.OtSurgeryExecution;
import com.hims.projection.OtSurgeryExecutionListProjection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;

public interface OtSurgeryExecutionRepository extends JpaRepository<OtSurgeryExecution, Long> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<OtSurgeryExecution> findLockedByOtSurgeryExecutionId(Long otSurgeryExecutionId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    java.util.List<OtSurgeryExecution> findByOtBooking_OtBookingIdAndStatus(Long otBookingId, String status);
    @Query(value = """
select ose.ot_surgery_execution_id as "otSurgeryExecutionId",
ose.surgery_start_datetime as "surgeryStartDatetime",
ose.surgery_end_datetime as "surgeryEndDatetime",
ob.ot_booking_id as "otBookingId",
ob.booking_no as "bookingNo",
obrd.surgery_id as "surgeryId",
ms.surgery_name as "surgeryName",
ms.surgery_level as "surgeryLevel",
obrh.priority,
osa.complication,
osa.complication_remarks,
ob.is_pac_required as "isPacRequired",
ob.is_pac_done as "isPacDone",
obrh.primary_surgeon_id as "primarySurgeonId",
ms.is_anesthesia_required as "isAnesthesiaRequired",
mat.anaesthesia_type_id as "anaesthesiaTypeId",
mat.anaesthesia_type_name as "anaesthesiaTypeName",
mo.ot_id as "otId",
mo.ot_name as "otName",
i.inpatient_id as "inpatientId",
i.admission_no as "admissionNo",
p.p_dob as "patientDob",
mg.gender_name as "gender",
p.p_mobile_number as "mobileNo",
mw.ward_id as "wardId",
mw.ward_name as "wardName",
mr.room_id as "roomId",
mr.room_name as "roomName",
mb.bed_id as "bedId",
mb.bed_number as "bedNumber",
ose.handover_given_by as "handoverGivenBy",
ose.status as "status",
recovery_status.booking_status_id as "statusId",
recovery_status.status_code as "statusCode",
recovery_status.status_name as "statusName",
p.p_fn as "patientFirstName",
p.p_mn as "patientMiddleName",
p.p_ln as "patientLastName",
surgeon.first_name as "surgeonFirstName",
surgeon.middle_name as "surgeonMiddleName",
surgeon.last_name as "surgeonLastName"
""" + SURGERY_EXECUTION_LIST_FROM_WHERE + """
order by ose.ot_surgery_execution_id desc, osa.ot_surgery_anaesthesia_id desc
""", countQuery = "select count(*)\n" + SURGERY_EXECUTION_LIST_FROM_WHERE, nativeQuery = true)
    Page<OtSurgeryExecutionListProjection> findExecutionList(
            @Param("transferred") boolean transferred,
            @Param("patientName") String patientName,
            @Param("mobileNo") String mobileNo,
            @Param("fromDate") LocalDate fromDate,
            @Param("toDate") LocalDate toDate,
            @Param("surgeryId") Long surgeryId,
            @Param("inpatientId") Long inpatientId,
            Pageable pageable);

    String SURGERY_EXECUTION_LIST_FROM_WHERE = """
from ot_surgery_execution ose
left join ot_booking ob on ose.ot_booking_id = ob.ot_booking_id
left join ot_booking_request_dt obrd on ose.ot_booking_request_dt_id = obrd.ot_booking_request_dt_id
left join mas_surgery ms on obrd.surgery_id = ms.surgery_id
left join ot_booking_request_hd obrh on obrd.ot_booking_request_id = obrh.ot_booking_request_id
left join inpatient i on obrh.admission_id = i.inpatient_id
left join users surgeon on obrh.primary_surgeon_id = surgeon.user_id
left join patient p on i.patient = p.patient_id
left join mas_gender mg on p.p_gender_id = mg.id
left join mas_ward mw on i.admitting_ward_id = mw.ward_id
left join mas_room mr on ose.room_id = mr.room_id
left join mas_bed mb on ose.bed_id = mb.bed_id
left join mas_operation_theatre mo on ob.ot_id = mo.ot_id
left join ot_surgery_anaesthesia osa on ose.ot_surgery_execution_id = osa.ot_surgery_execution_id
left join mas_anaesthesia_type mat on osa.anaesthesia_type_id = mat.anaesthesia_type_id
left join post_operative_recovery por on ose.ot_surgery_execution_id = por.ot_surgery_execution_id
left join mas_ot_booking_status recovery_status on por.status_id = recovery_status.booking_status_id
where ose.status = 'Y'
and (recovery_status.status_code is not distinct from 'PATIENT_TRANSFERRED') = :transferred
and (:patientName = '' or lower(concat_ws(' ', nullif(trim(p.p_fn), ''), nullif(trim(p.p_mn), ''), nullif(trim(p.p_ln), ''))) like lower(concat('%', :patientName, '%')))
and (:mobileNo = '' or p.p_mobile_number like concat('%', :mobileNo, '%'))
and (cast(:fromDate as date) is null or ose.surgery_start_datetime >= cast(:fromDate as date))
and (cast(:toDate as date) is null or ose.surgery_start_datetime < cast(:toDate as date) + 1)
and (cast(:surgeryId as bigint) is null or obrd.surgery_id = :surgeryId)
and (cast(:inpatientId as bigint) is null or i.inpatient_id = :inpatientId)
""";

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select e from OtSurgeryExecution e where e.otBooking.otBookingId = :bookingId")
    Optional<OtSurgeryExecution> findForSurgeryDetailUpdate(
            @org.springframework.data.repository.query.Param("bookingId") Long bookingId);

    Optional<OtSurgeryExecution> findByOtBooking_OtBookingId(Long otBookingId);
}
