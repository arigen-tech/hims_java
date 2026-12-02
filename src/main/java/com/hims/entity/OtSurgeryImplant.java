package com.hims.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "ot_surgery_implant", schema = "public", indexes =
        @Index(name = "idx_ot_surgery_implant_execution", columnList = "ot_surgery_execution_id"))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class OtSurgeryImplant {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "ot_surgery_implant_id", nullable = false)
    private Long otSurgeryImplantId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ot_surgery_execution_id", nullable = false)
    private OtSurgeryExecution otSurgeryExecution;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "item_name", nullable = false, length = 250)
    private String itemName;

    @Builder.Default
    @Column(name = "quantity", nullable = false, precision = 12, scale = 2)
    private BigDecimal quantity = BigDecimal.ONE;

    @Column(name = "manufacturer", length = 200)
    private String manufacturer;

    @Column(name = "batch_no", length = 100)
    private String batchNo;

    @Column(name = "serial_no", length = 100)
    private String serialNo;

    @Column(name = "implant_site", length = 200)
    private String implantSite;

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
