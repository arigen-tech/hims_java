package com.hims.service.impl;

import com.hims.entity.IpdBillingDetails;
import com.hims.entity.IpdBillingHeader;
import com.hims.entity.MasIpdServiceCategory;
import com.hims.entity.MasOperationTheatre;
import com.hims.entity.MasSurgeryPricing;
import com.hims.entity.OtBooking;
import com.hims.entity.OtBookingRequestHd;
import com.hims.entity.OtBookingRequestDt;
import com.hims.entity.repository.IpdBillingDetailsRepository;
import com.hims.entity.repository.IpdBillingHeaderRepository;
import com.hims.entity.repository.OtBookingRequestDtRepository;
import com.hims.entity.repository.MasIpdServiceCategoryRepository;
import com.hims.entity.repository.MasSurgeryPricingRepository;
import com.hims.exception.SDDException;
import org.springframework.data.domain.PageRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Service
@Slf4j
@RequiredArgsConstructor
public class OtSignoutBillingService {
    private final IpdBillingHeaderRepository ipdBillingHeaderRepository;
    private final IpdBillingDetailsRepository ipdBillingDetailsRepository;
    private final OtBookingRequestDtRepository otBookingRequestDtRepository;
    private final MasIpdServiceCategoryRepository masIpdServiceCategoryRepository;
    private final MasSurgeryPricingRepository masSurgeryPricingRepository;

    @Value("${ot.billing.category.surgery.code}")
    private String categoryCode;

