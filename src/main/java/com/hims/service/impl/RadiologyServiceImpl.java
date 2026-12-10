package com.hims.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.hims.constants.AppConstants;
import com.hims.constants.NotificationType;
import com.hims.constants.SMSTemplate;
import com.hims.dto.Hl7OrderRequest;
import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.exception.SDDException;
import com.hims.helperUtil.HelperUtils;
import com.hims.projection.RadiologyProjection;
import com.hims.request.*;
import com.hims.response.*;
import com.hims.service.BillingService;
import com.hims.service.Dcm4cheeHl7Service;
import com.hims.service.Dcm4cheeMwlCompletionService;
import com.hims.service.RadiologyService;
import com.hims.service.TransactionSequenceService;
import com.hims.service.UserContextService;
import com.hims.utils.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.hims.helperUtil.ConverterUtils.ageCalculator;

@Service
public class RadiologyServiceImpl implements RadiologyService {
    @Autowired
    RandomNumGenerator randomNumGenerator;
    private static final Logger log = LoggerFactory.getLogger(RadiologyServiceImpl.class);
    @Autowired
    AuthUtil authUtil;
    @Autowired
    UserContextService userContextService;
    @Autowired
    PatientServiceImpl patientService;
    @Autowired
    MasHospitalRepository masHospitalRepository;
    @Autowired
    VisitRepository visitRepository;
    @Autowired
    MasDepartmentRepository masDepartmentRepository;
    @Autowired
    MasServiceCategoryRepository masServiceCategoryRepository;
    @Autowired
    RadOrderHdRepository radOrderHdRepository;
    @Autowired
    RadOrderDtRepository radOrderDtRepository;

    @Autowired
    private BillingService billingService;

    @Value("${serviceCategoryRad}")
    private String serviceCategoryRad;

    @Value("${app.radiologyDepartment}")
    private Long radiologyDepartment;

    @Autowired
    LabRegistrationServicesImpl labRegistrationServices;
    @Autowired
    BillingHeaderRepository billingHeaderRepository;
    @Autowired
    DgMasInvestigationRepository dgMasInvestigationRepository;
    @Autowired
    BillingDetailRepository billingDetailRepository;
    @Autowired
    PatientRepository patientRepository;
    @Autowired
    MasGenderRepository masGenderRepository;
    @Autowired
    MasRelationRepository masRelationRepository;
    @Autowired
    DgInvestigationPackageRepository dgInvestigationPackageRepository;
    @Autowired
    PackageInvestigationMappingRepository packageInvestigationMappingRepository;
    @Autowired
    PaymentDetailRepository paymentDetailRepository;
    @Autowired
    private RadStudyReportRepository radStudyReportRepository;
    @Autowired
    private PacsHmisStudyRepository pacsHmisStudyRepository;
    @Autowired
    private Dcm4cheeHl7Service dcm4cheeHl7Service;
    @Autowired
    private Dcm4cheeMwlCompletionService dcm4cheeMwlCompletionService;
    @Autowired
    private TransactionSequenceService transactionSequenceService;

    @Autowired
    private HelperUtils helperUtils;

    @Autowired
    private  SMSUtility smsUtility;

    @Autowired
    private ApplicationEventPublisher eventPublisher;


    @Override
    @Transactional(rollbackFor = Exception.class)
    public ApiResponse<LabRadiologyRegistrationResponse> registerPatientWithInv(PatientRequest patient, List<LabInvestigationReq> radInvestigationReq) {
        log.info("Starting lab registration process");
        LabRadiologyRegistrationResponse response=new LabRadiologyRegistrationResponse();
        User currentUser = userContextService.getCurrentUser();
        Optional<Patient> existingPatient = patientRepository.findByUniqueCombination(
                patient.getPatientFn(),
                patient.getPatientLn(),
                (masGenderRepository.findById(patient.getPatientGenderId())).get(),
                patient.getPatientDob() != null ? patient.getPatientDob() : null,
                patient.getPatientAge(),
                patient.getPatientMobileNumber(),
                (masRelationRepository.findById(patient.getPatientRelationId())).get());
        if (existingPatient.isPresent()) {
            response.setMsg("Patient already Registered");
            return ResponseUtils.createFailureResponse(response, new TypeReference<>() {
                    },
                    "Patient already Registered", 500);
        }
        Patient savedPatient = patientService.savePatient(patient,false);
        response.setPatientId(savedPatient.getId());
        Long departmentId = authUtil.getCurrentDepartmentId();
        MasHospital masHospital = masHospitalRepository
                .findById(currentUser.getHospital().getId())
                .orElseThrow(() -> {
                    log.error("Invalid hospital ID");
                    return new IllegalArgumentException("Invalid hospital ID");
                });
        Long existingTokens = visitRepository.countTokensForToday(currentUser.getHospital().getId(), departmentId);
        MasDepartment department = masDepartmentRepository.findById(departmentId)
                .orElseThrow(() -> {
                    log.error("Invalid department ID: {}", departmentId);
                    return new IllegalArgumentException("Invalid department ID: " + departmentId);
                });
        try {
            Visit visit = new Visit();
            visit.setPatient(savedPatient);
            visit.setVisitStatus("n");
            visit.setBillingStatus("n");
            visit.setHospital(masHospital);
            visit.setTokenNo(existingTokens + 1);
            visit.setVisitDate(HMISUtil.getCurrentLocalDateTime());
            visit.setLastChgDate(HMISUtil.getCurrentLocalDateTime());
            visit.setDepartment(department);
            visit.setDisplayPatientStatus("wp");
            Visit savedVisit = visitRepository.save(visit);
            log.info("Visit saved successfully, VisitId={}", savedVisit.getId());

            // Validate all investigation appointment dates
            for (LabInvestigationReq inv : radInvestigationReq) {
                if (inv.getAppointmentDate() == null) {
                    log.error("Appointment date missing for investigationId={}", inv.getId());
                    throw new IllegalArgumentException("Investigation appointment date must not be null for investigationId: " + inv.getId());
                }
            }
            // Group investigations by appointment date (safely)
            Map<LocalDate, List<LabInvestigationReq>> grouped = radInvestigationReq.stream()
                    .filter(req -> req.getAppointmentDate() != null)
                    .collect(Collectors.groupingBy(LabInvestigationReq::getAppointmentDate));
            log.info("Investigations grouped by appointment date");
            for (Map.Entry<LocalDate, List<LabInvestigationReq>> entry : grouped.entrySet()) {
                LocalDate date = entry.getKey();
                List<LabInvestigationReq> investigations = entry.getValue();
                log.info("Processing appointmentDate={}, investigationCount={}",
                        date, investigations.size());
                BigDecimal sum=BigDecimal.ZERO;
                BigDecimal tax=BigDecimal.ZERO;
                BigDecimal disc=BigDecimal.ZERO;

                MasServiceCategory servCat = masServiceCategoryRepository.findByServiceCateCode(serviceCategoryRad);
                for(LabInvestigationReq inves:investigations){
                    // if(inves.isCheckStatus()){
                    sum=sum.add(inves.getActualAmount());
                    disc=disc.add(inves.getDiscountedAmount());
                    if(servCat.getGstApplicable()){
                        tax=tax.add(BigDecimal.valueOf(servCat.getGstPercent()).multiply(inves.getActualAmount()).subtract(inves.getDiscountedAmount()).divide(BigDecimal.valueOf(100)));
                    }
                    // }
                }
                log.debug("Calculated Amounts => Sum={}, Discount={}, Tax={}", sum, disc, tax);
                System.out.println();

                RadOrderHd hd = new RadOrderHd();
                hd.setAppointmentDate(date);
                hd.setPaymentStatus("n");
                hd.setOrderDate(LocalDate.now());
                hd.setOrderTime(HMISUtil.getCurrentLocalDateTime());
                hd.setPatient(savedPatient);
                hd.setVisit(savedVisit);
                hd.setDepartment(department);
                hd.setHospital(masHospital);
                hd.setLastChgBy(currentUser.getFirstName()+" "+currentUser.getLastName());
                hd.setCreatedBy(currentUser.getFirstName()+ " "+currentUser.getLastName());
                RadOrderHd savedHd = radOrderHdRepository.save(hd);
                log.info("Order Header saved, OrderHdId={}", savedHd.getId());
                BillingHeader headerId=new BillingHeader();
                headerId = BillingHeaderDataSave(savedHd, savedVisit, currentUser,sum,tax,disc);
                response.setBillinghdId(headerId.getId());
                savedVisit.setBillingHd(headerId);
                visitRepository.save(savedVisit);
                log.info("Billing Header created, BillingHdId={}", headerId.getId());


//                res.setBillinghdId(headerId.getId().toString());
                // }

                for (LabInvestigationReq inv : investigations) {
                    //check, type= "i"  for  investigation   and  "p"  for packeg to differenciate
                    if (inv.getType().equalsIgnoreCase("i")) {
                        if (inv.getId() == null) {
                            throw new IllegalArgumentException("Investigation ID must not be null");
                        }
                        DgMasInvestigation invEntity =
                                dgMasInvestigationRepository.findById(inv.getId())
                                        .orElseThrow(() -> {
                                            log.error("Invalid investigation ID={}", inv.getId());
                                            return new IllegalArgumentException(
                                                    "Invalid Investigation ID: " + inv.getId());
                                        });
                        RadOrderDt dt = new RadOrderDt();
                        dt.setOrderAccessionNo(randomNumGenerator.generateOrderNumber("RAD",true,true));
                        dt.setRadOrderhd(savedHd);
                        dt.setInvestigation(invEntity);
                        dt.setSubChargecode(invEntity.getSubChargeCodeId());
                        dt.setAppointmentDate(inv.getAppointmentDate());
                        dt.setLastChgBy(currentUser.getFirstName()+" "+currentUser.getLastName());
                        dt.setCreatedby(currentUser.getFirstName()+" "+currentUser.getLastName());
                        dt.setBillingStatus("n");
                        dt.setBillingHd(headerId);
                        dt.setStudyStatus("n");
                        dt.setReportStatus("n");
                        dt.setHl7MwlStatus("n");
                        dt.setPacsCompletionStatus("n");
                        dt.setOrderStatus("y");
                        RadOrderDt savedDt = radOrderDtRepository.save(dt);
                        BillingDetaiDataSave(headerId, savedDt, inv);
//                        savedDt.setBillingHd();
                        log.debug("Investigation OrderDt saved, OrderDtId={}",
                                savedDt.getId());
                    }
                    else {
                        DgInvestigationPackage pkgObj = dgInvestigationPackageRepository.findById(inv.getId()).get();
                        List<PackageInvestigationMapping> mappings = packageInvestigationMappingRepository.findByPackageId(pkgObj);
                        for (PackageInvestigationMapping map : mappings) {
                            DgMasInvestigation investId = map.getInvestId();
                            RadOrderDt dt = new RadOrderDt();
                            dt.setRadOrderhd(savedHd);
                            dt.setInvestigation(investId);
                            dt.setOrderAccessionNo(randomNumGenerator.generateOrderNumber("RAD",true,true));
                            dt.setSubChargecode(investId.getSubChargeCodeId());
                            dt.setPackageId(pkgObj);
                            dt.setAppointmentDate(inv.getAppointmentDate());
                            dt.setLastChgBy(currentUser.getFirstName()+" "+currentUser.getLastName());
                            dt.setCreatedby(currentUser.getFirstName()+" "+currentUser.getLastName());
                            dt.setBillingStatus("n");
                            dt.setOrderStatus("y");
                            dt.setBillingHd(headerId);
                            RadOrderDt savedDt = radOrderDtRepository.save(dt);
                        }
                        BillingDetailPackageSave(headerId, pkgObj, inv);
                    }
                }
            }
            response.setMsg("Success");

            return ResponseUtils.createSuccessResponse(response, new TypeReference<>() {});
        }
        catch (SDDException e) {
            log.error("SDDException occurred", e);
            e.printStackTrace();
            return ResponseUtils.createFailureResponse(null, new TypeReference<>() {}, e.getMessage(), e.getStatus());
        }
        catch (Exception e) {
            log.error("Unexpected error during lab registration", e);
            e.printStackTrace(); // log exception for debugging
            return ResponseUtils.createFailureResponse(null, new TypeReference<>() {}, "Internal Server Error", 500);
        }


    }


