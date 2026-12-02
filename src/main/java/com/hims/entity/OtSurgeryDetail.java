package com.hims.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "ot_surgery_detail", schema = "public", indexes =
        @Index(name = "idx_ot_surgery_detail_execution", columnList = "ot_surgery_execution_id"))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class OtSurgeryDetail {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "ot_surgery_detail_id", nullable = false)
    private Long otSurgeryDetailId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ot_surgery_execution_id", nullable = false)
    private OtSurgeryExecution otSurgeryExecution;

    @Column(name = "primary_surgeon_id")
    private Long primarySurgeonId;

    @Column(name = "assistant_surgeon_id")
    private Long assistantSurgeonId;

    @Column(name = "pre_op_diagnosis", columnDefinition = "text")
    private String preOpDiagnosis;

    @Column(name = "post_op_diagnosis", columnDefinition = "text")
    private String postOpDiagnosis;

    @Column(name = "procedure_performed", columnDefinition = "text")
    private String procedurePerformed;

    @Column(name = "operative_findings", columnDefinition = "text")
    private String operativeFindings;

    @Column(name = "operative_notes", columnDefinition = "text")
    private String operativeNotes;

    @Column(name = "estimated_blood_loss_ml", precision = 10, scale = 2)
    private BigDecimal estimatedBloodLossMl;

    @Builder.Default
    @Column(name = "drain_placed", nullable = false, length = 1)
    private String drainPlaced = "N";

    @Builder.Default
    @Column(name = "complication", nullable = false, length = 1)
    private String complication = "N";

    @Column(name = "complication_remarks", columnDefinition = "text")
    private String complicationRemarks;

    @Builder.Default
    @Column(name = "specimen_collected", nullable = false, length = 1)
    private String specimenCollected = "N";

    @Column(name = "post_operative_notes", columnDefinition = "text")
    private String postOperativeNotes;

    @Column(name = "post_operative_instructions", columnDefinition = "text")
    private String postOperativeInstructions;

    @Builder.Default
    @Column(name = "status", nullable = false, length = 1)
    private String status = "Y";

    @Column(name = "last_chg_by", length = 200)
    private String lastChgBy;

    @UpdateTimestamp
    @Column(name = "last_chg_date", nullable = false)
    private LocalDateTime lastChgDate;
}
