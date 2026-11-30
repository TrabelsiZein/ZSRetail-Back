package com.digithink.zsretail.core.erp.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.Lob;
import javax.persistence.Table;

import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.core.model._BaseEntity;

/**
 * Entity used to track every communication exchange with an external ERP.
 */
@Entity
@Table(name = "ERP_COMMUNICATION")
public class ErpCommunication extends _BaseEntity {

	/** The length of the url column (db/3.6.0/update.sql). */
	public static final int URL_MAX = 2048;

	@Enumerated(EnumType.STRING)
	@Column(name = "operation", nullable = false, length = 64)
	private ErpSyncOperation operation;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 32)
	private ErpCommunicationStatus status;

	@Lob
	@Column(name = "request_payload")
	private String requestPayload;

	@Lob
	@Column(name = "response_payload")
	private String responsePayload;

	/** 3.6.0: 2048 (512 before): the url of one HTTP call, its query included. */
	@Column(name = "url", length = URL_MAX)
	private String url;

	/** 3.6.0: the HTTP method of the call (GET, POST, PATCH...); null: a row that is not one call (a warning, a summary). */
	@Column(name = "http_method", length = 16)
	private String httpMethod;

	/** 3.6.0: the HTTP status the ERP answered; null: no answer (not reachable, timeout) or a row that is not one call. */
	@Column(name = "http_status")
	private Integer httpStatus;

	@Column(name = "started_at")
	private LocalDateTime startedAt;

	@Column(name = "completed_at")
	private LocalDateTime completedAt;

	@Column(name = "duration_ms")
	private Long durationMs;

	@Lob
	@Column(name = "error_message")
	private String errorMessage;

	public ErpSyncOperation getOperation() {
		return operation;
	}

	public void setOperation(ErpSyncOperation operation) {
		this.operation = operation;
	}

	public ErpCommunicationStatus getStatus() {
		return status;
	}

	public void setStatus(ErpCommunicationStatus status) {
		this.status = status;
	}

	public String getRequestPayload() {
		return requestPayload;
	}

	public void setRequestPayload(String requestPayload) {
		this.requestPayload = requestPayload;
	}

	public String getResponsePayload() {
		return responsePayload;
	}

	public void setResponsePayload(String responsePayload) {
		this.responsePayload = responsePayload;
	}

	public String getUrl() {
		return url;
	}

	public void setUrl(String url) {
		this.url = url;
	}

	public String getHttpMethod() {
		return httpMethod;
	}

	public void setHttpMethod(String httpMethod) {
		this.httpMethod = httpMethod;
	}

	public Integer getHttpStatus() {
		return httpStatus;
	}

	public void setHttpStatus(Integer httpStatus) {
		this.httpStatus = httpStatus;
	}

	public LocalDateTime getStartedAt() {
		return startedAt;
	}

	public void setStartedAt(LocalDateTime startedAt) {
		this.startedAt = startedAt;
	}

	public LocalDateTime getCompletedAt() {
		return completedAt;
	}

	public void setCompletedAt(LocalDateTime completedAt) {
		this.completedAt = completedAt;
	}

	public Long getDurationMs() {
		return durationMs;
	}

	public void setDurationMs(Long durationMs) {
		this.durationMs = durationMs;
	}

	public String getErrorMessage() {
		return errorMessage;
	}

	public void setErrorMessage(String errorMessage) {
		this.errorMessage = errorMessage;
	}
}