    private LabRadioCalculateAmountDTO calculateAmount(List<LabRadioInvestigationRequest> list, MasServiceCategory cat) {
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal discount = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;

        for (LabRadioInvestigationRequest i : list) {
            total = total.add(i.getActualAmount());
            discount = discount.add(i.getDiscountedAmount());

            if (cat != null && cat.getGstApplicable()) {
                BigDecimal net = i.getActualAmount()
                        .subtract(i.getDiscountedAmount());

                tax = tax.add(
                        net.multiply(BigDecimal.valueOf(cat.getGstPercent()))
                                .divide(BigDecimal.valueOf(100))
                );
            }
        }

        return new LabRadioCalculateAmountDTO(total, discount, tax);
    }

    private BillingHeader BillingHeaderDataSave(RadOrderHd hdId, Visit vId, User currentUser, BigDecimal sum, BigDecimal tax, BigDecimal disc) {
        BillingHeader billingHeader = new BillingHeader();
        String orderNum = labRegistrationServices.createInvoices();
        billingHeader.setBillNo(orderNum);// Auto generated
        billingHeader.setPatient(vId.getPatient());
        billingHeader.setVisit(vId);
        billingHeader.setPatientDisplayName(vId.getPatient().getFullName());
        LocalDate dob =  vId.getPatient().getPatientDob();//get DOB from Patient table and calculate age
        billingHeader.setPatientAge(ageCalculator(dob));
        billingHeader.setPatientGender(vId.getPatient().getPatientGender().getGenderName());
        billingHeader.setPatientAddress(vId.getPatient().getPatientAddress1());
        billingHeader.setHospital(currentUser.getHospital());
        billingHeader.setHospitalName(vId.getPatient().getPatientHospital().getHospitalName());
        billingHeader.setHospitalAddress(vId.getHospital().getAddress());
        billingHeader.setHospitalMobileNo(vId.getHospital().getContactNumber());  //column is not exist in Patient table
        billingHeader.setHospitalGstin(vId.getHospital().getGstnNo());  //column is not exist in Patient table
        billingHeader.setServiceCategory(masServiceCategoryRepository.findByServiceCateCode(serviceCategoryRad));  ///for which table
        billingHeader.setReferredBy(vId.getDoctorName());//few doute
        billingHeader.setBillingDate(HMISUtil.getCurrentLocalDateTime());
        billingHeader.setPaymentStatus("n");
        billingHeader.setVisit(vId);
        billingHeader.setRadOrderHd(hdId);
        billingHeader.setTotalAmount(sum);
        billingHeader.setDiscountAmount(disc);
        billingHeader.setNetAmount(sum.subtract(disc).add(tax));
        billingHeader.setTaxTotal(tax);
        //billingHeader.setDiscount();//id is Pass
        //billingHeader.setDiscountAmount(BigDecimal.valueOf(labReq.getDiscountAmount()));
        billingHeader.setCreatedBy(currentUser.getFirstName()+" "+currentUser.getLastName());
        billingHeader.setBillDate(HMISUtil.getCurrentLocalDateTime());
        billingHeader.setUpdatedAt(HMISUtil.getCurrentLocalDateTime());
        return  billingHeaderRepository.save(billingHeader);
    }

    private BillingDetail  BillingDetaiDataSave(BillingHeader bhdId, RadOrderDt dtId, LabInvestigationReq investigation){
        ///  Billing details
        BillingDetail billingDetail = new BillingDetail();
        billingDetail.setBillingHd(bhdId);
        billingDetail.setBillHd(bhdId);
        billingDetail.setServiceCategory(masServiceCategoryRepository.findByServiceCateCode(serviceCategoryRad));//pass from property file

        billingDetail.setItemName(dtId.getInvestigation().getInvestigationName()) ;  // investigation or packeg  name to be store
        billingDetail.setQuantity(1);//default
        billingDetail.setInvestigation(dtId.getInvestigation());
        billingDetail.setPackageField(dtId.getPackageId());
        billingDetail.setCreatedDt(OffsetDateTime.now());
        billingDetail.setUpdatedDt(OffsetDateTime.now());
        billingDetail.setCreatedAt(Instant.now());
        billingDetail.setQuantity(1);
        billingDetail.setBasePrice(investigation.getActualAmount());
        billingDetail.setDiscount(investigation.getDiscountedAmount());
        billingDetail.setTariff(investigation.getActualAmount());
        // billingDetail.setAmountAfterDiscount(BigDecimal.valueOf(investigation.getActualAmount()));
        billingDetail.setAmountAfterDiscount(investigation.getActualAmount().subtract(investigation.getDiscountedAmount()));

        MasServiceCategory sevcat = masServiceCategoryRepository.findByServiceCateCode(serviceCategoryRad);
        BigDecimal tax=BigDecimal.ZERO;
        if(sevcat.getGstApplicable()){
            /// tax=BigDecimal.valueOf(sevcat.getGstPercent()).multiply(BigDecimal.valueOf(investigation.getActualAmount())).divide(BigDecimal.valueOf(100));
            tax=BigDecimal.valueOf(sevcat.getGstPercent()).multiply(investigation.getActualAmount()).subtract(investigation.getDiscountedAmount()).divide(BigDecimal.valueOf(100));
        }
        billingDetail.setTaxAmount(tax);
        billingDetail.setTaxPercent(BigDecimal.valueOf(sevcat.getGstPercent()));
        billingDetail.setNetAmount(billingDetail.getAmountAfterDiscount().add(billingDetail.getTaxAmount()));
        billingDetail.setTotal(billingDetail.getNetAmount());
        billingDetail.setPaymentStatus("n");

        //not null column
        // billingDetail.setDetailId();
        // billingDetail.setChargeCost();
        // billingDetail.setOpdService(getOpdService().getId());
        ///calculation
        return  billingDetailRepository.save(billingDetail);
    }

