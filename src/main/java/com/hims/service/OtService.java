package com.hims.service;

import com.hims.request.OtBookingRequestHdDto;
import com.hims.request.OtRequest;
import com.hims.response.ActiveAdmissionOtResponse;
import com.hims.response.ApiResponse;
import com.hims.response.InpatientOtBookingResponse;
import com.hims.response.PendingForOtResponse;
import com.hims.response.OtBookingHistoryResponse;
import com.hims.response.OtBookingHistoryExecutionResponse;
import com.hims.response.OtBookingStatusLogResponse;
import com.hims.request.OtTeamMemberRequest;
import com.hims.request.OtBookingRescheduleRequest;
import com.hims.request.OtBookingCancelRequest;
import com.hims.response.OtTeamMemberResponse;
import com.hims.response.OtDashboardResponse;
import com.hims.response.OtDepartmentResponse;
import com.hims.response.PacPendingResponse;
import java.util.List;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;

public interface OtService {

    ApiResponse<String> createOrUpdateOtBookingHeader(OtBookingRequestHdDto otBookingRequestDto);

    ApiResponse<Page<ActiveAdmissionOtResponse>> activeAdmissionList(int page, int size, String patientName, String mobileNo, String admissionNo, Long wardId);

    ApiResponse<String> saveOtRequest(@Valid OtRequest request);

    ApiResponse<Page<PendingForOtResponse>> pendingForReviewOt(int page, int size, String patientName, String mobileNo, String patientType);

    ApiResponse<Page<OtBookingHistoryResponse>> getOtBookingHistory(String patient, Long patientId, java.time.LocalDate scheduledDate, Boolean ipd, Long statusId, Long otId, Long departmentId, Long inPatientId, int page, int size);
    ApiResponse<List<OtBookingStatusLogResponse>> getBookingStatusLog(Long otBookingId);
    ApiResponse<Page<OtBookingHistoryResponse>> getPatientReceiptList(String search, Long departmentId, Long inpatientId, int page, int size);
    ApiResponse<Page<OtBookingHistoryResponse>> getPatientReceivedInOtList(String search, Long departmentId, String checklistStatus, int page, int size);
    ApiResponse<Page<InpatientOtBookingResponse>> getPatientOtBookings(Long inpatientId, int page, int size);
    ApiResponse<Page<OtBookingHistoryExecutionResponse>> getPatientReceivedInOtListWithExecutionStatus(String search, Long departmentId, String checklistStatus, int page, int size);
    ApiResponse<List<OtBookingHistoryResponse.SurgeryDetail>> getSurgeriesByInpatientId(Long inpatientId);

    ApiResponse<String> saveAcceptAndReject(Long otBookingRequestId, String flag, String remark);

    ApiResponse<String> updateOtPatientTransaction(Long otBookingId, String statusCode, String remark);

    ApiResponse<String> rescheduleOtBooking(OtBookingRescheduleRequest request);

    ApiResponse<String> cancelOtBooking(OtBookingCancelRequest request);

    void deleteOtBookingRequest(Long otBookingRequestId,Long patientId,Long visitId);

    ApiResponse<OtTeamMemberResponse> saveOtTeamMember(OtTeamMemberRequest request);

    ApiResponse<OtTeamMemberResponse> getOtTeamMembers(Long otBookingId);

    ApiResponse<List<OtDashboardResponse>> getOtDashboard(int month, int year, Long otId, Long departmentId);

    ApiResponse<List<OtDepartmentResponse>> getOtDepartments(Long hospitalId);

    ApiResponse<Page<PacPendingResponse>> getPacPendingList(String search, String type, int page, int size);
}
