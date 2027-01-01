package com.digithink.zsretail.core.erp.controller;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.support.CronSequenceGenerator;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.digithink.zsretail.core.erp.dto.ErpSyncJobViewDTO;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.service.ErpJobRuns;
import com.digithink.zsretail.core.erp.service.ErpSyncCheckpointService;
import com.digithink.zsretail.core.erp.service.ErpSyncJobRunner;
import com.digithink.zsretail.core.erp.service.ErpSyncJobService;
import com.digithink.zsretail.core.erp.util.CronExpressionParser;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.security.SystemRoles;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;
import com.digithink.zsretail.erp.api.dto.ErpJobStatisticsDTO;
import com.digithink.zsretail.erp.api.dto.ErpSyncJobEnabledDTO;
import com.digithink.zsretail.erp.api.dto.ErpSyncJobUpdateDTO;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("admin/erp/jobs")
@RequiredArgsConstructor
public class ErpSyncJobAdminController {

	private static final Logger LOGGER = LoggerFactory.getLogger(ErpSyncJobAdminController.class);

	private final ErpSyncJobService jobService;
	private final ErpSyncCheckpointService checkpointService;
	private final GeneralSetupService generalSetupService;
	private final CurrentUserProvider currentUserProvider;
	private final ErpSyncJobRunner jobRunner;
	private final com.digithink.zsretail.core.erp.service.ErpJobStatisticsService statisticsService;
	private final ErpJobRuns runs;

	/** 3.14.0: without the jobs the connector in effect does nothing for. */
	@GetMapping
	public ResponseEntity<List<ErpSyncJobViewDTO>> getJobs() {
		ensureAdminAccess();

		List<ErpSyncJob> jobs = new ArrayList<>(jobService.findShownJobs());
		jobs.sort(Comparator.comparing(ErpSyncJob::getJobType));
		Map<ErpSyncJobType, String> checkpointCodes = ErpSyncCheckpointService.getCheckpointCodes();

		List<ErpSyncJobViewDTO> response = new ArrayList<>(jobs.size());
		for (ErpSyncJob job : jobs) {
			response.add(mapToDto(job, checkpointCodes));
		}

		return ResponseEntity.ok(response);
	}

	/** 3.14.0: 409 JOB_RUNNING {error, code} while the job runs, whoever started it: nothing is done ({@link ErpJobRuns}). */
	@PostMapping("{id}/run")
	public ResponseEntity<?> runJobNow(@PathVariable Long id) {
		ensureAdminAccess();

		try (ErpJobRuns.Turn turn = runs.take(id)) {
			if (turn == null) {
				Map<String, Object> busy = new LinkedHashMap<>();
				busy.put("error", "This ERP job is already running.");
				busy.put("code", ErpJobRuns.JOB_RUNNING);
				return ResponseEntity.status(HttpStatus.CONFLICT).body(busy);
			}
			return runNow(id);
		}
	}

	private ResponseEntity<?> runNow(Long id) {
		ErpSyncJob job = jobService.findById(id)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job not found"));

		try {
			jobRunner.run(job);
			// 3.14.0: the job as it is now, a change made during the run included, never the one read before it
			return ResponseEntity.ok(mapToDto(jobService.finished(id, "SUCCESS", LocalDateTime.now()).orElse(job)));
		} catch (ErpSyncWarningException warning) {
			LOGGER.warn("ERP job {} run triggered warning: {}", job.getJobType(), warning.getMessage());
			jobService.finished(id, "WARNING", LocalDateTime.now());
			return ResponseEntity.status(HttpStatus.BAD_REQUEST)
					.body(java.util.Collections.singletonMap("error", warning.getMessage()));
		} catch (Exception ex) {
			LOGGER.error("Failed to execute ERP job {} immediately: {}", job.getJobType(), ex.getMessage(), ex);
			jobService.finished(id, "ERROR", LocalDateTime.now());
			throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, ex.getMessage(), ex);
		}
	}

	@PatchMapping("{id}")
	public ResponseEntity<ErpSyncJobViewDTO> updateEnabled(@PathVariable Long id,
			@RequestBody ErpSyncJobEnabledDTO enabledDto) {
		ensureAdminAccess();

		if (enabledDto.getEnabled() == null) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enabled field is required");
		}

		return changed(id, null, null, enabledDto.getEnabled());
	}

	@PutMapping("{id}")
	public ResponseEntity<ErpSyncJobViewDTO> updateJob(@PathVariable Long id,
			@RequestBody ErpSyncJobUpdateDTO updateDto) {
		ensureAdminAccess();

		if (updateDto.getCronExpression() != null) {
			// Validate CRON expression
			try {
				new CronSequenceGenerator(updateDto.getCronExpression());
			} catch (IllegalArgumentException ex) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
						"Invalid CRON expression: " + ex.getMessage());
			}
		}

		return changed(id, updateDto.getDescription(), updateDto.getCronExpression(), updateDto.getEnabled());
	}

	private ResponseEntity<ErpSyncJobViewDTO> changed(Long id, String description, String cronExpression, Boolean enabled) {
		return ResponseEntity.ok(mapToDto(jobService.change(id, description, cronExpression, enabled)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job not found"))));
	}

	@GetMapping("{id}/statistics")
	public ResponseEntity<ErpJobStatisticsDTO> getStatistics(@PathVariable Long id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fromDate,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime toDate) {
		ensureAdminAccess();

		ErpSyncJob job = jobService.findById(id)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job not found"));

		ErpJobStatisticsDTO statistics = statisticsService.getStatistics(job.getJobType(), fromDate, toDate);
		return ResponseEntity.ok(statistics);
	}

	private ErpSyncJobViewDTO mapToDto(ErpSyncJob job) {
		return mapToDto(job, ErpSyncCheckpointService.getCheckpointCodes());
	}

	private ErpSyncJobViewDTO mapToDto(ErpSyncJob job, Map<ErpSyncJobType, String> checkpointCodes) {
		ErpSyncJobViewDTO dto = new ErpSyncJobViewDTO();
		dto.setId(job.getId());
		dto.setJobType(job.getJobType());
		dto.setDescription(job.getDescription());
		dto.setCronExpression(job.getCronExpression());
		dto.setEnabled(job.getEnabled());
		dto.setLastRunAt(job.getLastRunAt());
		dto.setNextRunAt(job.getNextRunAt());
		dto.setLastStatus(job.getLastStatus());

		String checkpointCode = checkpointCodes.get(job.getJobType());
		dto.setCheckpointCode(checkpointCode);
		if (checkpointCode != null) {
			dto.setCheckpointValue(generalSetupService.findValueByCode(checkpointCode));
			checkpointService.resolveLastSync(job.getJobType()).ifPresent(dto::setLastCheckpointAt);
		}

		// Set human-readable CRON description
		if (job.getCronExpression() != null) {
			dto.setCronDescription(CronExpressionParser.toHumanReadable(job.getCronExpression()));
		}

		return dto;
	}

	private void ensureAdminAccess() {
		UserAccount currentUser = currentUserProvider.getCurrentUser();
		if (!SystemRoles.isAdmin(currentUser)) { // step E: the system role ADMIN
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin privileges required");
		}
	}
}
