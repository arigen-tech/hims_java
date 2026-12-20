package com.hims.service.impl;

import com.hims.entity.*;
import com.hims.entity.repository.*;
import com.hims.exception.SDDException;
import com.hims.request.PostRecoveryPatientTransferRequest;
import com.hims.service.IPDPatientService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OtRecoveryPatientTransferTest {
    @Mock PostOperativeRecoveryRepository recoveryRepository;
    @Mock OtBookingRepository bookingRepository;
    @Mock EntityManager entityManager;
    @Mock IPDPatientService ipdPatientService;
    @InjectMocks OtRecoveryTransferServiceImpl service;

    private PostOperativeRecovery recovery() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "entityManager", entityManager);
        PostOperativeRecovery recovery = new PostOperativeRecovery();
        OtBooking booking = new OtBooking();
        booking.setOtBookingId(1L);
        recovery.setOtBooking(booking);
        when(recoveryRepository.findFirstByOtSurgeryExecution_OtSurgeryExecutionIdOrderByPostOperativeRecoveryIdDesc(2L))
                .thenReturn(Optional.of(recovery));
        when(bookingRepository.findLockedByOtBookingId(1L)).thenReturn(Optional.of(booking));
        return recovery;
    }

    @Test void duplicateConfirmationDoesNotMoveBedAgain() {
        recovery().setTransferStatus("C");
        PostRecoveryPatientTransferRequest request = new PostRecoveryPatientTransferRequest();
        request.setOtSurgeryExecutionId(2L);
        assertThrows(SDDException.class, () -> service.transferFromRecovery(request));
        verifyNoInteractions(ipdPatientService);
        verify(recoveryRepository, never()).save(any());
    }

    @Test void unclearedRecoveryDoesNotMoveBed() {
        recovery().setStatus("P");
        PostRecoveryPatientTransferRequest request = new PostRecoveryPatientTransferRequest();
        request.setOtSurgeryExecutionId(2L);
        assertThrows(SDDException.class, () -> service.transferFromRecovery(request));
        verifyNoInteractions(ipdPatientService);
        verify(recoveryRepository, never()).save(any());
    }
}
