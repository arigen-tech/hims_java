package com.hims.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "ot_surgery_execution", schema = "public", uniqueConstraints = {
        @UniqueConstraint(name = "uk_surgery_execution_booking_detail", columnNames = {"ot_booking_id", "ot_booking_request_dt_id"})
}, indexes = {
        @Index(name = "idx_ot_surgery_execution_booking", columnList = "ot_booking_id"),
        @Index(name = "idx_ot_surgery_execution_request_dt", columnList = "ot_booking_request_dt_id"),
        @Index(name = "idx_ose_room_id", columnList = "room_id"),
        @Index(name = "idx_ose_bed_id", columnList = "bed_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OtSurgeryExecution {
    @Column(name = "received_datetime")
    private LocalDateTime receivedDatetime;

    @Column(name = "received_by", length = 50)
    private String receivedBy;

    @Column(name = "handover_given_by", length = 50)
    private String handoverGivenBy;

    @Column(name = "receiving_remarks", columnDefinition = "text")
    private String receivingRemarks;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "room_id", foreignKey = @ForeignKey(name = "fk_ose_room"))
    private MasRoom room;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "bed_id", foreignKey = @ForeignKey(name = "fk_ose_bed"))
    private MasBed bed;
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "ot_surgery_execution_id", nullable = false)
    private Long otSurgeryExecutionId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ot_booking_id", nullable = false)
    private OtBooking otBooking;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ot_booking_request_dt_id", nullable = false)
    private OtBookingRequestDt otBookingRequestDt;

    @Column(name = "surgery_start_datetime")
    private LocalDateTime surgeryStartDatetime;

    @Column(name = "surgery_end_datetime")
    private LocalDateTime surgeryEndDatetime;

    @Builder.Default
    @Column(name = "execution_status", nullable = false, length = 20)
    private String executionStatus = "IN_PROGRESS";

    @Column(name = "procedure_confirmed", length = 1)
    private String procedureConfirmed;

    @Column(name = "instrument_count_correct", length = 1)
    private String instrumentCountCorrect;

    @Column(name = "specimen_label_verified", length = 1)
    private String specimenLabelVerified;

    @Column(name = "equipment_issues_reviewed", length = 1)
    private String equipmentIssuesReviewed;

    @Column(name = "recovery_concerns_reviewed", length = 1)
    private String recoveryConcernsReviewed;

    @Column(name = "signout_remarks", columnDefinition = "text")
    private String signoutRemarks;

    @Column(name = "additional_surgery_remark", columnDefinition = "text")
    private String additionalSurgeryRemark;

    @Column(name = "signout_verified_by", length = 200)
    private String signoutVerifiedBy;

    @Column(name = "signout_verified_datetime")
    private LocalDateTime signoutVerifiedDatetime;

    @Column(name = "finalized_by", length = 200)
    private String finalizedBy;

    @Column(name = "finalized_datetime")
    private LocalDateTime finalizedDatetime;

    @Column(name = "remarks", columnDefinition = "text")
    private String remarks;

    @Builder.Default
    @Column(name = "status", nullable = false, length = 1)
    private String status = "Y";

    @Column(name = "last_chg_by", length = 200)
    private String lastChgBy;

    @UpdateTimestamp
    @Column(name = "last_chg_date", nullable = false)
    private LocalDateTime lastChgDate;
}
