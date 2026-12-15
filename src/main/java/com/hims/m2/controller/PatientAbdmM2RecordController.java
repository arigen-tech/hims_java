package com.hims.m2.controller;


import com.hims.m2.service.PatientAbdmM2RecordService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Slf4j
@RestController
@RequestMapping("/api/v1/abdm/m2/records")
@RequiredArgsConstructor
public class PatientAbdmM2RecordController {

    private final PatientAbdmM2RecordService patientAbdmM2RecordService;

    @GetMapping("/count/{patientId}")
    public ResponseEntity<?> getPatientRecordCountsForAbdmM2(
            @PathVariable Long patientId,
            @RequestParam String hiType
    ){

        return ResponseEntity.ok(patientAbdmM2RecordService.getPatientRecordCountsForAbdmM2(
                patientId,
                hiType
                )
        );
    }


    @GetMapping("/{patientId}")
    public ResponseEntity<?> getPatientRecordsForAbdmM2WrtPatient(
            @PathVariable Long patientId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "5") int size,
            @RequestParam String hiType,
            @RequestParam(required = false) String abhaLinkedStatus
    ){

        return ResponseEntity.ok(patientAbdmM2RecordService.getPatientRecordsForAbdmM2WrtPatient(
                patientId,
                page,
                size,
                hiType,
                abhaLinkedStatus)
        );
    }

    @GetMapping("/abdm-hie-details")
    public ResponseEntity<?> getAbdmHieDetails(
            @RequestParam String source,
            @RequestParam Long sourceId) {
        return ResponseEntity.ok(patientAbdmM2RecordService.getAbdmHieDetails(source, sourceId));
    }


}
