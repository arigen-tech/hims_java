package com.hims.entity.repository;

import com.hims.entity.OtSurgeryExecution;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface OtSurgeryExecutionRepository extends JpaRepository<OtSurgeryExecution, Long> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<OtSurgeryExecution> findLockedByOtSurgeryExecutionId(Long otSurgeryExecutionId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    java.util.List<OtSurgeryExecution> findByOtBooking_OtBookingIdAndStatus(Long otBookingId, String status);
    @org.springframework.data.jpa.repository.Query(value = """
select ose.ot_surgery_execution_id as "otSurgeryExecutionId",
ose.surgery_start_datetime as "surgeryStartDatetime",
ose.surgery_end_datetime as "surgeryEndDatetime",
ob.ot_booking_id as "otBookingId",
ob.booking_no as "bookingNo",
ms.surgery_name as "surgeryName",
obrh.primary_surgeon_id as "primarySurgeonId",
ms.is_anesthesia_required as "isAnesthesiaRequired",
mat.anaesthesia_type_name as "anaesthesiaTypeName",
mo.ot_id as "otId",
mo.ot_name as "otName",
i.inpatient_id as "inpatientId",
i.admission_no as "admissionNo",
p.p_dob as "patientDob",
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
from ot_surgery_execution ose
left join ot_booking ob on ose.ot_booking_id = ob.ot_booking_id
left join ot_booking_request_dt obrd on ose.ot_booking_request_dt_id = obrd.ot_booking_request_dt_id
left join mas_surgery ms on obrd.surgery_id = ms.surgery_id
left join ot_booking_request_hd obrh on obrd.ot_booking_request_id = obrh.ot_booking_request_id
left join inpatient i on obrh.admission_id = i.inpatient_id
left join users surgeon on obrh.primary_surgeon_id = surgeon.user_id
left join patient p on i.patient = p.patient_id
left join mas_ward mw on i.admitting_ward_id = mw.ward_id
left join mas_room mr on ose.room_id = mr.room_id
left join mas_bed mb on ose.bed_id = mb.bed_id
left join mas_operation_theatre mo on ob.ot_id = mo.ot_id
left join ot_surgery_anaesthesia osa on ose.ot_surgery_execution_id = osa.ot_surgery_execution_id
left join mas_anaesthesia_type mat on osa.anaesthesia_type_id = mat.anaesthesia_type_id
left join post_operative_recovery por on ose.ot_surgery_execution_id = por.ot_surgery_execution_id
left join mas_ot_booking_status recovery_status on por.status_id = recovery_status.booking_status_id
where ose.status = 'Y'
and (:patientName = '' or lower(concat_ws(' ', nullif(trim(p.p_fn), ''), nullif(trim(p.p_mn), ''), nullif(trim(p.p_ln), ''))) like lower(concat('%', :patientName, '%')))
and (:mobileNo = '' or p.p_mobile_number like concat('%', :mobileNo, '%'))
order by ose.ot_surgery_execution_id desc, osa.ot_surgery_anaesthesia_id desc
""", countQuery = """
select count(*)
from ot_surgery_execution ose
left join ot_booking ob on ose.ot_booking_id = ob.ot_booking_id
left join ot_booking_request_dt obrd on ose.ot_booking_request_dt_id = obrd.ot_booking_request_dt_id
left join mas_surgery ms on obrd.surgery_id = ms.surgery_id
left join ot_booking_request_hd obrh on obrd.ot_booking_request_id = obrh.ot_booking_request_id
left join inpatient i on obrh.admission_id = i.inpatient_id
left join users surgeon on obrh.primary_surgeon_id = surgeon.user_id
left join patient p on i.patient = p.patient_id
left join mas_ward mw on i.admitting_ward_id = mw.ward_id
left join mas_room mr on ose.room_id = mr.room_id
left join mas_bed mb on ose.bed_id = mb.bed_id
left join mas_operation_theatre mo on ob.ot_id = mo.ot_id
left join ot_surgery_anaesthesia osa on ose.ot_surgery_execution_id = osa.ot_surgery_execution_id
left join mas_anaesthesia_type mat on osa.anaesthesia_type_id = mat.anaesthesia_type_id
left join post_operative_recovery por on ose.ot_surgery_execution_id = por.ot_surgery_execution_id
where ose.status = 'Y'
and (:patientName = '' or lower(concat_ws(' ', nullif(trim(p.p_fn), ''), nullif(trim(p.p_mn), ''), nullif(trim(p.p_ln), ''))) like lower(concat('%', :patientName, '%')))
and (:mobileNo = '' or p.p_mobile_number like concat('%', :mobileNo, '%'))
""", nativeQuery = true)
    org.springframework.data.domain.Page<com.hims.projection.OtSurgeryExecutionListProjection> findActiveExecutions(
            @org.springframework.data.repository.query.Param("patientName") String patientName,
            @org.springframework.data.repository.query.Param("mobileNo") String mobileNo,
            org.springframework.data.domain.Pageable pageable);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select e from OtSurgeryExecution e where e.otBooking.otBookingId = :bookingId")
    Optional<OtSurgeryExecution> findForSurgeryDetailUpdate(
            @org.springframework.data.repository.query.Param("bookingId") Long bookingId);

    Optional<OtSurgeryExecution> findByOtBooking_OtBookingId(Long otBookingId);
}