    private BillingDetail  BillingDetailPackageSave(BillingHeader bhdId, DgInvestigationPackage dtId, LabInvestigationReq investigation){
        ///  Billing details
        BillingDetail billingDetail = new BillingDetail();
        billingDetail.setBillingHd(bhdId);
        billingDetail.setBillHd(bhdId);
        billingDetail.setServiceCategory(masServiceCategoryRepository.findByServiceCateCode(serviceCategoryRad));//pass from property file.

        billingDetail.setItemName(dtId.getPackName()) ;  // investigation or packeg  name to be store
        billingDetail.setQuantity(1);//default
        billingDetail.setInvestigation(null);
        billingDetail.setPackageField(dtId);
        billingDetail.setCreatedDt(OffsetDateTime.now());
        billingDetail.setUpdatedDt(OffsetDateTime.now());
        billingDetail.setCreatedAt(Instant.now());
        billingDetail.setQuantity(1);
        billingDetail.setBasePrice(investigation.getActualAmount());
        billingDetail.setDiscount(investigation.getDiscountedAmount());
        billingDetail.setTariff(investigation.getActualAmount());
        // billingDetail.setAmountAfterDiscount(BigDecimal.valueOf(investigation.getActualAmount()));
        billingDetail.setAmountAfterDiscount(investigation.getActualAmount().subtract(investigation.getDiscountedAmount()));

        MasServiceCategory sevcat = masServiceCategoryRepository.findByServiceCateCode(serviceCategoryRad);
        BigDecimal tax=BigDecimal.ZERO;
        if(sevcat.getGstApplicable()){
            /// tax=BigDecimal.valueOf(sevcat.getGstPercent()).multiply(BigDecimal.valueOf(investigation.getActualAmount())).divide(BigDecimal.valueOf(100));
            tax=BigDecimal.valueOf(sevcat.getGstPercent()).multiply(investigation.getActualAmount()).subtract(investigation.getDiscountedAmount()).divide(BigDecimal.valueOf(100));
        }
        billingDetail.setTaxAmount(tax);
        billingDetail.setTaxPercent(BigDecimal.valueOf(sevcat.getGstPercent()));
        billingDetail.setNetAmount(billingDetail.getAmountAfterDiscount().add(billingDetail.getTaxAmount()));
        billingDetail.setTotal(billingDetail.getNetAmount());
        billingDetail.setPaymentStatus("n");

        //not null column
        // billingDetail.setDetailId();
        // billingDetail.setChargeCost();
        // billingDetail.setOpdService(getOpdService().getId());
        ///calculation
        return  billingDetailRepository.save(billingDetail);
    }



    @Transactional(rollbackFor = Exception.class)
    public ApiResponse<LabRadiologyRegistrationResponse> registerAndBookingRadiology(
            PatientRequest patient,
            List<LabRadioInvestigationRequest> investigationReq) {

        if (patient == null || investigationReq == null || investigationReq.isEmpty()) {
            throw new IllegalArgumentException("Patient and investigations are required");
        }

        log.info("Starting radiology registration for patient: {}", patient.getPatientFn());

        Optional<Patient> existingPatient = patientRepository.findByUniqueCombination(
                patient.getPatientFn(), patient.getPatientLn(), null,
                patient.getPatientDob(), patient.getPatientAge(),
                patient.getPatientMobileNumber(), null
        );

        if (existingPatient.isPresent()) {
            throw new SDDException("patient", 409, "Patient already registered");
        }

        MasServiceCategory serviceCategory = masServiceCategoryRepository.findByServiceCateCode(serviceCategoryRad);

        if (serviceCategory == null) {
            throw new IllegalArgumentException("Invalid service category");
        }

//        UserContext userContext = userContextService.getCurrentUserContext();
        UserContext userContext = userContextService.getCurrentUserContext();
        String userName = userContext.getUserFullName();

        List<Long> investigationIds = new ArrayList<>();
        List<Long> packageIds = new ArrayList<>();

        for (LabRadioInvestigationRequest i : investigationReq) {
            if (AppConstants.INVESTIGATION.toLowerCase().equalsIgnoreCase(i.getType())) {
                investigationIds.add(i.getId());
            } else if (AppConstants.PACKAGE.toLowerCase().equalsIgnoreCase(i.getType())) {
                packageIds.add(i.getId());
            } else {
                throw new SDDException("type", 400, "Invalid investigation type");
            }
        }

        Map<Long, DgMasInvestigation> investigationsMap =
                investigationIds.isEmpty()
                        ? new HashMap<>()
                        : dgMasInvestigationRepository.findAllById(investigationIds)
                        .stream()
                        .collect(Collectors.toMap(DgMasInvestigation::getInvestigationId, Function.identity()));

        Map<Long, DgInvestigationPackage> packagesMap =
                packageIds.isEmpty()
                        ? new HashMap<>()
                        : dgInvestigationPackageRepository.findAllById(packageIds)
                        .stream()
                        .collect(Collectors.toMap(DgInvestigationPackage::getPackId, Function.identity()));

        Map<Long, List<PackageInvestigationMapping>> packageMappingsMap =
                packageIds.isEmpty()
                        ? new HashMap<>()
                        : packageInvestigationMappingRepository
                        .findByPackageIdIn(new ArrayList<>(packagesMap.values()))
                        .stream()
                        .collect(Collectors.groupingBy(m -> m.getPackageId().getPackId()));

        try {

            LabRadiologyRegistrationResponse response = new LabRadiologyRegistrationResponse();

            Patient savedPatient = patientService.savePatient(patient, false);

            if (savedPatient == null) {
                throw new SDDException("patient", 500, "Failed to save patient");
            }

            boolean radBillingEnabled =
                    savedPatient.getPatientHospital() != null
                            && AppConstants.STATUS_Y.equalsIgnoreCase(savedPatient.getPatientHospital().getRadioBilling());

            Visit visit = createVisitForLabRadio(savedPatient, radiologyDepartment);

            Map<LocalDate, List<LabRadioInvestigationRequest>> groupedByDate =
                    investigationReq.stream()
                            .filter(i -> i.getAppointmentDate() != null)
                            .collect(Collectors.groupingBy(LabRadioInvestigationRequest::getAppointmentDate));

            List<LabRadiologyRegistrationResponse.BillingDto> billingDtoList = new ArrayList<>();

            for (Map.Entry<LocalDate, List<LabRadioInvestigationRequest>> entry : groupedByDate.entrySet()) {

                LocalDate date = entry.getKey();
                List<LabRadioInvestigationRequest> investigations = entry.getValue();

                LabRadioCalculateAmountDTO amount = calculateAmount(investigations, serviceCategory);

                RadOrderHd orderHd =saveRadOrderHeader(savedPatient, visit, date, userName, radBillingEnabled);

                if (orderHd == null) {
                    throw new SDDException("RadOrderHeader", 500, "Failed to create order header");
                }

                BillingHeader billing = billingService.saveBillingHeaderIfEnabled(
                        radBillingEnabled, orderHd, visit, userContext,
                        amount.getTotal(), amount.getTax(), amount.getDiscount(),
                        serviceCategoryRad, true
                );

                if (radBillingEnabled) {
                    response.setBillinghdId(billing.getId());
                    collectBillingDtos(investigations, billing, billingDtoList);
                }

                for (LabRadioInvestigationRequest inv : investigations) {

                    if (AppConstants.INVESTIGATION.toLowerCase().equalsIgnoreCase(inv.getType())) {

                        DgMasInvestigation entity = investigationsMap.get(inv.getId());
                        if (entity == null) {
                            log.warn("Investigation not found with ID: {}", inv.getId());
                            continue;
                        }

                        saveRadOrderDetail(orderHd, billing, inv, entity, serviceCategoryRad);

                    } else if (AppConstants.PACKAGE.toLowerCase().equalsIgnoreCase(inv.getType())) {

                        DgInvestigationPackage pkg = packagesMap.get(inv.getId());
                        if (pkg == null) {
                            log.warn("Package not found with ID: {}", inv.getId());
                            continue;
                        }

                        List<PackageInvestigationMapping> mappings =
                                packageMappingsMap.getOrDefault(inv.getId(), new ArrayList<>());

                        for (PackageInvestigationMapping map : mappings) {
                            saveRadOrderDetailForPackage(
                                    orderHd, billing, inv, map.getInvestId(), pkg, serviceCategoryRad
                            );
                        }
                    }
                }
            }

            response.setPatientId(savedPatient.getId());
            response.setBillingHdIds(billingDtoList);
            response.setMsg("Success");

            return ResponseUtils.createSuccessResponse(response, new TypeReference<>() {});

        } catch (Exception e) {
            log.error("Unexpected error in radiology registration", e);
            throw new SDDException(500, "Error while processing radiology booking");
        }
    }

    public Visit createVisitForLabRadio(Patient patient,Long department) {
        User user = userContextService.getCurrentUser();
        MasHospital hospital = masHospitalRepository.findById(user.getHospital().getId()).orElseThrow(() -> new RuntimeException("Invalid hospital"));
        return createVisitForLabRadio(patient, department, hospital);
    }

    private Visit createVisitForLabRadio(Patient patient, Long department, MasHospital hospital) {
        return createVisitForLabRadio(patient, department, hospital, null);
    }

    private Visit createVisitForLabRadio(Patient patient, Long department, MasHospital hospital, LocalDate visitDate) {
        MasDepartment dept = masDepartmentRepository.findById(department).orElseThrow(() -> new RuntimeException("Invalid department"));
        Long token = visitDate == null
                ? visitRepository.countTokensForToday(hospital.getId(), dept.getId())
                : visitRepository.countTokensForDate(hospital.getId(), dept.getId(), visitDate);
        Visit visit = new Visit();
        visit.setPatient(patient);
        visit.setVisitStatus(AppConstants.VISIT_STATUS_PENDING.toLowerCase());
        visit.setBillingStatus(AppConstants.PAYMENT_NOT_PAID.toLowerCase());
        visit.setHospital(hospital);
        visit.setTokenNo(token + 1);
        visit.setDepartment(dept);
        visit.setVisitDate(visitDate == null
                ? HMISUtil.getCurrentLocalDateTime()
                : visitDate.atStartOfDay());
        visit.setLastChgDate(HMISUtil.getCurrentLocalDateTime());
        visit.setDisplayPatientStatus("wp");

        String visitType = helperUtils.getVisitTypeForFollowUpOrNew(patient.getId());
        visit.setVisitType(visitType);


        return visitRepository.save(visit);
    }

