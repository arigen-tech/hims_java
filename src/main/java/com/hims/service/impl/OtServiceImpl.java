package com.hims.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hims.constants.AppConstants;
import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.mapper.OtBookingHistoryMapper;
import com.hims.mapper.OtDashboardMapper;
import com.hims.mapper.OtDepartmentMapper;
import com.hims.mapper.OtTeamMemberMapper;
import com.hims.projection.*;
import com.hims.request.OtRequest;
import com.hims.response.*;
import com.hims.service.TransactionSequenceService;
import com.hims.service.UserContextService;
import com.hims.utils.AuthUtil;
import com.hims.utils.HMISTransaction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import com.hims.exception.SDDException;
import com.hims.projection.ActiveAdmissionOtProjection;
import com.hims.request.OtBookingRequestDtDto;
import com.hims.request.OtBookingRequestHdDto;
import com.hims.request.OtBookingRescheduleRequest;
import com.hims.request.OtBookingCancelRequest;
import com.hims.request.OtTeamMemberRequest;
import com.hims.request.OtTeamMemberDetailRequest;
import com.hims.service.OtService;
import com.hims.service.OtBookingStatusService;
import com.hims.utils.ResponseUtils;
import jakarta.transaction.Transactional;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.autoconfigure.observation.ObservationProperties;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OtServiceImpl implements OtService {

    private final OtBookingRequestHdRepository hdRepository;
    private final OtBookingRequestDtRepository dtRepository;
    private final InpatientRepository inpatientRepository;
    private final MasIpdInternalStatusRepository masIpdInternalStatusRepository;
    private final TransactionSequenceService transactionSequenceService;
    private final AuthUtil authUtil;
    private final PatientRepository patientRepository;
    private final MasSurgeryTypeRepository masSurgeryTypeRepository;
    private final MasSurgeryRepository masSurgeryRepository;
    private final MasOtBookingStatusRepository masOtBookingStatusRepository;
    private final MasOtScheduleChangeReasonRepository masOtScheduleChangeReasonRepository;
    private final MasOtTeamRoleRepository masOtTeamRoleRepository;
    private final MasOperationTheatreRepository masOperationTheatreRepository;
    private final UserRepo userRepo;
    private  final MasDepartmentRepository masDepartmentRepository;
    private final OtBookingRepository otBookingRepository;
    private final OtBookingHistoryMapper otBookingHistoryMapper;
    private final OtDashboardMapper otDashboardMapper;
    private final OtDepartmentMapper otDepartmentMapper;
    private final OtTeamMemberMapper otTeamMemberMapper;
    private final OtBookingStatusLogRepository otBookingStatusLogRepository;
    private final OtBookingStatusService bookingStatusService;
    private final OtBookingRescheduleCancelHistoryRepository otBookingRescheduleCancelHistoryRepository;
    private final OtTeamMemberRepository otTeamMemberRepository;
    private final ObjectMapper objectMapper;
    @Value("${ipd.admission.status.admitted}")
    Long ipdAdmissionStatusAdmitted;
    @Value("${surgery.booking-status.requested}")
    private Long surgeryBookingStatusRequested;

    @Value("${ot.booking.status-code.requested}")
    private String otBookingStatusRequested;
    @Value("${ot.booking.status-code.rejected}")
    private String otBookingStatusRejected;
    @Value("${ot.booking.status-code.scheduled}")
    private String otBookingStatusScheduled;
    @Value("${ot.booking.status-code.cancelled}")
    private String otBookingStatusCancelled;
    @Value("${ot.booking.status-code.sent-to-ot}")
    private String otBookingStatusSentToOt;
    @Value("${ot.booking.status-code.received-in-ot}")
    private String otBookingStatusReceivedInOt;
    @Value("${ot.booking.status-code.in-progress}")
    private String otBookingStatusInProgress;
    @Value("${ot.booking.status-code.completed}")
    private String otBookingStatusCompleted;

    @Autowired
    private UserContextService userContextService;
    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public ApiResponse<List<OtDashboardResponse>> getOtDashboard(int month, int year, Long otId, Long departmentId) {
        Map<LocalDate, List<OtDashboardProjection>> rowsByDate = otBookingRepository
                .findOtDashboard(month, year, otId, departmentId).stream()
                .collect(Collectors.groupingBy(OtDashboardProjection::getScheduledDate, LinkedHashMap::new, Collectors.toList()));
        List<OtDashboardResponse> dashboard = rowsByDate.entrySet().stream()
                .map(entry -> new OtDashboardResponse(
                        entry.getKey(),
                        entry.getValue().stream().map(otDashboardMapper::toStatusCount).toList(),
                        entry.getValue().get(0).getOtNames()))
                .toList();
        return ResponseUtils.createSuccessResponse(dashboard, new TypeReference<>() {}, "OT dashboard fetched successfully");
    }

    @Override
    public ApiResponse<List<OtDepartmentResponse>> getOtDepartments(Long hospitalId) {
        List<OtDepartmentResponse> departments = otDepartmentMapper.toResponseList(
                otBookingRepository.findDepartmentsByHospitalId(hospitalId));
        return ResponseUtils.createSuccessResponse(departments, new TypeReference<>() {}, "OT departments fetched successfully");
    }

    @Override
    public ApiResponse<Page<PacPendingResponse>> getPacPendingList(String search, String type, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        Page<PacPendingResponse> pendingCases = otBookingRepository.findPacPendingList(search, type, pageable)
                .map(row -> {
                    PacPendingResponse response = new PacPendingResponse();
                    response.setOtBookingId(row.getOtBookingId());
                    response.setBookingNo(row.getBookingNo());
                    response.setOtBookingRequestId(row.getOtBookingRequestId());
                    response.setPatientId(row.getPatientId());
                    response.setPatientName(row.getPatientName());
                    response.setUhidNo(row.getUhidNo());
                    response.setIpNo(row.getIpNo());
                    response.setPatientType(row.getPatientType());
                    response.setDepartmentName(row.getDepartmentName());
                    response.setPrimarySurgeonName(row.getPrimarySurgeonName());
                    response.setDiagnosis(row.getDiagnosis());
                    response.setScheduledDate(row.getScheduledDate());
                    response.setScheduledStartTime(row.getScheduledStartTime());
                    response.setScheduledEndTime(row.getScheduledEndTime());
                    response.setOtName(row.getOtName());
                    response.setWardName(row.getWardName());
                    response.setBedNumber(row.getBedNumber());
                    try {
                        response.setSurgeries(row.getSurgeries() == null
                                ? List.of()
                                : objectMapper.readValue(row.getSurgeries(),
                                        new TypeReference<List<PacPendingResponse.SurgeryResponse>>() {}));
                    } catch (JsonProcessingException e) {
                        throw new IllegalStateException("Failed to parse PAC pending surgery details", e);
                    }
                    return response;
                });
        return ResponseUtils.createSuccessResponse(pendingCases, new TypeReference<>() {}, "PAC pending list fetched successfully");
    }

    @Transactional
    @Override
    public ApiResponse<String> createOrUpdateOtBookingHeader(OtBookingRequestHdDto dto) {
        if (dto == null) {
            throw new SDDException(
                    "otBooking",
                    400,
                    "OT Booking request cannot be null"
            );
        }

        if (dto.getPatientId() == null) {
            throw new SDDException(
                    "patient",
                    400,
                    "Patient ID is required"
            );
        }

        if (dto.getVisitId() == null) {
            throw new SDDException(
                    "visit",
                    400,
                    "Visit ID is required"
            );
        }

        // ================= HEADER =================

        OtBookingRequestHd hd;

        if (dto.getOtBookingRequestId() != null) {
            // UPDATE existing booking
            hd = hdRepository.findById(dto.getOtBookingRequestId())
                    .orElseThrow(() ->
                            new SDDException(
                                    "otBooking",
                                    404,
                                    "OT Booking Request not found with ID: "
                                            + dto.getOtBookingRequestId()
                            )
                    );
        } else {
            Optional<OtBookingRequestHd> optionalHd = hdRepository.findByVisitId(dto.getVisitId());
            if (optionalHd.isPresent()) {
                hd = optionalHd.get();
            } else {
                hd = new OtBookingRequestHd();
                hd.setRequestNo(dto.getRequestNo());
            }
        }

        hd.setPatientId(patientRepository.findById(dto.getPatientId()).orElseThrow());
        hd.setVisitId(dto.getVisitId());
        hd.setDepartmentId(masDepartmentRepository.findById(dto.getDepartmentId()).orElseThrow());
        hd.setPrimarySurgeonId(userRepo.findById(dto.getPrimarySurgeonId()).orElseThrow());
        hd.setDiagnosis(dto.getDiagnosis());
        hd.setRequestSource(dto.getRequestSource());
        hd.setPreferredOtId(masOperationTheatreRepository.findById(dto.getPreferredOtId()).orElseThrow());
        hd.setPreferredDate(dto.getPreferredDate());
        hd.setPreferredStartTime(dto.getPreferredStartTime());
        hd.setPreferredEndTime(dto.getPreferredEndTime());
        hd.setStatus(dto.getStatus());
        hd.setBookingStatusId(masOtBookingStatusRepository.findById(dto.getBookingStatusId()).orElseThrow());
        hd.setPriority(dto.getPriority());
        hd.setRequestedBy(dto.getRequestedBy());
        hd.setRequestedDate(dto.getRequestedDate());
        hd.setLastChgBy(dto.getLastChgBy());
        hd.setLastChgDate(LocalDateTime.now());
        hd.setSurgeryLevel(dto.getSurgeryLevel());
        OtBookingRequestHd savedHd = hdRepository.save(hd);

        log.info("OT Booking Header saved successfully. ID: {}",savedHd.getOtBookingRequestId());
        // ================= DETAILS =================
        saveOrUpdateOtDetails(savedHd,dto.getSurgeryDetails());
        log.info("OT Booking Details saved successfully. Header ID: {}", savedHd.getOtBookingRequestId());

        // ================= RESPONSE =================
        return ResponseUtils.createSuccessResponse(
                "OT Booking saved successfully",
                new TypeReference<>() {
                }
        );
    }

    @Override
    public ApiResponse<Page<ActiveAdmissionOtResponse>> activeAdmissionList(int page, int size, String patientName, String mobileNo, String admissionNo, Long wardId) {
        try {
            Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "inpatientId"));
            Page<ActiveAdmissionOtProjection> projectionPage = inpatientRepository.activeAdmissionList(ipdAdmissionStatusAdmitted,

                    patientName,
                    mobileNo,
                    admissionNo,
                    wardId,
                    pageable
            );
            Page<ActiveAdmissionOtResponse> responsePage = projectionPage.map(this::mapActiveAdmissionOtResponse);

            return ResponseUtils.createSuccessResponse(responsePage, new TypeReference<>() {});

        } catch (Exception e) {
            log.error("Error while fetching active admission list. ");
            return ResponseUtils.createFailureResponse(null, new TypeReference<>() {},
                    "Error while fetching active admission list: " + e.getMessage(), 500);
        }
    }

    @Override
    @Transactional
    public ApiResponse<String> saveOtRequest(OtRequest request) {
        try {
            UserContext userContext = userContextService.getCurrentUserContext();
            Inpatient inpatient = inpatientRepository.findById(request.getInpatientId())
                    .orElseThrow(() -> new SDDException(404,"Inpatient not found with ID: " + request.getInpatientId()));
            Patient patient = patientRepository.findById(request.getPatientId())
                    .orElseThrow(() -> new SDDException(404,"Patient not found with ID: " + request.getPatientId()));
            User primarySurgeon = userRepo.findById(request.getPrimarySurgeonId())
                    .orElseThrow(() -> new SDDException(404,"Primary surgeon not found with ID: " + request.getPrimarySurgeonId()));
            MasOperationTheatre operationTheatre = masOperationTheatreRepository.findById(request.getPreferredOtId())
                            .orElseThrow(() -> new SDDException(404,"Operation theatre not found with ID: " + request.getPreferredOtId()));
            MasOtBookingStatus bookingStatus = masOtBookingStatusRepository.findById(surgeryBookingStatusRequested)
                            .orElseThrow(() -> new SDDException(404,"OT booking status not found with ID: " + surgeryBookingStatusRequested));

            OtBookingRequestHd header = new OtBookingRequestHd();
            header.setRequestNo(transactionSequenceService.generateTransactionNumber(HMISTransaction.SURGERY_NO, request.getHospitalId()));
            header.setPatientId(patient);
            header.setVisitId(request.getVisitId());
            header.setRequestSource(AppConstants.SOURCE_TYPE_IPD);
            header.setPrimarySurgeonId(primarySurgeon);
            header.setDiagnosis(request.getDiagnosis());
            header.setPriority(request.getPriority().toUpperCase());
            header.setPreferredDate(request.getPreferredDate());
            header.setAdmissionId(inpatient);
            header.setPreferredOtId(operationTheatre);
            header.setBookingStatusId(bookingStatus);
            header.setRequestedBy(userContext.getUserFullName());
            header.setDepartmentId(masDepartmentRepository.findById(request.getDepartmentId()).orElseThrow());
            header.setPreferredStartTime(request.getPreferredStartTime());
            header.setPreferredEndTime(request.getPreferredEndTime());
            header.setRequestedDate(LocalDateTime.now());
            header.setSpecialInstruction(request.getSpecialInstructions());
            header.setStatus(AppConstants.STATUS_N);
            header.setLastChgBy(userContext.getUserFullName());
            header.setLastChgDate(LocalDateTime.now());

            OtBookingRequestHd savedHeader = hdRepository.save(header);

            log.info("OT booking header saved | requestId={}, requestNo={}, patientId={}, inpatientId={}",
                    savedHeader.getOtBookingRequestId(),
                    savedHeader.getRequestNo(),
                    request.getPatientId(),
                    request.getInpatientId()
            );

            MasSurgeryType surgeryType = masSurgeryTypeRepository.findById(request.getSurgeryTypeId()).orElseThrow(() ->
                                    new SDDException(404,"Surgery type not found with ID: " + request.getSurgeryTypeId()));
            MasSurgery surgery = masSurgeryRepository.findById(request.getSurgeryId())
                    .orElseThrow(() -> new SDDException(404,"Surgery not found with ID: " + request.getSurgeryId()));

            OtBookingRequestDt detail = new OtBookingRequestDt();
            detail.setOtBookingRequest(savedHeader);
            detail.setSurgeryTypeId(surgeryType);
            detail.setSurgeryId(surgery);
            detail.setSequenceNo(1L);
            detail.setExpectedDurationMin(request.getExpectedDuration());
            detail.setStatus(AppConstants.STATUS_N);
            detail.setLastChgBy(userContext.getUserFullName());
            detail.setLastChgDate(LocalDateTime.now());
            OtBookingRequestDt savedDetail = dtRepository.save(detail);
            log.info("OT booking request completed successfully | requestId={}, requestNo={}", savedHeader.getOtBookingRequestId(), savedHeader.getRequestNo());
            return ResponseUtils.createSuccessResponse("OT booking request saved successfully", new TypeReference<>() {});

       } catch (Exception e) {
            throw e;
        }
    }
    @Override
    @Transactional
    public ApiResponse<Page<PendingForOtResponse>> pendingForReviewOt(int page, int size, String patientName, String mobileNo, String patientType) {

        log.info("Fetching pending OT review list, page={}, size={}, patientName={}, mobileNo={}, patientType={}", page, size, patientName, mobileNo, patientType);

        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "otBookingRequestId"));

        Page<PendingForOtProjection> projectionPage = hdRepository.findPendingForOt(surgeryBookingStatusRequested,patientName, mobileNo, patientType, pageable);

        // Get IDs from current page
        List<Long> requestIds = projectionPage.getContent().stream().map(PendingForOtProjection::getOtBookingRequestId).distinct().toList();

        // Fetch surgeries for current page only
        List<PendingForOtSurgeryProjection> surgeryProjections = dtRepository.findSurgeriesByRequestIds(requestIds);

        // Group surgeries by OT booking request
        Map<Long, List<PendingForOtResponse.SurgeryResponse>> surgeryMap = surgeryProjections.stream()
                        .collect(Collectors.groupingBy(PendingForOtSurgeryProjection::getOtBookingRequestId,
                                Collectors.mapping(surgery -> {
                                    PendingForOtResponse.SurgeryResponse response = new PendingForOtResponse.SurgeryResponse();
                                    response.setOtBookingDtId(surgery.getOtBookingDtId());
                                    response.setSurgeryId(surgery.getSurgeryId());
                                    response.setSurgeryName(surgery.getSurgeryName());
                                    return response;
                                }, Collectors.toList())));

        Page<PendingForOtResponse> responsePage = projectionPage.map(projection -> {
                    PendingForOtResponse response = new PendingForOtResponse();
                    response.setOtBookingRequestId(projection.getOtBookingRequestId());
                    response.setInpatientId(projection.getInpatientId());
                    response.setVisitId(projection.getVisitId());
                    response.setPatientId(projection.getPatientId());
                    response.setPatientName(projection.getPatientName());
                    response.setUhid(projection.getUhid());
                    response.setAge(projection.getAge());
                    response.setGenderId(projection.getGenderId());
                    response.setGender(projection.getGender());
                    response.setMobileNo(projection.getMobileNo());
                    response.setAdmissionNo(projection.getAdmissionNo());
                    response.setSurgeonId(projection.getSurgeonId());
                    response.setSurgeonName(projection.getSurgeonName());
                    response.setPatientType(projection.getPatientType());
                    response.setOtId(projection.getOtId());
                    response.setOtName(projection.getOtName());
                    response.setRequestedDate(projection.getRequestedDate());
                    response.setRequestedTime(projection.getRequestedTime());
                    response.setPreferredDate(projection.getPreferredDate());
                    response.setPreferredStartTime(projection.getPreferredStartTime());
                    response.setPreferredEndTime(projection.getPreferredEndTime());
                    response.setRescheduleRemarks(projection.getRescheduleRemarks());
                    response.setRequestedBy(projection.getRequestedBy());
                    response.setPriority(projection.getPriority());
                    response.setRequestedNo(projection.getRequestedNo());
                    response.setStatusCode(otBookingStatusRequested);
                    response.setSurgeryResponses(surgeryMap.getOrDefault(projection.getOtBookingRequestId(), new ArrayList<>()));
                    return response;});

        log.info("Pending OT review list fetched successfully, totalElements={}", responsePage.getTotalElements());
        return ResponseUtils.createSuccessResponse( responsePage,new TypeReference<>(){});
    }

    @Override
    @Transactional
    public ApiResponse<Page<OtBookingHistoryResponse>> getOtBookingHistory(
            String patient, Long patientId, LocalDate scheduledDate, Boolean ipd, Long statusId,
            Long otId, Long departmentId, Long inPatientId, int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        Page<OtBookingHistoryProjection> projectionPage = otBookingRepository.findBookingHistory(
                patient == null || patient.isBlank() ? null : patient.trim(), patientId, scheduledDate, ipd,
                statusId, null, otId, departmentId, inPatientId, pageable);
        List<Long> requestIds = projectionPage.getContent().stream()
                .map(OtBookingHistoryProjection::getHeaderid)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<Long, List<OtBookingHistoryResponse.SurgeryDetail>> surgeryDetailsByRequestId = requestIds.isEmpty()
                ? Collections.emptyMap()
                : dtRepository.findSurgeriesByRequestIds(requestIds).stream()
                        .collect(Collectors.groupingBy(
                                PendingForOtSurgeryProjection::getOtBookingRequestId,
                                Collectors.mapping(otBookingHistoryMapper::toSurgeryResponse, Collectors.toList())));

        Page<OtBookingHistoryResponse> responsePage = projectionPage.map(projection -> {
            OtBookingHistoryResponse response = otBookingHistoryMapper.toResponse(projection);
            response.setSurgeries(surgeryDetailsByRequestId.getOrDefault(
                    projection.getHeaderid(), Collections.emptyList()));
            return response;
        });
        return ResponseUtils.createSuccessResponse(responsePage, new TypeReference<>() {});
    }

    @Override
    @Transactional(Transactional.TxType.SUPPORTS)
    public ApiResponse<List<OtBookingStatusLogResponse>> getBookingStatusLog(Long otBookingId) {
        return ResponseUtils.createSuccessResponse(
                otBookingStatusLogRepository.findStatusHistoryByOtBookingId(otBookingId), new TypeReference<>() {});
    }

    @Override
    @Transactional
    public ApiResponse<Page<OtBookingHistoryResponse>> getPatientReceiptList(
            String search, Long departmentId, Long inpatientId, int page, int size) {
        Long sentToOtStatusId = otBookingRepository.findActiveBookingStatusId(otBookingStatusSentToOt).orElse(null);
        Pageable pageable = PageRequest.of(page, size);
        Page<OtBookingHistoryProjection> projectionPage = sentToOtStatusId == null
                ? Page.empty(pageable)
                : otBookingRepository.findBookingHistory(
                        search == null || search.isBlank() ? null : search.trim(), null, null, null,
                        sentToOtStatusId, null, null, departmentId, inpatientId, pageable);
        List<Long> requestIds = projectionPage.getContent().stream()
                .map(OtBookingHistoryProjection::getHeaderid)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, List<OtBookingHistoryResponse.SurgeryDetail>> surgeryDetailsByRequestId = requestIds.isEmpty()
                ? Collections.emptyMap()
                : dtRepository.findSurgeriesByRequestIds(requestIds).stream()
                        .collect(Collectors.groupingBy(
                                PendingForOtSurgeryProjection::getOtBookingRequestId,
                                Collectors.mapping(otBookingHistoryMapper::toSurgeryResponse, Collectors.toList())));
        Page<OtBookingHistoryResponse> responsePage = projectionPage.map(projection -> {
            OtBookingHistoryResponse response = otBookingHistoryMapper.toResponse(projection);
            response.setSurgeries(surgeryDetailsByRequestId.getOrDefault(
                    projection.getHeaderid(), Collections.emptyList()));
            return response;
        });
        return ResponseUtils.createSuccessResponse(responsePage, new TypeReference<>() {});
    }

    @Override
    @Transactional
    public ApiResponse<Page<OtBookingHistoryResponse>> getPatientReceivedInOtList(
            String search, Long departmentId, String checklistStatus, int page, int size) {
        Long receivedStatusId = otBookingRepository.findActiveBookingStatusId(otBookingStatusReceivedInOt).orElse(null);
        Pageable pageable = PageRequest.of(page, size);
        String normalizedChecklistStatus = normalizeChecklistStatus(checklistStatus);
        Page<OtBookingHistoryProjection> projectionPage = receivedStatusId == null
                ? Page.empty(pageable)
                : otBookingRepository.findBookingHistory(
                        search == null || search.isBlank() ? null : search.trim(), null, null, null,
                        receivedStatusId, normalizedChecklistStatus, null, departmentId, null, pageable);
        List<Long> requestIds = projectionPage.getContent().stream()
                .map(OtBookingHistoryProjection::getHeaderid)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, List<OtBookingHistoryResponse.SurgeryDetail>> surgeryDetailsByRequestId = requestIds.isEmpty()
                ? Collections.emptyMap()
                : dtRepository.findSurgeriesByRequestIds(requestIds).stream()
                        .collect(Collectors.groupingBy(
                                PendingForOtSurgeryProjection::getOtBookingRequestId,
                                Collectors.mapping(otBookingHistoryMapper::toSurgeryResponse, Collectors.toList())));
        Page<OtBookingHistoryResponse> responsePage = projectionPage.map(projection -> {
            OtBookingHistoryResponse response = otBookingHistoryMapper.toResponse(projection);
            response.setSurgeries(surgeryDetailsByRequestId.getOrDefault(
                    projection.getHeaderid(), Collections.emptyList()));
            return response;
        });
        return ResponseUtils.createSuccessResponse(responsePage, new TypeReference<>() {});
    }

    @Override
    @Transactional(Transactional.TxType.SUPPORTS)
    public ApiResponse<Page<InpatientOtBookingResponse>> getPatientOtBookings(Long inpatientId, int page, int size) {
        Page<InpatientOtBookingResponse> bookings = dtRepository
                .findInpatientBookingSurgeries(inpatientId, PageRequest.of(page, size))
                .map(booking -> new InpatientOtBookingResponse(
                        booking.getOtBookingId(),
                        booking.getOtBookingNo(),
                        booking.getSurgeryId(),
                        booking.getSurgeryName(),
                        booking.getSurgeryDate(),
                        new InpatientOtBookingResponse.IdName(booking.getOtId(), booking.getOtName()),
                        new InpatientOtBookingResponse.IdName(booking.getBookingStatusId(),booking.getStatusName()),
                        booking.getPriority(),
                        new InpatientOtBookingResponse.IdName(booking.getSurgeonId(), booking.getSurgeonName()),
                        booking.getInpatientId()));
        return ResponseUtils.createSuccessResponse(bookings, new TypeReference<>() {});
    }

    @Override
    @Transactional
    public ApiResponse<Page<OtBookingHistoryExecutionResponse>> getPatientReceivedInOtListWithExecutionStatus(
            String search, Long departmentId, String checklistStatus, int page, int size) {
        List<String> statusCodes = List.of(otBookingStatusReceivedInOt, otBookingStatusInProgress, otBookingStatusCompleted);
        Pageable pageable = PageRequest.of(page, size);
        String normalizedChecklistStatus = normalizeChecklistStatus(checklistStatus);
        Page<OtBookingHistoryProjection> projectionPage = otBookingRepository.findBookingHistoryWithExecutionStatus(
                search == null || search.isBlank() ? null : search.trim(), null, null, null,
                statusCodes, normalizedChecklistStatus, null, departmentId, pageable);
        List<Long> requestIds = projectionPage.getContent().stream()
                .map(OtBookingHistoryProjection::getHeaderid)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, List<OtBookingHistoryResponse.SurgeryDetail>> surgeryDetailsByRequestId = requestIds.isEmpty()
                ? Collections.emptyMap()
                : dtRepository.findSurgeriesByRequestIds(requestIds).stream()
                        .collect(Collectors.groupingBy(
                                PendingForOtSurgeryProjection::getOtBookingRequestId,
                                Collectors.mapping(otBookingHistoryMapper::toSurgeryResponse, Collectors.toList())));
        Page<OtBookingHistoryExecutionResponse> responsePage = projectionPage.map(projection -> {
            OtBookingHistoryExecutionResponse response = otBookingHistoryMapper.toExecutionResponse(projection);
            response.setOtTypeName(projection.getOtTypeName());
            response.setOtTypePrice(projection.getOtTypePrice());
            response.setSurgeries(surgeryDetailsByRequestId.getOrDefault(
                    projection.getHeaderid(), Collections.emptyList()));
            return response;
        });
        return ResponseUtils.createSuccessResponse(responsePage, new TypeReference<>() {});
    }

    @Override
    @Transactional(Transactional.TxType.SUPPORTS)
    public ApiResponse<List<OtBookingHistoryResponse.SurgeryDetail>> getSurgeriesByInpatientId(Long inpatientId) {
        List<OtBookingHistoryResponse.SurgeryDetail> surgeries = dtRepository
                .findSurgeriesByInpatientIdAndAllowedBookingStatus(inpatientId).stream()
                .map(otBookingHistoryMapper::toSurgeryResponse)
                .toList();
        return ResponseUtils.createSuccessResponse(surgeries, new TypeReference<>() {});
    }

    private String normalizeChecklistStatus(String checklistStatus) {
        if (checklistStatus == null || checklistStatus.isBlank() || "ALL".equalsIgnoreCase(checklistStatus)) return null;
        String value = checklistStatus.trim();
        if ("Y".equalsIgnoreCase(value) || "COMPLETED".equalsIgnoreCase(value) || "DONE".equalsIgnoreCase(value)) return "Y";
        if ("N".equalsIgnoreCase(value) || "PENDING".equalsIgnoreCase(value)) return "N";
        if ("D".equalsIgnoreCase(value) || "DRAFT".equalsIgnoreCase(value)) return "D";
        throw new IllegalArgumentException("checklistStatus must be ALL, Y/N/D, Pending or Completed");
    }

    @Override
    @Transactional
    public ApiResponse<String> saveAcceptAndReject(Long otBookingRequestId, String flag, String remark) {
        log.info("Processing OT request, otBookingRequestId={}, flag={}, remark={}", otBookingRequestId, flag, remark);
        try {
        UserContext userContext = userContextService.getCurrentUserContext();

        if (!flag.equalsIgnoreCase("A") && !flag.equalsIgnoreCase("R")) {
            return ResponseUtils.createNotFoundResponse("Invalid flag. Use A for Accept or R for Reject", 400);
        }
        OtBookingRequestHd request = hdRepository.findById(otBookingRequestId)
                        .orElseThrow(() -> new RuntimeException("OT booking request not found: " + otBookingRequestId));

        Optional<OtBookingRescheduleCancelHistory> pendingReschedule =
                otBookingRescheduleCancelHistoryRepository
                        .findFirstByOtBooking_OtBookingRequest_OtBookingRequestIdAndActionTypeIgnoreCaseAndReviewStatusIgnoreCaseAndStatusIgnoreCaseOrderByRequestedDateDesc(
                                otBookingRequestId, "RESCHEDULE", "PENDING", "Y");
        if (pendingReschedule.isPresent()) {
            processRescheduleReview(request, pendingReschedule.get(), flag, remark, userContext);
            String reviewMessage = flag.equalsIgnoreCase("A")
                    ? "OT reschedule request accepted successfully"
                    : "OT reschedule request rejected successfully";
            return ResponseUtils.createSuccessResponse(reviewMessage, new TypeReference<>() {});
        }

        MasOtBookingStatus fromStatus = request.getBookingStatusId();

        Long statusId;
        if (flag.equalsIgnoreCase("A")) {
            statusId = 3L;
        } else {
            statusId = 2L;
        }
        MasOtBookingStatus toStatus = masOtBookingStatusRepository.findById(statusId)
                        .orElseThrow(() -> new RuntimeException("OT booking status not found: " + statusId));

        request.setBookingStatusId(toStatus);
        request.setRejectionRemarks(flag.equalsIgnoreCase("R") ? remark : null);
        LocalDateTime now = LocalDateTime.now();
        String currentUser = userContext.getUserFullName();

        boolean anesthesiaRequired = dtRepository.findByOtBookingRequest(request).stream()
                .map(OtBookingRequestDt::getSurgeryId)
                .filter(Objects::nonNull)
                .map(MasSurgery::getIsAnesthesiaRequired)
                .anyMatch("Y"::equalsIgnoreCase);

        OtBooking booking = OtBooking.builder()
                .bookingNo(transactionSequenceService.generateTransactionNumber(HMISTransaction.OT_BOOKING_NO, userContext.getHospitalId()))
                .otBookingRequest(request)
                .operationTheatre(request.getPreferredOtId())
                .scheduledDate(request.getPreferredDate())
                .scheduledStartTime(request.getPreferredStartTime())
                .scheduledEndTime(request.getPreferredEndTime())
                .bookingStatus(toStatus)
                .bookedBy(currentUser)
                .bookedDate(now)
                .status("Y")
                .lastChgBy(currentUser)
                .lastChgDate(now)
                .isPacRequired(anesthesiaRequired ? "Y" : "N")
                .isPacDone("N")
                .isChecklistDone("N")
                .pacStatus(anesthesiaRequired ? "PENDING" : "NOT_REQUIRED")
                .build();

        booking = otBookingRepository.save(booking);

        OtBookingStatusLog statusLog = OtBookingStatusLog.builder()
                .otBooking(booking)
                .fromStatus(fromStatus)
                .toStatus(toStatus)
                .changedBy(currentUser)
                .changedDate(now)
                .status("Y")
                .lastChgBy(currentUser)
                .lastChgDate(now)
                .build();
        otBookingStatusLogRepository.save(statusLog);
        hdRepository.save(request);
        String message = flag.equalsIgnoreCase("A") ? "OT booking request accepted successfully" : "OT booking request rejected successfully";
        return ResponseUtils.createSuccessResponse(message, new TypeReference<String>() {});
        } catch (Exception e) {

            throw new RuntimeException("Failed to process OT booking request: " + otBookingRequestId, e);
        }
    }

    private void processRescheduleReview(OtBookingRequestHd request,
                                         OtBookingRescheduleCancelHistory history,
                                         String flag,
                                         String remark,
                                         UserContext userContext) {
        LocalDateTime now = LocalDateTime.now();
        String changedBy = userContext.getUserFullName();
        boolean accepted = flag.equalsIgnoreCase("A");

        history.setReviewStatus(accepted ? "ACCEPTED" : "REJECTED");
        history.setReviewedBy(changedBy);
        history.setReviewedDate(now);
        history.setReviewRemarks(remark);

        if (accepted) {
            OtBooking booking = history.getOtBooking();
            booking.setOperationTheatre(history.getNewOt());
            booking.setScheduledDate(history.getNewScheduledDate());
            booking.setScheduledStartTime(history.getNewStartTime());
            booking.setScheduledEndTime(history.getNewEndTime());
        } else {
            request.setPreferredOtId(history.getOldOt());
            request.setPreferredDate(history.getOldScheduledDate());
            request.setPreferredStartTime(history.getOldStartTime());
            request.setPreferredEndTime(history.getOldEndTime());
        }

        OtBooking booking = history.getOtBooking();
        MasOtBookingStatus fromBookingStatus = booking.getBookingStatus();
        MasOtBookingStatus scheduledStatus = masOtBookingStatusRepository.findByStatusCodeIgnoreCase(otBookingStatusScheduled)
                .filter(status -> "Y".equalsIgnoreCase(status.getStatus()))
                .orElseThrow(() -> new SDDException("status", 404,
                        "Active " + otBookingStatusScheduled + " OT booking status not found"));
        booking.setBookingStatus(scheduledStatus);
        booking.setLastChgBy(changedBy);
        booking.setLastChgDate(now);
        otBookingRepository.save(booking);

        OtBookingStatusLog statusLog = OtBookingStatusLog.builder()
                .otBooking(booking)
                .fromStatus(fromBookingStatus)
                .toStatus(scheduledStatus)
                .actionRemarks("Reschedule request " + (accepted ? "accepted" : "rejected")
                        + "; OT booking status updated to " + otBookingStatusScheduled
                        + (remark == null || remark.isBlank() ? "" : ". " + remark))
                .changedBy(changedBy)
                .changedDate(now)
                .status("Y")
                .lastChgBy(changedBy)
                .lastChgDate(now)
                .build();
        otBookingStatusLogRepository.save(statusLog);

        Long reviewedStatusId = accepted ? 3L : 2L;
        request.setBookingStatusId(masOtBookingStatusRepository.findById(reviewedStatusId)
                .orElseThrow(() -> new SDDException("status", 404, "OT booking review status not found")));
        request.setReviewedBy(changedBy);
        request.setReviewedDate(now);
        request.setRejectionRemarks(accepted ? null : remark);
        request.setLastChgBy(changedBy);
        request.setLastChgDate(now);
        hdRepository.save(request);
        otBookingRescheduleCancelHistoryRepository.save(history);
    }

    @Override
    @Transactional
    public ApiResponse<String> rescheduleOtBooking(OtBookingRescheduleRequest request) {
        if (!request.getNewEndTime().isAfter(request.getNewStartTime())) {
            throw new SDDException("newEndTime", 400, "New end time must be after new start time");
        }
        OtBookingScheduleProjection booking = otBookingRepository.findScheduleForChange(request.getOtBookingId())
                .orElseThrow(() -> new SDDException("otBookingId", 404, "OT booking not found"));
        if (!otBookingStatusScheduled.equalsIgnoreCase(booking.getStatusCode())) {
            throw new SDDException("otBookingId", 400,
                    "Only " + otBookingStatusScheduled + " OT bookings can be rescheduled");
        }
        if (otBookingRescheduleCancelHistoryRepository.hasPendingAction(
                booking.getOtBookingId(), "RESCHEDULE", "PENDING", "Y")) {
            throw new SDDException("otBookingId", 400, "An OT reschedule request is already pending review");
        }
        OtScheduleChangeReasonProjection reason = findActiveScheduleChangeReason(request.getReasonId(), "RESCHEDULE");
        Long newOtId = masOperationTheatreRepository.findActiveOtId(request.getNewOtId())
                .orElseThrow(() -> new SDDException("newOtId", 404, "Active operation theatre not found"));

        UserContext userContext = userContextService.getCurrentUserContext();
        String changedBy = userContext.getUserFullName();
        LocalDateTime now = LocalDateTime.now();
        MasOtBookingStatus requestedStatus = masOtBookingStatusRepository.findById(surgeryBookingStatusRequested)
                .filter(status -> "Y".equalsIgnoreCase(status.getStatus()))
                .filter(status -> otBookingStatusRequested.equalsIgnoreCase(status.getStatusCode()))
                .orElseThrow(() -> new SDDException("status", 404,
                        "Configured REQUESTED OT booking status not found: " + surgeryBookingStatusRequested));
        Long requestedStatusId = requestedStatus.getBookingStatusId();

        OtBookingRescheduleCancelHistory history = OtBookingRescheduleCancelHistory.builder()
                .otBooking(entityManager.getReference(OtBooking.class, booking.getOtBookingId()))
                .actionType("RESCHEDULE")
                .oldOt(entityManager.getReference(MasOperationTheatre.class, booking.getOtId()))
                .oldScheduledDate(booking.getScheduledDate())
                .oldStartTime(booking.getScheduledStartTime())
                .oldEndTime(booking.getScheduledEndTime())
                .newOt(entityManager.getReference(MasOperationTheatre.class, newOtId))
                .newScheduledDate(request.getNewScheduledDate())
                .newStartTime(request.getNewStartTime())
                .newEndTime(request.getNewEndTime())
                .reason(entityManager.getReference(MasOtScheduleChangeReason.class, reason.getReasonId()))
                .remarks(request.getRemarks())
                .requestedBy(changedBy)
                .requestedDate(now)
                .reviewStatus("PENDING")
                .status("Y")
                .lastChgBy(changedBy)
                .lastChgDate(now)
                .build();
        otBookingRescheduleCancelHistoryRepository.save(history);

        OtBooking bookingEntity = otBookingRepository.findById(booking.getOtBookingId())
                .orElseThrow(() -> new SDDException("otBookingId", 404, "OT booking not found"));
        bookingEntity.setBookingStatus(requestedStatus);
        bookingEntity.setLastChgBy(changedBy);
        bookingEntity.setLastChgDate(now);
        otBookingRepository.save(bookingEntity);

        OtBookingStatusLog statusLog = OtBookingStatusLog.builder()
                .otBooking(bookingEntity)
                .fromStatus(entityManager.getReference(MasOtBookingStatus.class, booking.getBookingStatusId()))
                .toStatus(requestedStatus)
                .actionRemarks("OT reschedule requested; status changed from " + otBookingStatusScheduled
                        + " to " + otBookingStatusRequested
                        + (request.getRemarks() == null || request.getRemarks().isBlank() ? "" : ". " + request.getRemarks()))
                .changedBy(changedBy)
                .changedDate(now)
                .status("Y")
                .lastChgBy(changedBy)
                .lastChgDate(now)
                .build();
        otBookingStatusLogRepository.save(statusLog);

        OtBookingRequestHd bookingRequest = hdRepository.findById(booking.getOtBookingRequestId())
                .orElseThrow(() -> new SDDException("otBookingRequestId", 404, "OT booking request not found"));
        bookingRequest.setPreferredOtId(entityManager.getReference(MasOperationTheatre.class, newOtId));
        bookingRequest.setPreferredDate(request.getNewScheduledDate());
        bookingRequest.setPreferredStartTime(request.getNewStartTime());
        bookingRequest.setPreferredEndTime(request.getNewEndTime());
        bookingRequest.setBookingStatusId(requestedStatus);
        bookingRequest.setRequestedBy(changedBy);
        bookingRequest.setRequestedDate(now);
        bookingRequest.setLastChgBy(changedBy);
        bookingRequest.setLastChgDate(now);
        hdRepository.save(bookingRequest);

        return ResponseUtils.createSuccessResponse("OT reschedule request submitted for review", new TypeReference<>() {});
    }

    @Override
    @Transactional
    public ApiResponse<String> cancelOtBooking(OtBookingCancelRequest request) {
        OtBookingScheduleProjection booking = otBookingRepository.findScheduleForChange(request.getOtBookingId())
                .orElseThrow(() -> new SDDException("otBookingId", 404, "OT booking not found"));
        OtScheduleChangeReasonProjection reason = findActiveScheduleChangeReason(request.getReasonId(), "CANCEL");
        Long cancelledStatusId = otBookingRepository.findActiveBookingStatusId(otBookingStatusCancelled)
                .orElseThrow(() -> new SDDException("status", 404,
                        "Active " + otBookingStatusCancelled + " OT booking status not found"));

        if (otBookingStatusCancelled.equalsIgnoreCase(booking.getStatusCode())) {
            throw new SDDException("otBookingId", 400, "OT booking is already cancelled");
        }
        UserContext userContext = userContextService.getCurrentUserContext();
        String changedBy = userContext.getUserFullName();
        LocalDateTime now = LocalDateTime.now();

        OtBookingRescheduleCancelHistory history = OtBookingRescheduleCancelHistory.builder()
                .otBooking(entityManager.getReference(OtBooking.class, booking.getOtBookingId()))
                .actionType("CANCEL")
                .oldOt(entityManager.getReference(MasOperationTheatre.class, booking.getOtId()))
                .oldScheduledDate(booking.getScheduledDate())
                .oldStartTime(booking.getScheduledStartTime())
                .oldEndTime(booking.getScheduledEndTime())
                .reason(entityManager.getReference(MasOtScheduleChangeReason.class, reason.getReasonId()))
                .remarks(request.getRemarks())
                .requestedBy(changedBy)
                .requestedDate(now)
                .reviewStatus("ACCEPTED")
                .reviewedBy(changedBy)
                .reviewedDate(now)
                .status("Y")
                .lastChgBy(changedBy)
                .lastChgDate(now)
                .build();
        otBookingRescheduleCancelHistoryRepository.save(history);

        OtBooking bookingEntity = entityManager.getReference(OtBooking.class, booking.getOtBookingId());
        bookingEntity.setBookingStatus(entityManager.getReference(MasOtBookingStatus.class, cancelledStatusId));
        bookingEntity.setCancelledBy(changedBy);
        bookingEntity.setCancelledDate(now);
        bookingEntity.setLastChgBy(changedBy);
        bookingEntity.setLastChgDate(now);
        otBookingRepository.save(bookingEntity);

        OtBookingRequestHd bookingRequest = entityManager.getReference(
                OtBookingRequestHd.class, booking.getOtBookingRequestId());
        bookingRequest.setBookingStatusId(entityManager.getReference(MasOtBookingStatus.class, cancelledStatusId));
        bookingRequest.setLastChgBy(changedBy);
        bookingRequest.setLastChgDate(now);
        hdRepository.save(bookingRequest);

        otBookingRescheduleCancelHistoryRepository
                .findFirstByOtBooking_OtBookingIdAndActionTypeIgnoreCaseAndReviewStatusIgnoreCaseAndStatusIgnoreCaseOrderByRequestedDateDesc(
                        booking.getOtBookingId(), "RESCHEDULE", "PENDING", "Y")
                .ifPresent(pending -> {
                    pending.setReviewStatus("REJECTED");
                    pending.setReviewedBy(changedBy);
                    pending.setReviewedDate(now);
                    pending.setReviewRemarks("Reschedule request closed because the booking was cancelled");
                    pending.setLastChgBy(changedBy);
                    pending.setLastChgDate(now);
                    otBookingRescheduleCancelHistoryRepository.save(pending);
                });

        OtBookingStatusLog statusLog = OtBookingStatusLog.builder()
                .otBooking(entityManager.getReference(OtBooking.class, booking.getOtBookingId()))
                .fromStatus(booking.getBookingStatusId() == null ? null
                        : entityManager.getReference(MasOtBookingStatus.class, booking.getBookingStatusId()))
                .toStatus(entityManager.getReference(MasOtBookingStatus.class, cancelledStatusId))
                .actionRemarks("OT booking cancelled. Reason: " + reason.getReason()
                        + (request.getRemarks() == null || request.getRemarks().isBlank() ? "" : ". " + request.getRemarks()))
                .changedBy(changedBy)
                .changedDate(now)
                .status("Y")
                .lastChgBy(changedBy)
                .lastChgDate(now)
                .build();
        otBookingStatusLogRepository.save(statusLog);

        return ResponseUtils.createSuccessResponse("OT booking cancelled successfully", new TypeReference<>() {});
    }

    private OtScheduleChangeReasonProjection findActiveScheduleChangeReason(Long reasonId, String action) {
        OtScheduleChangeReasonProjection reason = masOtScheduleChangeReasonRepository.findActiveReasonDetails(reasonId)
                .orElseThrow(() -> new SDDException("reasonId", 404, "Active OT schedule change reason not found"));
        if (!"BOTH".equalsIgnoreCase(reason.getApplicableFor())
                && !action.equalsIgnoreCase(reason.getApplicableFor())) {
            throw new SDDException("reasonId", 400, "Reason is not applicable for " + action);
        }
        return reason;
    }

    @Override
    @Transactional
    public ApiResponse<String> updateOtPatientTransaction(Long otBookingId, String statusCode, String remark) {
        String normalizedStatusCode = statusCode == null ? "" : statusCode.trim();
        if (normalizedStatusCode.isEmpty()) {
            throw new SDDException("status", 400, "OT booking status code is required");
        }

        OtBooking booking = bookingStatusService.lockBooking(otBookingId);
        MasOtBookingStatus toStatus = bookingStatusService.findActiveStatus(normalizedStatusCode);

        MasOtBookingStatus fromStatus = booking.getBookingStatus();
        if (fromStatus != null && Objects.equals(fromStatus.getBookingStatusId(), toStatus.getBookingStatusId())) {
            return ResponseUtils.createSuccessResponse(
                    "OT booking already has status " + toStatus.getStatusCode(), new TypeReference<>() {});
        }

        String fromStatusCode = fromStatus == null ? null : fromStatus.getStatusCode();
        boolean allowedTransition = fromStatusCode != null
                && ((fromStatusCode.equalsIgnoreCase(otBookingStatusScheduled)
                        && Set.of(otBookingStatusSentToOt, otBookingStatusCancelled, otBookingStatusRejected).stream()
                                .anyMatch(code -> code.equalsIgnoreCase(normalizedStatusCode)))
                    || (fromStatusCode.equalsIgnoreCase(otBookingStatusSentToOt)
                        && normalizedStatusCode.equalsIgnoreCase(otBookingStatusReceivedInOt)));
        if (!allowedTransition) {
            throw new SDDException("status", 400,
                    "Invalid OT booking status transition from "
                            + (fromStatusCode == null ? "null" : fromStatusCode) + " to " + normalizedStatusCode);
        }

        UserContext userContext = userContextService.getCurrentUserContext();
        String changedBy = userContext.getUserFullName();
        bookingStatusService.changeStatus(booking, toStatus, changedBy, remark);
        if(normalizedStatusCode.equals(otBookingStatusSentToOt))
        {
            Inpatient inpatient = inpatientRepository.getById(booking.getOtBookingRequest().getAdmissionId().getInpatientId());
            inpatient.setMasIpdInternalStatus(masIpdInternalStatusRepository.findByStatusCode("IOT"));
            inpatientRepository.save(inpatient);
        }
        return ResponseUtils.createSuccessResponse(
                "OT booking status updated to " + toStatus.getStatusCode(), new TypeReference<>() {});
    }

    @Transactional
    @Override
    public ApiResponse<OtTeamMemberResponse> saveOtTeamMember(OtTeamMemberRequest request) {
        OtBooking booking = otBookingRepository.findById(request.getOtBookingId())
                .orElseThrow(() -> new SDDException("otBookingId", 404, "OT booking not found"));
        UserContext userContext = userContextService.getCurrentUserContext();
        LocalDateTime now = LocalDateTime.now();
        List<OtTeamMemberDetailResponse> responses = new ArrayList<>();
        List<OtTeamMember> existingMembers = otTeamMemberRepository.findByOtBooking_OtBookingId(request.getOtBookingId());
        Set<Long> retainedMemberIds = new HashSet<>();

        for (OtTeamMemberDetailRequest detail : request.getTeamMembers()) {
            MasOtTeamRole role = masOtTeamRoleRepository.findById(detail.getOtTeamRoleId())
                    .orElseThrow(() -> new SDDException("otTeamRoleId", 404, "OT team role not found"));
            User user = userRepo.findById(detail.getUserId())
                    .orElseThrow(() -> new SDDException("userId", 404, "User not found"));

            OtTeamMember member = existingMembers.stream()
                    .filter(existing -> Objects.equals(existing.getOtTeamRole().getOtTeamRoleId(), detail.getOtTeamRoleId())
                            && Objects.equals(existing.getUser().getUserId(), detail.getUserId()))
                    .findFirst()
                    .orElseGet(OtTeamMember::new);

            member.setOtBooking(booking);
            member.setOtTeamRole(role);
            member.setUser(user);
            member.setIsPrimary(detail.getIsPrimary().toUpperCase(Locale.ROOT));
            member.setStatus("Y");
            member.setLastChgBy(userContext.getUserFullName());
            member.setLastChgDate(now);
            OtTeamMember savedMember = otTeamMemberRepository.save(member);
            retainedMemberIds.add(savedMember.getOtTeamMemberId());
            responses.add(otTeamMemberMapper.toResponse(savedMember));
        }

        for (OtTeamMember existing : existingMembers) {
            if ("Y".equalsIgnoreCase(existing.getStatus()) && !retainedMemberIds.contains(existing.getOtTeamMemberId())) {
                existing.setStatus("N");
                existing.setLastChgBy(userContext.getUserFullName());
                existing.setLastChgDate(now);
                otTeamMemberRepository.save(existing);
            }
        }
        OtTeamMemberResponse response = new OtTeamMemberResponse();
        response.setOtBookingId(booking.getOtBookingId());
        response.setTeamMembers(responses);
        return ResponseUtils.createSuccessResponse(response, new TypeReference<>() {});
    }

    @Override
    public ApiResponse<OtTeamMemberResponse> getOtTeamMembers(Long otBookingId) {
        List<OtTeamMemberDetailResponse> members = otTeamMemberRepository
                .findActiveTeamMembersByBookingId(otBookingId)
                .stream().map(otTeamMemberMapper::toResponse).toList();
        OtTeamMemberResponse response = new OtTeamMemberResponse();
        response.setOtBookingId(otBookingId);
        response.setTeamMembers(members);
        return ResponseUtils.createSuccessResponse(response, new TypeReference<>() {});
    }

    private void saveOrUpdateOtDetails(OtBookingRequestHd hd, List<OtBookingRequestDtDto> requestDetails) {

        log.info("Saving OT details for Header ID: {}",hd.getOtBookingRequestId());

        if (requestDetails == null) {
            requestDetails = Collections.emptyList();
        }

        // Existing DB details
        List<OtBookingRequestDt> existingDetails = dtRepository.findByOtBookingRequest(hd);

        Map<Long, OtBookingRequestDt> existingMap =
                existingDetails.stream()
                        .filter(Objects::nonNull)
                        .filter(dt -> dt.getOtBookingRequestDtId() != null)
                        .collect(Collectors.toMap(
                                OtBookingRequestDt::getOtBookingRequestDtId,
                                Function.identity()
                        ));

        Set<Long> requestDetailIds = new HashSet<>();
        List<OtBookingRequestDt> detailsToSave = new ArrayList<>();
        long sequence = 1;
        for (OtBookingRequestDtDto dto : requestDetails) {
            if (dto == null) {
                continue;
            }
            OtBookingRequestDt dt;
            // ================= UPDATE =================
            if (dto.getOtBookingRequestDtId() != null) {
                dt = existingMap.get(dto.getOtBookingRequestDtId());
                if (dt == null) {
                    throw new SDDException(
                            "otBookingDetail",
                            404,
                            "OT Booking Detail not found with ID: "
                                    + dto.getOtBookingRequestDtId()
                    );
                }

                requestDetailIds.add(dto.getOtBookingRequestDtId());
            }
            // ================= CREATE =================
            else {
                dt = new OtBookingRequestDt();
                dt.setOtBookingRequest(hd);
            }
            // ================= MAP DATA =================
            dt.setOtBookingRequest(hd);
            dt.setSurgeryId(masSurgeryRepository.findById(dto.getSurgeryId()).orElseThrow());
            dt.setSurgeryTypeId(masSurgeryTypeRepository.findById(dto.getSurgeryTypeId()).orElseThrow());
            dt.setSequenceNo(sequence++);
            dt.setExpectedDurationMin(dto.getExpectedDurationMin());
            dt.setStatus(AppConstants.STATUS_N);
            dt.setLastChgBy(dto.getLastChgBy());
            dt.setLastChgDate(LocalDateTime.now());
            detailsToSave.add(dt);
        }
        // ================= SAVE =================
        if (!detailsToSave.isEmpty()) {
            dtRepository.saveAll(detailsToSave);
            log.info(
                    "Saved {} OT booking details for Header ID: {}",
                    detailsToSave.size(),
                    hd.getOtBookingRequestId()
            );
        }

        // ================= DELETE REMOVED DETAILS =================

        List<OtBookingRequestDt> detailsToDelete =
                existingDetails.stream()
                        .filter(existing ->
                                existing.getOtBookingRequestDtId() != null
                                        && !requestDetailIds.contains(
                                        existing.getOtBookingRequestDtId()
                                )
                        )
                        .toList();

        if (!detailsToDelete.isEmpty()) {
            dtRepository.deleteAll(detailsToDelete);
            log.info(
                    "Deleted {} removed OT booking details for Header ID: {}",
                    detailsToDelete.size(),
                    hd.getOtBookingRequestId()
            );
        }
    }
    private ActiveAdmissionOtResponse mapActiveAdmissionOtResponse(
            ActiveAdmissionOtProjection projection) {

        ActiveAdmissionOtResponse response = new ActiveAdmissionOtResponse();

        response.setInpatientId(projection.getInpatientId());
        response.setVisitId(projection.getVisitId());
        response.setPatientId(projection.getPatientId());
        response.setPatientName(projection.getPatientName());
        response.setUhid(projection.getUhid());
        response.setAge(projection.getAge());
        response.setGenderId(projection.getGenderId());
        response.setGender(projection.getGender());
        response.setMobileNo(projection.getMobileNo());
        response.setAdmissionNo(projection.getAdmissionNo());
        response.setWardId(projection.getWardId());
        response.setWard(projection.getWard());
        response.setRooId(projection.getRooId());
        response.setRoom(projection.getRoom());
        response.setBedId(projection.getBedId());
        response.setBed(projection.getBed());
        response.setDiagnosis(projection.getDiagnosis());
        response.setAdmissionDateTime(projection.getAdmissionDateTime());
        response.setDoctorName(projection.getDoctorName());

        return response;
    }

    @Transactional
    @Override
    public void deleteOtBookingRequest(
            Long otBookingRequestId,
            Long patientId,
            Long visitId
    ) {

        if (otBookingRequestId == null) {
            throw new SDDException(
                    "otBookingRequestId",
                    400,
                    "OT booking request ID is required"
            );
        }

        if (patientId == null || visitId == null) {
            throw new SDDException(
                    "patientVisit",
                    400,
                    "Patient ID and Visit ID are required"
            );
        }

        OtBookingRequestHd otBooking = hdRepository
                .findById(otBookingRequestId)
                .orElseThrow(() -> new SDDException(
                        "otBooking",
                        404,
                        "OT booking request not found for ID: " + otBookingRequestId
                ));

        if (otBooking.getRequestSource() == null
                || !otBooking.getRequestSource().equalsIgnoreCase("OPD")) {

            throw new SDDException(
                    "otBooking",
                    400,
                    "Only OPD OT bookings can be deleted"
            );
        }

        if (otBooking.getPatientId() == null
                || !patientId.equals(otBooking.getPatientId().getId())) {

            throw new SDDException(
                    "patientId",
                    400,
                    "OT booking does not belong to this patient"
            );
        }

        if (otBooking.getVisitId() == null
                || !visitId.equals(otBooking.getVisitId())) {

            throw new SDDException(
                    "visitId",
                    400,
                    "OT booking does not belong to this visit"
            );
        }

        dtRepository.deleteByBookingId(otBookingRequestId);

        hdRepository.delete(otBooking);
    }
}
