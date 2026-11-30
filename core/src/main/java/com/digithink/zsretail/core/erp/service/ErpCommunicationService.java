package com.digithink.zsretail.core.erp.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.core.erp.enumeration.ErpTrackingLevel;
import com.digithink.zsretail.core.erp.model.ErpCommunication;
import com.digithink.zsretail.core.erp.repository.ErpCommunicationRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.ErpHttpCall;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ErpCommunicationService {

	private static final Logger LOGGER = LoggerFactory.getLogger(ErpCommunicationService.class);
	public static final String GENERAL_SETUP_TRACKING_KEY = "ERP_SYNC_TRACKING_LEVEL";

	private final ErpCommunicationRepository communicationRepository;
	private final GeneralSetupService generalSetupService;
	private final ObjectMapper objectMapper;

	public void logOperation(ErpSyncOperation operation, Object request, Object response, ErpCommunicationStatus status,
			String url, String errorMessage, LocalDateTime startedAt, LocalDateTime completedAt) {

		if (!kept(resolveTrackingLevel(), status)) {
			return;
		}

		ErpCommunication entry = new ErpCommunication();
		entry.setOperation(operation);
		entry.setStatus(status);
		entry.setRequestPayload(toJsonSafely(request));
		entry.setResponsePayload(toJsonSafely(response));
		entry.setUrl(cutUrl(url));
		entry.setErrorMessage(errorMessage);
		entry.setStartedAt(startedAt != null ? startedAt : LocalDateTime.now());
		entry.setCompletedAt(completedAt != null ? completedAt : LocalDateTime.now());
		entry.setDurationMs(calculateDuration(entry.getStartedAt(), entry.getCompletedAt()));
		entry.setCreatedBy("System");
		entry.setUpdatedBy("System");

		communicationRepository.save(entry);
	}

	/**
	 * 3.6.0: one row per HTTP call of an operation (ErpCallTrace), in order: its method, url, HTTP status, duration and
	 * bodies. A call answered in 2xx is SUCCESS, any other (no answer included) ERROR, with the exception when there was
	 * no answer. The last call carries the operation's outcome: its status (an operation that failed after answers in
	 * 2xx, or succeeded on an answer the connector accepts, such as a closing "already received") and its message. The
	 * tracking level applies to each row.
	 */
	public void logCalls(ErpSyncOperation operation, List<ErpHttpCall> calls, ErpCommunicationStatus outcome,
			String outcomeMessage) {
		ErpTrackingLevel level = resolveTrackingLevel();
		for (int i = 0; i < calls.size(); i++) {
			ErpHttpCall call = calls.get(i);
			ErpCommunicationStatus status = call.isSuccess() ? ErpCommunicationStatus.SUCCESS
					: ErpCommunicationStatus.ERROR;
			String message = call.getError();
			if (i == calls.size() - 1 && outcome != null) {
				status = outcome;
				if (outcomeMessage != null) {
					message = outcomeMessage;
				}
			}
			if (!kept(level, status)) {
				continue;
			}
			ErpCommunication entry = new ErpCommunication();
			entry.setOperation(operation);
			entry.setStatus(status);
			entry.setHttpMethod(call.getMethod());
			entry.setHttpStatus(call.getStatus());
			entry.setUrl(cutUrl(call.getUrl()));
			entry.setRequestPayload(call.getRequestBody());
			entry.setResponsePayload(call.getResponseBody());
			entry.setErrorMessage(message);
			entry.setStartedAt(call.getStartedAt());
			entry.setCompletedAt(call.getStartedAt().plusNanos(call.getDurationMs() * 1_000_000L));
			entry.setDurationMs(call.getDurationMs());
			entry.setCreatedBy("System");
			entry.setUpdatedBy("System");
			communicationRepository.save(entry);
		}
	}

	private static boolean kept(ErpTrackingLevel level, ErpCommunicationStatus status) {
		if (level == ErpTrackingLevel.ERRORS_ONLY && status != ErpCommunicationStatus.ERROR) {
			return false;
		}
		return !(level == ErpTrackingLevel.ERRORS_AND_WARNINGS && status == ErpCommunicationStatus.SUCCESS);
	}

	private static String cutUrl(String url) {
		return url == null || url.length() <= ErpCommunication.URL_MAX ? url
				: url.substring(0, ErpCommunication.URL_MAX);
	}

	private ErpTrackingLevel resolveTrackingLevel() {
		String value = generalSetupService.findValueByCode(GENERAL_SETUP_TRACKING_KEY);
		if (value == null) {
			return ErpTrackingLevel.ERRORS_ONLY;
		}
		try {
			return ErpTrackingLevel.valueOf(value.trim().toUpperCase());
		} catch (IllegalArgumentException ex) {
			LOGGER.warn("Unknown ERP tracking level '{}', defaulting to ERRORS_ONLY", value);
			return ErpTrackingLevel.ERRORS_ONLY;
		}
	}

	private String toJsonSafely(Object value) {
		if (value == null) {
			return null;
		}
		// For simple String values (like URLs for GET requests), store as-is without JSON quotes
		if (value instanceof String) {
			return (String) value;
		}
		try {
			return objectMapper.writeValueAsString(value);
		} catch (JsonProcessingException ex) {
			LOGGER.warn("Unable to serialize ERP payload: {}", ex.getMessage());
			return value.toString();
		}
	}

	private Long calculateDuration(LocalDateTime start, LocalDateTime end) {
		if (start == null || end == null) {
			return null;
		}
		return Duration.between(start, end).toMillis();
	}
}