    /**
     * Collects billing DTOs for investigations with check status true
     */
    private void collectBillingDtos(List<LabRadioInvestigationRequest> investigations,
            BillingHeader billing, List<LabRadiologyRegistrationResponse.BillingDto> billingDtoList) {
        investigations.stream()
                .filter(inv -> Boolean.TRUE.equals(inv.getCheckStatus()))
                .forEach(inv -> {
                    LabRadiologyRegistrationResponse.BillingDto dto = 
                            new LabRadiologyRegistrationResponse.BillingDto();
                    dto.setBillingHdId(billing.getId().toString());
                    dto.setInvestigationId(inv.getId().toString());
                    dto.setInvestigationAmount(inv.getActualAmount());
                    billingDtoList.add(dto);
                });
    }
    
    /**
     * Optimized order details save with batch operations and pre-fetched data
     */
    private void saveOrderDetailsOptimized(
            RadOrderHd hd,
            BillingHeader billing,
            List<LabRadioInvestigationRequest> investigations,
            String userName,
            User user,
            Map<Long, DgMasInvestigation> investigationsMap,
            Map<Long, DgInvestigationPackage> packagesMap,
            Map<Long, List<PackageInvestigationMapping>> packageMappingsMap) {

        List<RadOrderDt> orderDetailsToSave = new ArrayList<>();

        for (LabRadioInvestigationRequest inv : investigations) {

            if (AppConstants.INVESTIGATION.toLowerCase()
                    .equalsIgnoreCase(inv.getType())) {

                DgMasInvestigation entity = investigationsMap.get(inv.getId());

                if (entity == null) {
                    log.warn("Investigation not found with ID: {}", inv.getId());
                    continue;
                }

                RadOrderDt dt = buildRadOrderDt(
                        hd,
                        billing,
                        inv,
                        entity.getSubChargeCodeId()
                );

                dt.setInvestigation(entity);

                orderDetailsToSave.add(dt);

                // Generate BillingDetail only when BillingHeader exists
                if (billing != null) {
                    billingService.saveBillingDetail(
                            billing,
                            dt,
                            inv.getActualAmount(),
                            BigDecimal.ZERO,
                            serviceCategoryRad,
                            true
                    );
                }

            } else if (AppConstants.PACKAGE.toLowerCase()
                    .equalsIgnoreCase(inv.getType())) {

                DgInvestigationPackage pkg = packagesMap.get(inv.getId());

                if (pkg == null) {
                    log.warn("Package not found with ID: {}", inv.getId());
                    continue;
                }

                List<PackageInvestigationMapping> mappings =
                        packageMappingsMap.getOrDefault(
                                inv.getId(),
                                new ArrayList<>()
                        );

                for (PackageInvestigationMapping map : mappings) {

                    DgMasInvestigation invest = map.getInvestId();

                    RadOrderDt dt = buildRadOrderDt(
                            hd,
                            billing,
                            inv,
                            invest.getSubChargeCodeId()
                    );

                    dt.setInvestigation(invest);
                    dt.setPackageId(pkg);

                    orderDetailsToSave.add(dt);

                    // Generate BillingDetail only when BillingHeader exists
                    if (billing != null) {
                        billingService.saveBillingDetailPackage(
                                billing,
                                pkg,
                                inv,
                                serviceCategoryRad
                        );
                    }
                }
            }
        }

        // Batch save all order details
        if (!orderDetailsToSave.isEmpty()) {
            radOrderDtRepository.saveAll(orderDetailsToSave);

            log.debug(
                    "Batch saved {} order details",
                    orderDetailsToSave.size()
            );
        }
    }
    
    /**
     * Builds a RadOrderDt entity with common fields
     */
    private RadOrderDt buildRadOrderDt(RadOrderHd hd, BillingHeader billing,
            LabRadioInvestigationRequest inv, MasSubChargeCode subChargeCode) {

        RadOrderDt dt = new RadOrderDt();
        dt.setRadOrderhd(hd);
        dt.setSubChargecode(subChargeCode);
        dt.setOrderAccessionNo(transactionSequenceService.generateTransactionNumber(HMISTransaction.RADIOLOGY_NO, hd.getHospital().getId()));
        dt.setAppointmentDate(inv.getAppointmentDate());
        dt.setBillingHd(billing);
        dt.setOrderStatus(AppConstants.STATUS_Y.toLowerCase());
        if(billing!=null){
            dt.setBillingStatus(AppConstants.PAYMENT_NOT_PAID.toLowerCase());
        }else{
            dt.setBillingStatus(AppConstants.PAYMENT_PAID.toLowerCase());
        }
        dt.setStudyStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setReportStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setHl7MwlStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setPacsCompletionStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setCreatedby(getCurrentUserName());
        dt.setLastChgBy(getCurrentUserName());
        return dt;
    }
    
