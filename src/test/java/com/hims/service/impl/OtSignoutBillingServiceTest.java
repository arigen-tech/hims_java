package com.hims.service.impl;

import com.hims.entity.Inpatient;
import com.hims.entity.IpdBillingDetails;
import com.hims.entity.IpdBillingHeader;
import com.hims.entity.MasIpdServiceCategory;
import com.hims.entity.MasOperationTheatre;
import com.hims.entity.MasOtType;
import com.hims.entity.MasSurgery;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OtSignoutBillingServiceTest {
    @Mock IpdBillingHeaderRepository headers;
    @Mock IpdBillingDetailsRepository details;
    @Mock OtBookingRequestDtRepository requests;
    @Mock MasIpdServiceCategoryRepository categories;
    @Mock MasSurgeryPricingRepository prices;
    @InjectMocks OtSignoutBillingService service;
    private OtBooking booking;
    private IpdBillingHeader header;

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(service, "categoryCode", "SURG");
        booking = new OtBooking();
        booking.setOtBookingId(1L);
        OtBookingRequestHd request = new OtBookingRequestHd();
        request.setOtBookingRequestId(5L);
        booking.setOtBookingRequest(request);
    }

    private void admission() {
        Inpatient inpatient = new Inpatient();
        inpatient.setInpatientId(2L);
        booking.getOtBookingRequest().setAdmissionId(inpatient);
    }

    private void prepareBilling(List<OtBookingRequestDt> surgeries) {
        admission();
        header = new IpdBillingHeader();
        header.setTotalAmount(new BigDecimal("100"));
        header.setNetAmount(new BigDecimal("90"));
        header.setPatientPayableAmount(new BigDecimal("70"));
        header.setOutstandingAmount(new BigDecimal("40"));
        when(headers.findForOtBillingUpdate(2L)).thenReturn(Optional.of(header));
        when(categories.findByCategoryCodeIgnoreCase("SURG")).thenReturn(Optional.of(new MasIpdServiceCategory()));
        MasOtType type = new MasOtType();
        type.setPrice(new BigDecimal("20"));
        MasOperationTheatre theatre = new MasOperationTheatre();
        theatre.setMasOtType(type);
        booking.setOperationTheatre(theatre);
        when(requests.findByOtBookingRequest_OtBookingRequestId(5L))
                .thenReturn(surgeries);
    }

    private OtBookingRequestDt surgery(long id) {
        OtBookingRequestDt detail = new OtBookingRequestDt();
        detail.setOtBookingRequestDtId(id);
        MasSurgery surgery = new MasSurgery();
        surgery.setSurgeryId(id);
        detail.setSurgeryId(surgery);
        return detail;
    }

    private void price(BigDecimal amount) {
        MasSurgeryPricing price = new MasSurgeryPricing();
        price.setAmount(amount);
        MasSurgery surgery = new MasSurgery();
        surgery.setSurgeryName("Appendectomy");
        price.setSurgery(surgery);
        when(prices.findApplicablePrices(anyLong(), any(), any())).thenReturn(List.of(price));
    }

    @Test void additionalSurgeryIncreasesBillTotal() {
        prepareBilling(List.of(surgery(10L)));
        price(new BigDecimal("30"));
        service.addCharges(booking, "actor", List.of(20L));
        assertEquals(new BigDecimal("180"), header.getTotalAmount());
        verify(details).saveAll(argThat(rows -> ((List<IpdBillingDetails>) rows).stream()
                .anyMatch(row -> "OT_ADDITIONAL_SURGERY_1_20".equals(row.getReferenceNo())
                        && new BigDecimal("30").equals(row.getAmount())
                        && "Additional Surgery Charges - Appendectomy".equals(row.getItemName()))));
    }

    @Test void missingAdditionalPriceDoesNotWrite() {
        prepareBilling(List.of(surgery(10L)));
        price(BigDecimal.TEN);
        when(prices.findApplicablePrices(eq(20L), any(), any())).thenReturn(List.of());
        assertEquals(404, assertThrows(SDDException.class,
                () -> service.addCharges(booking, "actor", List.of(20L))).getStatus());
        verify(details, never()).saveAll(any());
        verify(headers, never()).save(any());
    }

    @Test void nullAdditionalAmountDoesNotWrite() {
        prepareBilling(List.of(surgery(10L)));
        price(BigDecimal.TEN);
        when(prices.findApplicablePrices(eq(20L), any(), any()))
                .thenReturn(List.of(new MasSurgeryPricing()));
        assertEquals(400, assertThrows(SDDException.class,
                () -> service.addCharges(booking, "actor", List.of(20L))).getStatus());
        verify(details, never()).saveAll(any());
    }

    @Test void repeatedAdditionalSurgeryDoesNotWrite() {
        prepareBilling(List.of(surgery(10L)));
        price(BigDecimal.TEN);
        assertEquals(400, assertThrows(SDDException.class,
                () -> service.addCharges(booking, "actor", List.of(20L, 20L))).getStatus());
        verify(details, never()).saveAll(any());
    }

    @Test void outpatientDoesNotBill() {
        service.addCharges(booking, "actor", null);
        verifyNoInteractions(headers, details, requests, categories, prices);
    }

    @Test void missingHeaderReturnsNotFound() {
        admission();
        SDDException exception = assertThrows(SDDException.class, () -> service.addCharges(booking, "actor", null));
        assertEquals(404, exception.getStatus());
        verifyNoInteractions(details);
    }

    @Test void multipleSurgeriesPreserveExistingFinancialDeltas() {
        prepareBilling(List.of(surgery(10L), surgery(11L)));
        price(new BigDecimal("30"));
        service.addCharges(booking, "actor", null);
        assertEquals(new BigDecimal("180"), header.getTotalAmount());
        assertEquals(new BigDecimal("170"), header.getNetAmount());
        assertEquals(new BigDecimal("150"), header.getPatientPayableAmount());
        assertEquals(new BigDecimal("120"), header.getOutstandingAmount());
        verify(details).saveAll(argThat(rows -> ((List<?>) rows).size() == 3));
        verify(headers).save(header);
    }

    @Test void missingPricingDoesNotWrite() {
        prepareBilling(List.of(surgery(10L)));
        assertEquals(404, assertThrows(SDDException.class, () -> service.addCharges(booking, "actor", null)).getStatus());
        verify(details, never()).saveAll(any());
        verify(headers, never()).save(any());
    }

    @Test void negativePricingDoesNotWrite() {
        prepareBilling(List.of(surgery(10L)));
        price(BigDecimal.ONE.negate());
        assertEquals(400, assertThrows(SDDException.class, () -> service.addCharges(booking, "actor", null)).getStatus());
        verify(details, never()).saveAll(any());
    }

    @Test void duplicateIncludingCancelledReferenceRejectsBilling() {
        prepareBilling(List.of(surgery(10L)));
        price(BigDecimal.TEN);
        IpdBillingDetails previous = new IpdBillingDetails();
        previous.setCancelled(true);
        when(details.findFirstByReferenceNo("OT_SURGERY_10")).thenReturn(Optional.of(previous));
        assertEquals(409, assertThrows(SDDException.class, () -> service.addCharges(booking, "actor", null)).getStatus());
        verify(details, never()).saveAll(any());
    }

    @Test void noSurgeriesDoesNotBill() {
        prepareBilling(List.of());
        assertEquals(400, assertThrows(SDDException.class, () -> service.addCharges(booking, "actor", null)).getStatus());
        verifyNoInteractions(prices, details);
    }
}
