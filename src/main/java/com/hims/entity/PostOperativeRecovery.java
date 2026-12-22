package com.hims.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

@Entity
@Table(name = "post_operative_recovery", schema = "public")
@Getter
@Setter
@NoArgsConstructor
public class PostOperativeRecovery {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "post_operative_recovery_id")
    private Long postOperativeRecoveryId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "inpatient_id", nullable = false)
    private Inpatient inpatient;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ot_booking_id", nullable = false)
    private OtBooking otBooking;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ot_surgery_execution_id", nullable = false)
    private OtSurgeryExecution otSurgeryExecution;

    @Column(name = "airway_status", length = 50)
    private String airwayStatus;

    @Column(name = "oxygen_support", length = 50)
    private String oxygenSupport;

    @Column(name = "nausea_vomiting", length = 50)
    private String nauseaVomiting;

    @Column(name = "active_bleeding", length = 1)
    private String activeBleeding;

    @Column(name = "consciousness", length = 50)
    private String consciousness;

    @Column(name = "aldrete_score")
    private Short aldreteScore;

    @Column(name = "clearance_status", length = 50, nullable = false)
    private String clearanceStatus;

    @Column(name = "cleared_by")
    private String clearedBy;

    @Column(name = "clearance_datetime")
    private LocalDateTime clearanceDatetime;

    @Column(name = "assessment_remarks", columnDefinition = "text")
    private String assessmentRemarks;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "status_id", referencedColumnName = "booking_status_id", nullable = false)
    private MasOtBookingStatus bookingStatus;

    @Column(name = "surgeon_instructions", columnDefinition = "text")
    private String surgeonInstructions;

    @Column(name = "anaesthetist_instructions", columnDefinition = "text")
    private String anaesthetistInstructions;

    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "created_date", nullable = false)
    private LocalDateTime createdDate;
    @Column(name = "last_chg_by")
    private String lastChgBy;
    @Column(name = "last_chg_date")
    private LocalDateTime lastChgDate;
    @Column(name = "transfer_datetime")
    private LocalDateTime transferDatetime;
    @Column(name = "accompanied_by")
    private String accompaniedBy;
    @Column(name = "transfer_mode", length = 50)
    private String transferMode;
    @Column(name = "reason_for_transfer", columnDefinition = "text")
    private String reasonForTransfer;
    @Column(name = "transfer_remarks", columnDefinition = "text")
    private String transferRemarks;
    @Column(name = "transferred_by")
    private String transferredBy;
    @Column(name = "from_ward_id")
    private Long fromWardId;
    @Column(name = "from_bed_id")
    private Long fromBedId;
    @Column(name = "to_ward_id")
    private Long toWardId;
    @Column(name = "to_bed_id")
    private Long toBedId;
}