    /**
     * Gets current user full name
     */
    private String getCurrentUserName() {
        UserContext userContext = userContextService.getCurrentUserContext();
        return userContext.getUserName() + " " + userContext.getUserName();
    }

    
    private RadOrderHd saveOrderHeader(Patient patient, Visit visit, LocalDate date, String userName,boolean radBillingEnabled) {
        RadOrderHd hd = new RadOrderHd();
        hd.setAppointmentDate(date);
        if(radBillingEnabled){
            hd.setPaymentStatus(AppConstants.PAYMENT_NOT_PAID.toLowerCase());
        }else{
            hd.setPaymentStatus(AppConstants.PAYMENT_PAID.toLowerCase());
        }
        hd.setOrderDate(LocalDate.now());
        hd.setOrderTime(HMISUtil.getCurrentLocalDateTime());
        hd.setPatient(patient);
        hd.setVisit(visit);
        hd.setDepartment(visit.getDepartment());
        hd.setHospital(visit.getHospital());
        hd.setCreatedBy(userName);
        hd.setLastChgBy(userName);
        return radOrderHdRepository.save(hd);
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public LabRadioUpdateResponse updatePatientDetailsAndBooking(LabRadioUpdateRequest request) {

        if (request == null || (request.getPatient() == null && request.getPatientId() == null)) {
            throw new SDDException("patient", 400, "Patient data is required");
        }

        log.info("Starting patient update and radiology booking for patient ID: {}",
            request.getPatientId() != null ? request.getPatientId() : request.getPatient().getId());

        Patient patient = request.getPatientId() != null
            ? patientRepository.findById(request.getPatientId())
            .orElseThrow(() -> new SDDException("patient", 404,
                "Patient not found with id: " + request.getPatientId()))
            : patientService.updatePatientDetails(request.getPatient(), true);

        if (patient == null) {
            throw new SDDException("patient", 500, "Failed to update patient");
        }

        List<LabRadioInvestigationRequest> investigations = request.getInvestigationReq();

        if (investigations == null || investigations.isEmpty()) {
            return new LabRadioUpdateResponse(null, null, "Patient updated successfully");
        }

        if (investigations.stream().anyMatch(inv -> inv == null || inv.getAppointmentDate() == null)) {
            throw new SDDException("appointmentDate", 400,
                    "Appointment date is required for every investigation");
        }
        LocalDate visitDate = investigations.stream()
                .map(LabRadioInvestigationRequest::getAppointmentDate)
                .min(LocalDate::compareTo)
                .orElseThrow(() -> new SDDException("appointmentDate", 400,
                        "Appointment date is required for every investigation"));

        Long hospitalId = request.getPatient() != null ? request.getPatient().getPatientHospitalId() : null;
        if (hospitalId == null && patient.getPatientHospital() != null) {
            hospitalId = patient.getPatientHospital().getId();
        }
        if (hospitalId == null) {
            throw new SDDException("hospital", 400, "Hospital ID is required");
        }

        final Long resolvedHospitalId = hospitalId;
        MasHospital hospital = masHospitalRepository.findById(resolvedHospitalId)
                .orElseThrow(() -> new SDDException("hospital", 400, "Invalid hospital ID: " + resolvedHospitalId));
        boolean radBillingEnabled = AppConstants.STATUS_Y.equalsIgnoreCase(hospital.getRadioBilling());
        String userName = userContextService.getCurrentUserFullNameFromToken();
        if (userName == null || userName.isBlank()) {
            throw new SDDException("user", 401, "Current user not found");
        }
        UserContext bookingContext = new UserContext(null, null, null, resolvedHospitalId, null, userName);

        Visit visit = createVisitForLabRadio(patient, radiologyDepartment, hospital, visitDate);

        MasServiceCategory serviceCategory = masServiceCategoryRepository.findByServiceCateCode(serviceCategoryRad);

        if (serviceCategory == null) {
            throw new SDDException("serviceCategory", 400, "Invalid service category");
        }

        List<Long> investigationIds = new ArrayList<>();
        List<Long> packageIds = new ArrayList<>();

        for (LabRadioInvestigationRequest i : investigations) {
            if (AppConstants.INVESTIGATION.toLowerCase().equalsIgnoreCase(i.getType())) {
                investigationIds.add(i.getId());
            } else if (AppConstants.PACKAGE.toLowerCase().equalsIgnoreCase(i.getType())) {
                packageIds.add(i.getId());
            } else {
                throw new SDDException("type", 400, "Invalid investigation type");
            }
        }

        Map<Long, DgMasInvestigation> investigationsMap =
                investigationIds.isEmpty()
                        ? new HashMap<>()
                        : dgMasInvestigationRepository.findAllById(investigationIds)
                        .stream()
                        .collect(Collectors.toMap(DgMasInvestigation::getInvestigationId, Function.identity()));

        Map<Long, DgInvestigationPackage> packagesMap =
                packageIds.isEmpty()
                        ? new HashMap<>()
                        : dgInvestigationPackageRepository.findAllById(packageIds)
                        .stream()
                        .collect(Collectors.toMap(DgInvestigationPackage::getPackId, Function.identity()));

        Map<Long, List<PackageInvestigationMapping>> packageMappingsMap =
                packageIds.isEmpty()
                        ? new HashMap<>()
                        : packageInvestigationMappingRepository
                        .findByPackageIdIn(new ArrayList<>(packagesMap.values()))
                        .stream()
                        .collect(Collectors.groupingBy(m -> m.getPackageId().getPackId()));

        Map<LocalDate, List<LabRadioInvestigationRequest>> groupedByDate =
                investigations.stream()
                        .filter(i -> i.getAppointmentDate() != null)
                        .collect(Collectors.groupingBy(LabRadioInvestigationRequest::getAppointmentDate));

        Long billingId = null;
        List<Long> billingHdIds = new ArrayList<>();

        try {

            for (Map.Entry<LocalDate, List<LabRadioInvestigationRequest>> entry : groupedByDate.entrySet()) {

                LocalDate date = entry.getKey();
                List<LabRadioInvestigationRequest> dateInvestigations = entry.getValue();

                LabRadioCalculateAmountDTO amount = calculateAmount(dateInvestigations, serviceCategory);

                RadOrderHd orderHd = saveRadOrderHeader(patient, visit, date, userName, radBillingEnabled);

                if (orderHd == null) {
                    throw new SDDException("order", 500, "Failed to create order");
                }

                BillingHeader billing = billingService.saveBillingHeaderIfEnabled(
                    radBillingEnabled, orderHd, visit, bookingContext,
                        amount.getTotal(), amount.getTax(), amount.getDiscount(),
                        serviceCategoryRad, true
                );

                if (radBillingEnabled) {
                    billingId = billing.getId();
                    billingHdIds.add(billingId);
                }

                for (LabRadioInvestigationRequest inv : dateInvestigations) {

                    if (AppConstants.INVESTIGATION.toLowerCase().equalsIgnoreCase(inv.getType())) {

                        DgMasInvestigation entity = investigationsMap.get(inv.getId());
                        if (entity == null) {
                            log.warn("Investigation not found with ID: {}", inv.getId());
                            continue;
                        }

                       saveRadOrderDetail(orderHd, billing, inv, entity, serviceCategoryRad, userName);

                    } else if (AppConstants.PACKAGE.toLowerCase().equalsIgnoreCase(inv.getType())) {

                        DgInvestigationPackage pkg = packagesMap.get(inv.getId());
                        if (pkg == null) {
                            log.warn("Package not found with ID: {}", inv.getId());
                            continue;
                        }

                        List<PackageInvestigationMapping> mappings =
                                packageMappingsMap.getOrDefault(inv.getId(), new ArrayList<>());

                        for (PackageInvestigationMapping map : mappings) {
                                saveRadOrderDetailForPackage(
                                    orderHd, billing, inv, map.getInvestId(), pkg, serviceCategoryRad, userName
                            );
                        }
                    }
                }


                }
        } catch (SDDException e) {
            log.error("Business error: {}", e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("Unexpected error", e);
            throw new SDDException("system", 500, "Error while processing booking");
        }

        log.info("Completed successfully, total billings={}", billingHdIds.size());

        return new LabRadioUpdateResponse(billingId, billingHdIds, AppConstants.PATIENT_UPDATED_BOOKING_SUCCESS);
    }


    @Override
    @Transactional
    public ApiResponse paymentStatusReq(PaymentUpdateRequest request) {
        PaymentResponse res = new PaymentResponse();
        log.info("Starting payment status update process");
        log.debug("Received PaymentUpdateRequest: {}", request);
        UserContext userContext = userContextService.getCurrentUserContext();
        try{

            //Payment table data inserted
            // UserContext userContext = userContextService.getCurrentUserContext();
            PaymentDetail paymentDetail = new PaymentDetail();
            paymentDetail.setPaymentMode(request.getMode());
            paymentDetail.setPaymentStatus("y");
            paymentDetail.setPaymentReferenceNo(request.getPaymentReferenceNo());
            paymentDetail.setPaymentDate(Instant.now());
            paymentDetail.setAmount(request.getAmount());
            paymentDetail.setCreatedBy(userContextService.getCurrentUserContext().getUserName());
            paymentDetail.setCreatedAt(Instant.now());
            paymentDetail.setUpdatedAt(Instant.now());
            paymentDetail.setBillingHd(billingHeaderRepository.findById(request.getBillHeaderId()).get());
            PaymentDetail details = paymentDetailRepository.save(paymentDetail);
            log.info("PaymentDetail saved successfully, PaymentDetailId={}",
                    details.getId());

            for (InvestigationandPackegBillStatus invpkg : request.getInvestigationandPackegBillStatus()) {
                if (invpkg.getType().equalsIgnoreCase("i")) {
                    int investigationId = invpkg.getId();
                    int billHdId = request.getBillHeaderId();
                    log.debug("Updating payment status for InvestigationId={}, BillHdId={}",
                            investigationId, billHdId);
                    billingDetailRepository.updatePaymentStatusInvestigation(AppConstants.STATUS_Y,userContext.getUserFullName(), investigationId, billHdId);
                    radOrderDtRepository.updatePaymentStatusInvestigationDt(AppConstants.STATUS_Y, investigationId, billHdId);
                } else {
                    int pkgId = invpkg.getId();
                    int billHdId = request.getBillHeaderId();
                    log.debug("Updating payment status for PackageId={}, BillHdId={}",
                            pkgId, billHdId);

                    //for package
                    billingDetailRepository.updatePaymentStatusPackage(AppConstants.STATUS_Y,userContext.getUserFullName(), pkgId, billHdId);
                    radOrderDtRepository.updatePaymentStatusPackegDt(AppConstants.STATUS_Y,(long) pkgId,(long) billHdId);
                }
            }
            boolean fullyPaid = true;
            boolean partialPaid = false;
            List<RadOrderDt> dtList = radOrderDtRepository.findUnbilledByBillingHdId((long)request.getBillHeaderId());
            log.debug("Fetched OrderDt count={}", dtList.size());
            for (RadOrderDt orderDt : dtList) {
                if (orderDt.getBillingStatus().equalsIgnoreCase("n")) {
                    fullyPaid = false;
                    partialPaid = true;
                    break;
                }
            }
            BillingHeader billingHeader = billingHeaderRepository.findById(request.getBillHeaderId()).get();
            RadOrderHd hdorderObj = billingHeader.getRadOrderHd();
            Visit visit = visitRepository.findByBillingHd(billingHeader);
            res.setBillNo(billingHeader.getBillNo());
            res.setPaymentStatus(billingHeader.getPaymentStatus());

            log.info("Payment calculation => fullyPaid={}, partialPaid={}",
                    fullyPaid, partialPaid);

            if (fullyPaid) {
                hdorderObj.setPaymentStatus(AppConstants.STATUS_Y.toLowerCase());
                visit.setBillingStatus(AppConstants.STATUS_Y.toLowerCase());
                billingHeader.setPaymentStatus(AppConstants.STATUS_Y.toLowerCase());
                res.setPaymentStatus(AppConstants.STATUS_Y.toLowerCase());
                BigDecimal totalPaidDB = (billingHeader.getTotalPaid() != null) ? billingHeader.getTotalPaid() : BigDecimal.ZERO;
                BigDecimal totalPaidUi = (request.getAmount() != null) ? request.getAmount() : BigDecimal.ZERO;
                billingHeader.setTotalPaid(totalPaidDB.add(totalPaidUi));
                log.info("Fully paid. TotalPaid updated={}",
                        billingHeader.getTotalPaid());
            } else if (partialPaid) {
                hdorderObj.setPaymentStatus(AppConstants.STATUS_P.toLowerCase());
                visit.setBillingStatus(AppConstants.STATUS_P.toLowerCase());
                billingHeader.setPaymentStatus(AppConstants.STATUS_P.toLowerCase());
                res.setPaymentStatus(AppConstants.STATUS_P.toLowerCase());
                BigDecimal totalPaidDB = (billingHeader.getTotalPaid() != null) ? billingHeader.getTotalPaid() : BigDecimal.ZERO;
                BigDecimal totalPaidUi = (request.getAmount() != null) ? request.getAmount() : BigDecimal.ZERO;
                billingHeader.setTotalPaid(totalPaidDB.add(totalPaidUi));
                log.info("Partial payment. TotalPaid updated={}",
                        billingHeader.getTotalPaid());
            }
            log.info("Payment status updated successfully for BillHeaderId={}",
                    request.getBillHeaderId());
            radOrderHdRepository.save(hdorderObj);
            visitRepository.save(visit);
            billingHeaderRepository.save(billingHeader);
        } catch (SDDException e) {
            log.error("SDDException occurred during payment update", e);
            e.printStackTrace();
            return ResponseUtils.createFailureResponse(res, new TypeReference<>() {}, e.getMessage(), e.getStatus());
        } catch (Exception e) {
            log.error("Unexpected error during payment status update", e);

            e.printStackTrace();
            return ResponseUtils.createFailureResponse(res, new TypeReference<>() {}, "Internal Server Error", 500);
        }
        res.setMsg("Success");
        log.info("Payment status update completed successfully");
        return ResponseUtils.createSuccessResponse(res, new TypeReference<PaymentResponse>() {});
    }
    @Transactional
    @Override
    public ApiResponse<Page<RadiologyRequisitionResponse>> getPendingRadiology(Long modalityId, String patientName, String phoneNumber, int page, int size) {
        try {
            User currentUser = userContextService.getCurrentUser();
            MasHospital masHospital = masHospitalRepository.findById(currentUser.getHospital().getId())
                    .orElseThrow(() -> new IllegalArgumentException("Invalid hospital ID"));
            String patientLike = patientName == null ? null : "%" + patientName.toLowerCase() + "%";
            String phoneLike   = phoneNumber == null ? null : "%" + phoneNumber + "%";

            Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdOn"));
            Page<RadOrderDt> paged = radOrderDtRepository.findPendingRadiology(masHospital.getId(),
                    AppConstants.STATUS_Y.toLowerCase(),
                    AppConstants.STATUS_N.toLowerCase(),
                    AppConstants.STATUS_Y.toLowerCase(),
                    modalityId,
                    patientLike,
                    phoneLike,
                    pageable
            );

            Page<RadiologyRequisitionResponse> response= paged.map(this::mapToRadiologyDto);
            return ResponseUtils.createSuccessResponse(response, new TypeReference<Page<RadiologyRequisitionResponse>>() {});
        } catch (Exception e) {
            log.error("Error while fetching pending radiology data", e);
            return ResponseUtils.createFailureResponse(
                    null, new TypeReference<>() {}, "Internal Server Error", 500
            );
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ApiResponse<String> cancelOrCompleteInvestigationRadiology(Long id, String status) {
        try{
            log.info("pendingInvestigationRadiology called with id={}, status={}", id, status);
            Optional<RadOrderDt> radOrderDt = radOrderDtRepository.findWithPacsDataById(id);
            if (radOrderDt.isEmpty()) {
                log.warn("Radiology order detail not found for id={}", id);
                return ResponseUtils.createFailureResponse(
                        null, new TypeReference<>() {}, "Radiology order detail not found", 404
                );
            }

            RadOrderDt radDt = radOrderDt.get();
            String hl7Failure = null;

            // Only completed radiology details are sent. Accession is unique per ordered study,
            // so repeat status updates do not create duplicate PACS rows or resend the order.
            if (AppConstants.STATUS_Y.equalsIgnoreCase(status)) {
                hl7Failure = sendRadiologyOrderToPacs(radDt);
                if (hl7Failure != null) {
                    TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                    return ResponseUtils.createFailureResponse(null, new TypeReference<>() {},
                            "HL7 integration failed; no HIMS data updated: " + hl7Failure, 502);
                }
            }

            radDt.setStudyStatus(status);
            radOrderDtRepository.save(radDt);

            if (AppConstants.STATUS_Y.equalsIgnoreCase(status)
                    || AppConstants.VISIT_STATUS_CANCELLED.equalsIgnoreCase(status)) {
                Visit visit = Optional.ofNullable(radDt.getRadOrderhd())
                        .map(RadOrderHd::getVisit)
                        .orElse(null);

                if (visit != null) {
                    if (AppConstants.STATUS_Y.equalsIgnoreCase(status)) {
                        visit.setVisitStatus(AppConstants.VISIT_STATUS_COMPLETED.toLowerCase());
                    } else {
                        visit.setVisitStatus(AppConstants.VISIT_STATUS_CANCELLED.toLowerCase());
                    }
                    visitRepository.save(visit);
                    log.info("Visit status updated successfully for visitId={} newStatus={}",
                            visit.getId(), visit.getVisitStatus());
                } else {
                    log.warn("No linked visit found for radiology order detail id={} while status={}", id, status);
                }
            }

            log.info("Study status updated successfully for id={} newStatus={}",
                    id, radDt.getStudyStatus());
            if (hl7Failure != null) {
                return ResponseUtils.createFailureResponse(
                        null, new TypeReference<>() {}, "HL7 integration failed: " + hl7Failure, 502
                );
            }
            return ResponseUtils.createSuccessResponse("status change successfully", new TypeReference<>() {});
        } catch (Exception e) {
            // The method returns an ApiResponse instead of rethrowing; explicitly prevent
            // Spring from committing the status/study changes made before the failure.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            log.error("Error while updating study status for id={}, status={}", id, status, e);
            return ResponseUtils.createFailureResponse(
                    null, new TypeReference<>() {}, "Internal Server Error", 500
            );
        }
    }

    private String sendRadiologyOrderToPacs(RadOrderDt radDt) {
        RadOrderHd header = radDt.getRadOrderhd();
        Patient patient = header.getPatient();
        String uhid = patient.getUhidNo();
        String accession = radDt.getOrderAccessionNo();
        Hl7OrderRequest request = buildPacsOrderRequest(radDt);
        try {
            PacsHmisStudy remote = dcm4cheeMwlCompletionService.findOrder(request);
            if (remote != null) {
                syncPacsStudy(remote);
                radDt.setHl7MwlStatus("Y");
                radDt.setHl7FailureReason(null);
                return null;
            }
            if ("Y".equalsIgnoreCase(radDt.getHl7MwlStatus())
                    || pacsHmisStudyRepository.existsByUhidAndOrderNo(uhid, accession)) {
                return "Previously integrated order missing from PACS; reconciliation required";
            }
        } catch (Exception e) {
            log.error("PACS lookup failed", e);
            return "Cannot verify existing PACS order";
        }
        Hl7OrderResponse sent;
        try {
            sent = dcm4cheeHl7Service.sendOrder(request);
        } catch (Exception e) {
            String reason = "HL7 transport/build error: " + e.getMessage();
            markHl7Failure(radDt, reason);
            log.error("HL7 order send failed for radiology detail id={} accession={}", radDt.getId(), accession, e);
            return reason;
        }
        if (!"AA".equalsIgnoreCase(sent.getAcknowledgmentCode())) {
            String reason = "PACS ACK code: " + sent.getAcknowledgmentCode();
            markHl7Failure(radDt, reason);
            return reason;
        }

        try {
            PacsHmisStudy remote = dcm4cheeMwlCompletionService.findOrder(request);
            if (remote == null) return "Acknowledged PACS order not visible yet; retry to reconcile";
            syncPacsStudy(remote);
        } catch (Exception e) {
            log.error("PACS reconciliation failed", e);
            return "Cannot reconcile PACS order";
        }
        radDt.setHl7MwlStatus("Y");
        radDt.setHl7FailureReason(null);
        radOrderDtRepository.save(radDt);
        return null;
    }

    private void syncPacsStudy(PacsHmisStudy remote) {
        List<PacsHmisStudy> existing = pacsHmisStudyRepository.findAllByUhidAndOrderNo(remote.getUhid(), remote.getOrderNo());
        if (existing.size() > 1) throw new IllegalStateException("Duplicate local PACS studies");
        if (!existing.isEmpty()) {
            remote.setId(existing.get(0).getId());
            remote.setCreatedAt(existing.get(0).getCreatedAt());
        }
        pacsHmisStudyRepository.save(remote);
    }

    private Hl7OrderRequest buildPacsOrderRequest(RadOrderDt radDt) {
        RadOrderHd header = radDt.getRadOrderhd();
        Patient patient = header.getPatient();
        Hl7OrderRequest request = new Hl7OrderRequest();
        request.setPatientId(patient.getUhidNo());
        request.setFirstName(patient.getPatientFn());
        request.setLastName(patient.getPatientLn());
        request.setDob(patient.getPatientDob() == null ? "" : patient.getPatientDob().format(DateTimeFormatter.BASIC_ISO_DATE));
        request.setGender(patient.getPatientGender() == null ? "U" : patient.getPatientGender().getGenderCode());
        request.setPhone(patient.getPatientMobileNumber());
        request.setVisitId(header.getInpatient() != null && header.getInpatient().getInpatientId() != null
                ? header.getInpatient().getInpatientId().toString()
                : header.getVisit() == null ? "" : header.getVisit().getId().toString());
        String doctorName = header.getVisit() != null && header.getVisit().getDoctorName() != null
                ? header.getVisit().getDoctorName() : header.getPrescribedBy();
        request.setDoctorName(doctorName);
        request.setDepartment(header.getDepartment() == null ? "Radiology" : header.getDepartment().getDepartmentName());
        request.setAccessionNumber(radDt.getOrderAccessionNo());
        request.setProcedureCode(radDt.getInvestigation().getInvestigationId().toString());
        request.setProcedureName(radDt.getInvestigation().getInvestigationName());
        request.setModality(resolvePacsModality(
                radDt.getSubChargecode() == null ? null : radDt.getSubChargecode().getSubCode(),
                radDt.getSubChargecode() == null ? null : radDt.getSubChargecode().getSubName()));

        return request;
    }

    private void markHl7Failure(RadOrderDt radDt, String reason) {
        radDt.setHl7MwlStatus(AppConstants.STATUS_F);
        radDt.setHl7FailureReason(reason.length() > 255 ? reason.substring(0, 255) : reason);
        radOrderDtRepository.save(radDt);
    }

    private String resolvePacsModality(String code, String name) {
        String value = (code == null ? "" : code).trim().toUpperCase(Locale.ROOT);
        if (Set.of("CR", "CT", "MR", "US", "MG", "DX", "XA", "NM", "PT", "RF", "OT").contains(value)) {
            return value;
        }
        String label = (name == null ? value : name).trim().toUpperCase(Locale.ROOT);
        if (label.contains("MRI") || label.contains("MAGNETIC RESONANCE")) return "MR";
        if (label.contains("CT") || label.contains("COMPUTED TOMOGRAPHY")) return "CT";
        if (label.contains("ULTRASOUND") || label.equals("USG") || label.equals("US")) return "US";
        if (label.contains("MAMMO")) return "MG";
        if (label.contains("X-RAY") || label.contains("XRAY") || label.contains("RADIOGRAPH")) return "CR";
        return value.isEmpty() ? "CR" : value;
    }
    @Override
    public ApiResponse<Page<RadiologyRequisitionResponse>> getPendingListForRadiologyReport(
            Long modality, String patientName, String phoneNumber, int page, int size) {
        try {
            User currentUser = userContextService.getCurrentUser();
            MasHospital masHospital = masHospitalRepository.findById(currentUser.getHospital().getId())
                    .orElseThrow(() -> new IllegalArgumentException("Invalid hospital ID"));
            String patientLike = patientName == null ? null : "%" + patientName.toLowerCase() + "%";
            String phoneLike   = phoneNumber == null ? null : "%" + phoneNumber + "%";

            Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdOn"));
            List<String> reportStatues = Stream.of(AppConstants.STATUS_N, AppConstants.STATUS_S).map(String::toLowerCase).toList();
            Page<RadiologyProjection> paged = radOrderDtRepository.getPendingReportRadiologyProjection(masHospital.getId(), AppConstants.STATUS_Y,reportStatues , modality, patientLike, phoneLike, pageable);
            Page<RadiologyRequisitionResponse> response = paged.map(this::toResponse);
            return ResponseUtils.createSuccessResponse(
                    response, new TypeReference<Page<RadiologyRequisitionResponse>>() {}
            );

        } catch (Exception e) {
            log.error("Error while fetching pending radiology data", e);
            return ResponseUtils.createFailureResponse(
                    null, new TypeReference<>() {}, "Internal Server Error", 500
            );
        }
    }
    @Transactional
    @Override
    public ApiResponse<String> saveDetailsReportForRadiology(RadiologyReportRequest request,String status) {
        try {
            if (status == null || status.isBlank()) {
                return ResponseUtils.createFailureResponse(null, new TypeReference<>() {}, "Report status is required", 400);
            }
            UserContext userContext = userContextService.getCurrentUserContext();
            if (userContext == null) {
                return ResponseUtils.createNotFoundResponse("current user not found", 404
                );
            }
            RadOrderDt orderDt = radOrderDtRepository.findById(request.getRadOrderDtId()).orElse(null);
            if (orderDt == null) {
                return ResponseUtils.createNotFoundResponse(
                        "RadOrderDt not found for id: " + request.getRadOrderDtId(), 404
                );
            }
            // Serialize report saves for sibling details before changing any report data.
            RadOrderHd orderHd = radOrderHdRepository.findByIdForReportUpdate(orderDt.getRadOrderhd().getId())
                    .orElseThrow(() -> new IllegalStateException("Radiology order header not found"));
            if (AppConstants.STATUS_Y.equalsIgnoreCase(status.trim())) {
                Hl7OrderRequest completion = buildPacsOrderRequest(orderDt);
                List<PacsHmisStudy> studies = pacsHmisStudyRepository.findAllByUhidAndOrderNo(
                        completion.getPatientId(), completion.getAccessionNumber());
                if (studies.size() != 1) {
                    return ResponseUtils.createFailureResponse(null, new TypeReference<>() {},
                            "Expected exactly one existing PACS study for patient and accession; report not finalized", 409);
                }
                PacsHmisStudy study = studies.get(0);
                completion.setStudyInstanceUid(study.getStudyInstanceUid());
                try {
                    dcm4cheeMwlCompletionService.complete(completion);
                } catch (Exception e) {
                    log.error("MWL completion failed for radiology detail id={}", orderDt.getId(), e);
                    orderDt.setPacsCompletionStatus(AppConstants.STATUS_F);
                    String reason = e.getMessage() == null ? "HL7 completion failed" : e.getMessage();
                    orderDt.setPacsFailureReason(reason.substring(0, Math.min(reason.length(), 255)));
                    return ResponseUtils.createFailureResponse(null, new TypeReference<>() {},
                            "Report not finalized: " + reason, 502);
                }
                // This is an existing managed entity, never a new PACS study.
                study.setStudyStatus("Completed");
                orderDt.setPacsCompletionStatus("Y");
                orderDt.setPacsFailureReason(null);
            }
            RadStudyReport radStudyReport = radStudyReportRepository
                    .findTopByRadOrderDt_IdOrderByRadStudyReportIdDesc(request.getRadOrderDtId())
                    .orElseGet(RadStudyReport::new);

            radStudyReport.setRadOrderDt(orderDt);
            radStudyReport.setReportDesc(request.getReportDesc());
            radStudyReport.setReportStatus(status.toLowerCase().trim());
            radStudyReport.setLastChgBy(userContext.getUserFullName());
            radStudyReport.setLastChgDate(LocalDateTime.now());
            if (radStudyReport.getRadStudyReportId() == null) {
                radStudyReport.setCreatedBy(userContext.getUserId());
                radStudyReport.setCreatedOn(LocalDateTime.now());
            }
            // radStudyReport.setReportImagePath();
            radStudyReportRepository.save(radStudyReport);
            orderDt.setReportStatus(status.toLowerCase().trim());
            orderDt.setLastChgBy(userContext.getUserFullName());
            orderDt.setReportDate(LocalDate.now());
            updateOrderHeaderReportStatus(orderHd, userContext.getUserFullName());
            return ResponseUtils.createSuccessResponse(
                    "Radiology result saved successfully", new TypeReference<>() {});
        } catch (Exception e) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            log.error("Error while saving radiology report", e);
            return ResponseUtils.createFailureResponse(null, new TypeReference<>() {},
                    "Internal Server Error", 500
            );
        }

    }

    /** Recalculates the managed header within the report-save transaction, with its lock held. */
    private void updateOrderHeaderReportStatus(RadOrderHd orderHd, String changedBy) {
        // The JPQL query auto-flushes the current detail update and reads only status values.
        List<String> statuses = radOrderDtRepository.findReportStatusesByHeaderId(orderHd.getId());
        long completed = statuses.stream().filter(AppConstants.STATUS_Y::equalsIgnoreCase).count();
        String reportStatus = completed == 0 ? AppConstants.STATUS_N
                : completed == statuses.size() ? AppConstants.STATUS_Y : AppConstants.STATUS_P;
        if (!reportStatus.equals(orderHd.getReportStatus())) {
            orderHd.setReportStatus(reportStatus);
            orderHd.setLastChgBy(changedBy);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public ApiResponse<RadiologyReportResponse> getDetailsReportForRadiology(Long radOrderDtId) {
        try {
            RadOrderDt orderDt = radOrderDtRepository.findById(radOrderDtId).orElse(null);
            if (orderDt == null) {
                return ResponseUtils.createNotFoundResponse("RadOrderDt not found for id: " + radOrderDtId, 404);
            }

            RadStudyReport report = radStudyReportRepository
                    .findTopByRadOrderDt_IdOrderByRadStudyReportIdDesc(radOrderDtId)
                    .orElse(null);
            if (report == null) {
                return ResponseUtils.createNotFoundResponse("Radiology report not found for radOrderDtId: " + radOrderDtId, 404);
            }

            RadiologyReportResponse response = new RadiologyReportResponse();
            response.setRadStudyReportId(report.getRadStudyReportId());
            response.setRadOrderDtId(orderDt.getId());
            response.setReportDesc(report.getReportDesc());
            response.setReportImagePath(report.getReportImagePath());
            response.setReportStatus(orderDt.getReportStatus());

            return ResponseUtils.createSuccessResponse(response, new TypeReference<>() {});
        } catch (Exception e) {
            log.error("Error while fetching radiology report details for radOrderDtId={}", radOrderDtId, e);
            return ResponseUtils.createFailureResponse(
                    null, new TypeReference<>() {}, "Internal Server Error", 500
            );
        }
    }

    @Override
    public ApiResponse<Page<RadiologyRequisitionResponse>> getPACSStudyList(Long modality, Long patientId, String patientName, String phoneNumber, String status, int page, int size) {
        try {
            Long hospitalId = getCurrentHospitalIdForPacs();
            String patientLike = patientName == null ? null : "%" + patientName.toLowerCase() + "%";
            String phoneLike   = phoneNumber == null ? null : "%" + phoneNumber + "%";

            Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdOn"));
            String reportStatus = status == null ? null : status.toLowerCase();
            Page<RadiologyProjection> paged = radOrderDtRepository.getRadiologyPACSStudyList(hospitalId, AppConstants.STATUS_Y, reportStatus, modality, patientId, patientLike, phoneLike, pageable);
            Page<RadiologyRequisitionResponse> response = paged.map(this::toResponse);
            return ResponseUtils.createSuccessResponse(
                    response, new TypeReference<Page<RadiologyRequisitionResponse>>() {}
            );

        } catch (Exception e) {
            log.error("Error while fetching pending radiology data", e);
            return ResponseUtils.createFailureResponse(
                    null, new TypeReference<>() {}, "Internal Server Error", 500
            );
        }
    }

    @Override
    public ApiResponse<List<RadiologyModalityResponse>> getPACSModalityList(Long patientId) {
        try {
            List<RadiologyModalityResponse> modalities = radOrderDtRepository.findPacsModalitiesByPatient(
                            getCurrentHospitalIdForPacs(), AppConstants.STATUS_Y, patientId)
                    .stream()
                    .map(projection -> new RadiologyModalityResponse(
                            projection.getModalityId(), projection.getModalityName()))
                    .toList();

            return ResponseUtils.createSuccessResponse(modalities, new TypeReference<>() {});
        } catch (Exception e) {
            log.error("Error while fetching PACS modalities for patientId={}", patientId, e);
            return ResponseUtils.createFailureResponse(
                    null, new TypeReference<>() {}, "Internal Server Error", 500
            );
        }
    }

    private Long getCurrentHospitalIdForPacs() {
        try {
            User currentUser = userContextService.getCurrentUser();
            if (currentUser != null && currentUser.getHospital() != null
                    && currentUser.getHospital().getId() != null) {
                return masHospitalRepository.findById(currentUser.getHospital().getId())
                        .map(MasHospital::getId)
                        .orElse(null);
            }
        } catch (Exception e) {
            log.warn("Unable to resolve current user for PACS study list; skipping hospital filter", e);
        }
        return null;
    }

    private RadiologyRequisitionResponse toResponse(RadiologyProjection p) {
        RadiologyRequisitionResponse r = new RadiologyRequisitionResponse();
        r.setAccessionNo(p.getOrderAccessionNo());
        r.setUhidNo(p.getUhid());
        r.setPatientName(p.getPatientName());
        r.setAge(p.getAge());
        r.setGender(p.getGender());
        r.setPhoneNumber(p.getMobileNo());
        r.setModality(p.getModalityName());
        r.setModalityId(p.getModalityId());
        r.setInvestigationName(p.getInvestigationName());
        r.setOrderDate(DateTimeUtil.formatDate(p.getOrderDate()));
        r.setOrderTime(DateTimeUtil.formatDateTime(p.getOrderTime()));
        r.setDepartment(p.getDepartment());
        r.setRadOrderDtId(p.getRadOrderdtId());
        r.setReportStatus(p.getReportStatus());
        r.setStudyStatus(p.getStudyStatus());
        r.setStudyDate(p.getStudyDatetime() != null
                ? DateTimeUtil.formatDate(p.getStudyDatetime().toLocalDate())
                : null);
        r.setStudyTime(DateTimeUtil.formatDateTime(p.getStudyDatetime()));
        r.setHospitalId(p.getHospitalId());
        return r;
    }

    private RadiologyRequisitionResponse mapToRadiologyDto(RadOrderDt dt) {
        RadiologyRequisitionResponse dto = new RadiologyRequisitionResponse();
        dto.setRadOrderDtId(dt.getId());
        dto.setAccessionNo(dt.getOrderAccessionNo());
        RadOrderHd hd = dt.getRadOrderhd();
        Patient p =hd.getPatient();
        dto.setUhidNo(p.getUhidNo());
        dto.setPatientName(p.getFullName());
        dto.setAge(p.getPatientAge());
        dto.setPhoneNumber(p.getPatientMobileNumber());
        dto.setGender(p.getPatientGender() != null ? p.getPatientGender().getGenderName() : null);
        MasSubChargeCode sc = dt.getSubChargecode();
        dto.setModality(sc.getSubName());
        dto.setInvestigationName(dt.getInvestigation() != null ? dt.getInvestigation().getInvestigationName() : null);
        dto.setOrderDate(DateTimeUtil.formatDate(hd.getOrderDate()));
        dto.setOrderTime(DateTimeUtil.formatDateTime(hd.getOrderTime()));
        dto.setDepartment(hd.getDepartment() != null ? hd.getDepartment().getDepartmentName() : null);

        return dto;
    }
    @Override
    public ApiResponse<List<Map<String, Object>>> orderTrackingByInpatientIdOrAccesionNo(Long inpatientId, String accesionNo) {
        try {
            List<Map<String, Object>> result = radOrderDtRepository.orderTrackingByInpatientIdOrAccesionNo(inpatientId, accesionNo);
            return ResponseUtils.createSuccessResponse(result, new TypeReference<>() {});
        } catch (Exception e) {
            log.error("Error fetching order tracking", e);
            return ResponseUtils.createFailureResponse(null, new TypeReference<>() {}, "Internal Server Error", 500);
        }
    }

    @Override
    public RadOrderHd saveRadOrderHeader(Patient patient, Visit visit, LocalDate date, String userName, boolean billingEnabled) {
        RadOrderHd hd = new RadOrderHd();
        hd.setAppointmentDate(date);
        hd.setPaymentStatus(billingEnabled
                ? AppConstants.PAYMENT_NOT_PAID.toLowerCase()
                : AppConstants.PAYMENT_PAID.toLowerCase());
        hd.setOrderDate(date != null ? date : LocalDate.now());
        hd.setOrderTime(HMISUtil.getCurrentLocalDateTime());
        hd.setPatient(patient);
        hd.setVisit(visit);
        hd.setDepartment(visit.getDepartment());
        hd.setHospital(visit.getHospital());
        // UserContext userContext = userContextService.getCurrentUserContext();
        hd.setCreatedBy(userName);
        hd.setLastChgBy(userName);
        RadOrderHd save = radOrderHdRepository.save(hd);
        Map<String, String> variables = new HashMap<>();

        variables.put("var1", patient.getFullName());
        variables.put("var2", "Radiology");
        String formattedDate =  save!=null?save.getOrderTime()
                .format(DateTimeFormatter.ofPattern("dd MMM yyyy hh:mm a", Locale.ENGLISH))
                .toUpperCase():"";
        variables.put("var4",formattedDate);

        String patientMobileNumber = patient.getPatientMobileNumber();

        eventPublisher.publishEvent(
                new NotificationEvent(
                        NotificationType.OTHER_APPOINTMENT_BOOKED,
                        patientMobileNumber,
                        variables
                )
        );

        log.info(
                "Rad booking notification event published for patient: {}",
                patient.getFullName()
        );

        return save;
    }



    @Override
    public RadOrderDt saveRadOrderDetail(RadOrderHd hd, BillingHeader billing, LabRadioInvestigationRequest inv,
                                         DgMasInvestigation entity, String serviceCategoryCode) {

        UserContext userContext = userContextService.getCurrentUserContext();
        return saveRadOrderDetail(hd, billing, inv, entity, serviceCategoryCode, userContext.getUserFullName());
    }

    private RadOrderDt saveRadOrderDetail(RadOrderHd hd, BillingHeader billing, LabRadioInvestigationRequest inv,
                                          DgMasInvestigation entity, String serviceCategoryCode, String userName) {

        RadOrderDt dt = new RadOrderDt();
        dt.setRadOrderhd(hd);
        dt.setSubChargecode(entity.getSubChargeCodeId());
        dt.setOrderAccessionNo(transactionSequenceService.generateTransactionNumber(HMISTransaction.RADIOLOGY_NO, hd.getHospital().getId()));
        dt.setAppointmentDate(inv.getAppointmentDate());
        dt.setBillingHd(billing);
        dt.setOrderStatus(AppConstants.STATUS_Y.toLowerCase());
        dt.setBillingStatus(billing != null
                ? AppConstants.PAYMENT_NOT_PAID.toLowerCase()
                : AppConstants.PAYMENT_PAID.toLowerCase());
        dt.setStudyStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setReportStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setHl7MwlStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setPacsCompletionStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setCreatedby(userName);
        dt.setLastChgBy(userName);
        dt.setInvestigation(entity);

        RadOrderDt saved = radOrderDtRepository.save(dt);

        if (billing != null) {
            billingService.saveBillingDetail(billing, saved, inv.getActualAmount(), BigDecimal.ZERO, serviceCategoryCode, true);
        }

        return saved;
    }

    @Override
    public RadOrderDt saveRadOrderDetailForPackage(RadOrderHd hd, BillingHeader billing, LabRadioInvestigationRequest inv,
                                                   DgMasInvestigation investEntity, DgInvestigationPackage pkg,
                                                   String serviceCategoryCode) {

        UserContext userContext = userContextService.getCurrentUserContext();
        return saveRadOrderDetailForPackage(hd, billing, inv, investEntity, pkg, serviceCategoryCode,
            userContext.getUserFullName());
        }

        private RadOrderDt saveRadOrderDetailForPackage(RadOrderHd hd, BillingHeader billing, LabRadioInvestigationRequest inv,
                                DgMasInvestigation investEntity, DgInvestigationPackage pkg,
                                String serviceCategoryCode, String userName) {

        RadOrderDt dt = new RadOrderDt();
        dt.setRadOrderhd(hd);
        dt.setSubChargecode(investEntity.getSubChargeCodeId());
        dt.setOrderAccessionNo(transactionSequenceService.generateTransactionNumber(HMISTransaction.RADIOLOGY_NO, hd.getHospital().getId()));
        dt.setAppointmentDate(inv.getAppointmentDate());
        dt.setBillingHd(billing);
        dt.setOrderStatus(AppConstants.STATUS_Y.toLowerCase());
        dt.setBillingStatus(billing != null
                ? AppConstants.PAYMENT_NOT_PAID.toLowerCase()
                : AppConstants.PAYMENT_PAID.toLowerCase());
        dt.setStudyStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setReportStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setHl7MwlStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setPacsCompletionStatus(AppConstants.STATUS_N.toLowerCase());
        dt.setCreatedby(userName);
        dt.setLastChgBy(userName);
        dt.setInvestigation(investEntity);
        dt.setPackageId(pkg);

        RadOrderDt saved = radOrderDtRepository.save(dt);

        if (billing != null) {
            billingService.saveBillingDetailPackage(billing, pkg, inv, serviceCategoryCode);
        }

        return saved;
    }
}
