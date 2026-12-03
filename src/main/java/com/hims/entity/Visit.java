package com.hims.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "visit")
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class Visit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "visit_id", nullable = false)
    private Long id;

    @NotNull
    @Column(name = "token_no", nullable = false)
    private Long tokenNo;

    @Column(name = "visit_date")
    private LocalDateTime visitDate;

    @UpdateTimestamp
    @Column(name = "last_chg_date")
    private LocalDateTime lastChgDate;

    @Size(max = 1)
    @NotNull
    @Column(name = "visit_status", nullable = false, length = 1)
    private String visitStatus;

    @Column(name = "priority")
    private Long priority;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "department_id")
    private MasDepartment department;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "doctor_id")
    private User doctor;

    @Size(max = 100)
    @Column(name = "doctor_name", length = 100)
    private String doctorName;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false)
    private Patient patient;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "hospital_id", nullable = false)
    private MasHospital hospital;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ini_doctor_id")
    private User iniDoctor;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "session_id")
    private MasOpdSession session;

    @Size(max = 1)
    @NotNull
    @Column(name = "billing_status", nullable = false, length = 1)
    private String billingStatus;

    @Column(name = "start_time")
    private LocalDateTime startTime;

    @Column(name = "end_time")
    private LocalDateTime endTime;

    @Size(max = 1)
    @Column(name = "pre_consultation", length = 1)
    private String preConsultation;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "billing_hd_id")
    private BillingHeader billingHd;

    @Column(name="visit_type",length=1)
    private String visitType;

    @Size(max = 2)
    @Column(name = "display_patient_status", length = 2)
    private String displayPatientStatus;


    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_reason_id")
    private MasAppointmentChangeReason reason;

    @Column(name = "cancelled_datetime")
    private LocalDateTime cancelledDateTime;

    @Column(name = "cancelled_by")
    private String cancelledBy;

    @Size(max = 1)
    @Column(name = "abha_linked", length = 1)
    private String abhaLinked = "N";          // Y once ABDM confirms the link

    @Column(name = "abha_linked_at")
    private LocalDateTime abhaLinkedAt;

}