    @Transactional(propagation = Propagation.MANDATORY)
    public void addCharges(OtBooking booking, String actor, List<Long> additionalSurgeryIds) {
        OtBookingRequestHd request = booking.getOtBookingRequest();
        if (request == null) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "OT booking request is missing");
        }
        // Outpatient bookings have no IPD bill.
        if (request.getAdmissionId() == null) {
            return;
        }
        IpdBillingHeader header = ipdBillingHeaderRepository.findForOtBillingUpdate(request.getAdmissionId().getInpatientId())
                .orElseThrow(() -> new SDDException(HttpStatus.NOT_FOUND.value(), "IPD billing header not found for OT admission"));
        MasIpdServiceCategory category = masIpdServiceCategoryRepository.findByCategoryCodeIgnoreCase(categoryCode)
                .orElseThrow(() -> new SDDException(HttpStatus.INTERNAL_SERVER_ERROR.value(), "IPD surgery billing category is not configured"));
        MasOperationTheatre theatre = booking.getOperationTheatre();
        if (theatre == null || theatre.getMasOtType() == null) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "OT type is missing");
        }
        BigDecimal otRate = validRate(theatre.getMasOtType().getPrice());
        List<OtBookingRequestDt> surgeries = otBookingRequestDtRepository
                .findByOtBookingRequest_OtBookingRequestId(request.getOtBookingRequestId());
        if (surgeries.isEmpty()) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "No surgeries found for OT billing");
        }
        BigDecimal total = BigDecimal.ZERO;
        LocalDate pricingDate = LocalDate.now();
        List<IpdBillingDetails> billingDetails = new ArrayList<>();
        Set<Long> billedSurgeryIds = new HashSet<>();
        for (OtBookingRequestDt surgery : surgeries) {
            if (surgery.getSurgeryId() == null) {
                throw new SDDException(HttpStatus.BAD_REQUEST.value(), "Surgery is missing from OT request");
            }
            List<MasSurgeryPricing> prices = masSurgeryPricingRepository.findApplicablePrices(
                    surgery.getSurgeryId().getSurgeryId(),
                    pricingDate, PageRequest.of(0, 1));
            if (prices.isEmpty()) {
                throw new SDDException(HttpStatus.NOT_FOUND.value(), "Active surgery price not found for surgery ID: "
                    + surgery.getSurgeryId().getSurgeryId());
            }
            BigDecimal rate = validRate(prices.get(0).getAmount());
            billedSurgeryIds.add(surgery.getSurgeryId().getSurgeryId());
            billingDetails.add(createBillingDetail(header, category, rate, "Surgery Charges",
                    "OT_SURGERY_" + surgery.getOtBookingRequestDtId(), surgery.getOtBookingRequestDtId()));
            total = total.add(rate);
        }
        if (additionalSurgeryIds != null) {
            for (Long surgeryId : additionalSurgeryIds) {
                if (surgeryId == null || surgeryId <= 0) {
                    throw new SDDException(HttpStatus.BAD_REQUEST.value(), "Additional surgery ID must be positive");
                }
                if (!billedSurgeryIds.add(surgeryId)) {
                    throw new SDDException(HttpStatus.BAD_REQUEST.value(),
                            "Additional surgery is repeated or already included in the booking: " + surgeryId);
                }
                List<MasSurgeryPricing> prices = masSurgeryPricingRepository.findApplicablePrices(
                        surgeryId, pricingDate, PageRequest.of(0, 1));
                if (prices.isEmpty()) {
                    throw new SDDException(HttpStatus.NOT_FOUND.value(),
                            "Active price not found for additional surgery ID: " + surgeryId);
                }
                BigDecimal amount = prices.get(0).getAmount();
                if (amount == null || amount.signum() < 0) {
                    throw new SDDException(HttpStatus.BAD_REQUEST.value(),
                            "Price is missing or invalid for additional surgery ID: " + surgeryId);
                }
                String itemName = "Additional Surgery Charges - " + prices.get(0).getSurgery().getSurgeryName();
                billingDetails.add(createBillingDetail(header, category, amount, itemName,
                        "OT_ADDITIONAL_SURGERY_" + booking.getOtBookingId() + "_" + surgeryId, surgeryId));
                total = total.add(amount);
            }
        }
        billingDetails.add(createBillingDetail(header, category, otRate, "OT Charges",
                "OT_CHARGES_" + booking.getOtBookingId(), booking.getOtBookingId()));
        ipdBillingDetailsRepository.saveAll(billingDetails);
        total = total.add(otRate);
        header.setTotalAmount(zero(header.getTotalAmount()).add(total));
        header.setNetAmount(zero(header.getNetAmount()).add(total));
        header.setPatientPayableAmount(zero(header.getPatientPayableAmount()).add(total));
        header.setOutstandingAmount(zero(header.getOutstandingAmount()).add(total));
        header.setUpdatedBy(actor);
        header.setUpdatedAt(LocalDateTime.now());
        ipdBillingHeaderRepository.save(header);
        log.debug("OT charges prepared for booking {} and bill {}", booking.getOtBookingId(), header.getBillId());
    }

    private IpdBillingDetails createBillingDetail(IpdBillingHeader header, MasIpdServiceCategory category, BigDecimal rate,
                           String name, String reference, Long sourceId) {
        if (ipdBillingDetailsRepository.findFirstByReferenceNo(reference).isPresent()) {
            throw new SDDException(HttpStatus.CONFLICT.value(), "OT charges already billed");
        }
        return IpdBillingDetails.builder().billHeader(header).category(category)
                .itemName(name).referenceNo(reference).sourceType("PROCEDURE").sourceId(sourceId)
                .quantity(BigDecimal.ONE).rate(rate).amount(rate).netAmount(rate)
                .gstPercent(BigDecimal.ZERO).gstAmount(BigDecimal.ZERO).discountAmount(BigDecimal.ZERO)
                .payable(true).cancelled(false).itemStatus("ACTIVE")
                .serviceDate(LocalDateTime.now()).createdAt(LocalDateTime.now()).build();
    }

    private BigDecimal validRate(BigDecimal rate) {
        if (rate == null || rate.signum() < 0) {
            throw new SDDException(HttpStatus.BAD_REQUEST.value(), "OT or surgery price is missing or invalid");
        }
        return rate;
    }

    private BigDecimal zero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

}
