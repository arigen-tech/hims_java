package com.hims.m2.schedular;

import com.hims.m2.request.CareContextLinkRequest;
import com.hims.m2.service.CareContextLinkService;
import com.hims.m2.util.AutoLinkFinder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Links final records to ABDM on a schedule. Everything is configurable in application.properties.
 * ShedLock makes sure only one machine runs it at a time.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AbdmAutoLinkScheduler {

    @Value("${abdm.autolink.enabled:false}")
    private boolean enabled;
    @Value("${abdm.autolink.zone:Asia/Kolkata}")
    private String zone;
    @Value("${abdm.autolink.start-hour:0}")
    private int startHour;
    @Value("${abdm.autolink.end-hour:24}")
    private int endHour;
    @Value("${abdm.autolink.max-runs-per-day:0}")
    private int maxRunsPerDay;
    @Value("${abdm.autolink.max-patients-per-run:50}")
    private int maxPatients;
    @Value("${abdm.autolink.max-contexts-per-patient:20}")
    private int maxContexts;
    @Value("${abdm.autolink.max-records-per-source:500}")
    private int maxPerSource;
    @Value("${abdm.autolink.delay-between-patients-ms:1000}")
    private long delayMs;
    @Value("${abdm.autolink.max-run-minutes:20}")
    private int maxRunMinutes;
    @Value("${abdm.autolink.retry-cooldown-hours:6}")
    private int cooldownHours;
    @Value("${abdm.autolink.only-with-stored-token:true}")
    private boolean onlyWithToken;

    private final AutoLinkFinder finder;
    private final CareContextLinkService linkService;
    private final JdbcTemplate jdbc;

    @Scheduled(cron = "${abdm.autolink.cron:0 0/30 * * * *}", zone = "${abdm.autolink.zone:Asia/Kolkata}")
    @SchedulerLock(name = "abdmAutoLink",
            lockAtMostFor = "${abdm.autolink.lock-at-most-for:PT25M}",
            lockAtLeastFor = "${abdm.autolink.lock-at-least-for:PT1M}")
    public void run() {
        if (!enabled) return;

        ZoneId z = ZoneId.of(zone);
        LocalDateTime now = LocalDateTime.now(z);
        if (now.getHour() < startHour || now.getHour() >= endHour) return;
        if (maxRunsPerDay > 0) {
            Integer today = jdbc.queryForObject("select count(*) from abdm_autolink_run where started_at >= ?",
                    Integer.class, Timestamp.valueOf(now.toLocalDate().atStartOfDay()));
            if (today != null && today >= maxRunsPerDay) return;
        }

        long runId = jdbc.queryForObject(
                "insert into abdm_autolink_run (started_at, status) values (?, 'RUNNING') returning id",
                Long.class, Timestamp.valueOf(now));
        long deadline = System.currentTimeMillis() + maxRunMinutes * 60_000L;

        int found = 0, skipped = 0, attempted = 0, submitted = 0, failed = 0, contexts = 0;
        List<String> notes = new ArrayList<>();
        String status = "DONE";

        try {
            Map<Long, List<AutoLinkFinder.Cand>> byPatient = new LinkedHashMap<>();
            for (AutoLinkFinder.Cand c : finder.findAll(maxPerSource)) {
                byPatient.computeIfAbsent(c.patientId(), k -> new ArrayList<>()).add(c);
            }
            found = byPatient.size();
            Set<String> tried = finder.patientsTriedSince(now.minusHours(cooldownHours));

            for (Map.Entry<Long, List<AutoLinkFinder.Cand>> e : byPatient.entrySet()) {
                if (attempted >= maxPatients || System.currentTimeMillis() > deadline) break;
                Long pid = e.getKey();

                String skip = null;
                AutoLinkFinder.PatientInfo pi = finder.load(pid);
                if (tried.contains(String.valueOf(pid))) skip = "recent attempt, cooling down";
                else if (pi == null) skip = "patient or ABHA mapping not found";
                else if (isBlank(pi.abhaNumber()) || isBlank(pi.abhaAddress())) skip = "ABHA number or address missing";
                else if (isBlank(pi.name()) || isBlank(pi.gender())) skip = "name or gender missing";
                else if (onlyWithToken && !finder.hasStoredToken(pid, pi.abhaAddress())) skip = "no stored link token";
                else if (!onlyWithToken && pi.yearOfBirth() == null) skip = "date of birth missing";
                if (skip != null) {
                    skipped++;
                    log.info("AutoLink run={} patient={} skipped: {}", runId, pid, skip);
                    continue;
                }

                CareContextLinkRequest req = new CareContextLinkRequest();
                req.setPatientId(String.valueOf(pid));
                req.setPatientName(pi.name());
                req.setGender(pi.gender());
                req.setYearOfBirth(pi.yearOfBirth());
                req.setAbhaNumber(pi.abhaNumber());
                req.setAbhaAddress(pi.abhaAddress());
                List<CareContextLinkRequest.Ctx> list = new ArrayList<>();
                for (AutoLinkFinder.Cand c : e.getValue()) {
                    if (list.size() >= maxContexts) break;
                    CareContextLinkRequest.Ctx ctx = new CareContextLinkRequest.Ctx();
                    ctx.setSource(c.source());
                    ctx.setSourceId(String.valueOf(c.id()));
                    ctx.setDisplay(c.display());
                    list.add(ctx);
                }
                req.setCareContexts(list);

                attempted++;
                try {
                    String requestId = linkService.initiate(req);
                    submitted++;
                    contexts += list.size();
                    log.info("AutoLink run={} patient={} submitted {} records requestId={}",
                            runId, pid, list.size(), requestId);
                } catch (Exception ex) {
                    failed++;
                    notes.add("patient " + pid + ": " + ex.getMessage());
                    log.warn("AutoLink run={} patient={} failed: {}", runId, pid, ex.getMessage());
                }
                if (delayMs > 0) Thread.sleep(delayMs);
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            status = "FAILED";
            notes.add("interrupted");
        } catch (Exception ex) {
            status = "FAILED";
            notes.add("run failed: " + ex);
            log.error("AutoLink run={} failed", runId, ex);
        }

        String message = String.join(" | ", notes);
        if (message.length() > 4000) message = message.substring(0, 4000);
        jdbc.update("update abdm_autolink_run set finished_at = ?, status = ?, patients_found = ?, "
                        + "patients_skipped = ?, patients_attempted = ?, patients_submitted = ?, "
                        + "patients_failed = ?, contexts_submitted = ?, message = ? where id = ?",
                Timestamp.valueOf(LocalDateTime.now(z)), status, found, skipped, attempted, submitted,
                failed, contexts, message, runId);
        log.info("AutoLink run={} {}: found={} skipped={} attempted={} submitted={} failed={} records={}",
                runId, status, found, skipped, attempted, submitted, failed, contexts);
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
}