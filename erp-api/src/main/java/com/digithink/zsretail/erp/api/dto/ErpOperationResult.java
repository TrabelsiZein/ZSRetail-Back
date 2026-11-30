package com.digithink.zsretail.erp.api.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public class ErpOperationResult {

	private boolean success;
	private String externalReference;
	private String url; // The HTTP endpoint URL that was called
	private String message;
	private Object actualRequestPayload; // The actual request sent to ERP (e.g., NAV-specific DTO)
	private Object actualResponsePayload; // The actual response from ERP (e.g., HTTP response body)

	public static ErpOperationResult success(String externalReference) {
		ErpOperationResult result = new ErpOperationResult();
		result.setSuccess(true);
		result.setExternalReference(externalReference);
		return result;
	}

	public static ErpOperationResult success(String externalReference, Object actualRequestPayload) {
		ErpOperationResult result = new ErpOperationResult();
		result.setSuccess(true);
		result.setExternalReference(externalReference);
		result.setActualRequestPayload(actualRequestPayload);
		return result;
	}

	public static ErpOperationResult success(String externalReference, Object actualRequestPayload,
			Object actualResponsePayload) {
		return success(externalReference, actualRequestPayload, actualResponsePayload, null);
	}

	public static ErpOperationResult success(String externalReference, Object actualRequestPayload,
			Object actualResponsePayload, String url) {
		ErpOperationResult result = new ErpOperationResult();
		result.setSuccess(true);
		result.setExternalReference(externalReference);
		result.setUrl(url);
		result.setActualRequestPayload(actualRequestPayload);
		result.setActualResponsePayload(actualResponsePayload);
		return result;
	}

	public static ErpOperationResult failure(String message) {
		ErpOperationResult result = new ErpOperationResult();
		result.setSuccess(false);
		result.setMessage(message);
		return result;
	}

	public static ErpOperationResult failure(String message, Object actualRequestPayload) {
		ErpOperationResult result = new ErpOperationResult();
		result.setSuccess(false);
		result.setMessage(message);
		result.setActualRequestPayload(actualRequestPayload);
		return result;
	}

	public static ErpOperationResult failure(String message, Object actualRequestPayload,
			Object actualResponsePayload) {
		return failure(message, actualRequestPayload, actualResponsePayload, null);
	}

	public static ErpOperationResult failure(String message, Object actualRequestPayload, Object actualResponsePayload,
			String url) {
		ErpOperationResult result = new ErpOperationResult();
		result.setSuccess(false);
		result.setMessage(message);
		result.setUrl(url);
		result.setActualRequestPayload(actualRequestPayload);
		result.setActualResponsePayload(actualResponsePayload);
		return result;
	}

	public boolean isSuccess() {
		return success;
	}

	public void setSuccess(boolean success) {
		this.success = success;
	}

	public String getExternalReference() {
		return externalReference;
	}

	public void setExternalReference(String externalReference) {
		this.externalReference = externalReference;
	}

	public String getMessage() {
		return message;
	}

	public void setMessage(String message) {
		this.message = message;
	}

	public Object getActualRequestPayload() {
		return actualRequestPayload;
	}

	public void setActualRequestPayload(Object actualRequestPayload) {
		this.actualRequestPayload = actualRequestPayload;
	}

	public Object getActualResponsePayload() {
		return actualResponsePayload;
	}

	public void setActualResponsePayload(Object actualResponsePayload) {
		this.actualResponsePayload = actualResponsePayload;
	}

	public String getUrl() {
		return url;
	}

	public void setUrl(String url) {
		this.url = url;
	}

	/**
	 * 3.1.1: what the connector wants said once per run, whatever the outcome (e.g. a check the ERP does not allow);
	 * TicketExportService writes each distinct one once per export run, in the log and the communications log.
	 */
	private final List<String> warnings = new ArrayList<>();

	public List<String> getWarnings() {
		return warnings;
	}

	/**
	 * 3.6.0: why a failure failed, when the connector knows it (null otherwise, and on a success): the ERP not reached
	 * (nothing sent), no answer in time after sending (it may have been done), or the ERP's refusal.
	 */
	private ErpFailure failure;

	public ErpFailure getFailure() {
		return failure;
	}

	public void setFailure(ErpFailure failure) {
		this.failure = failure;
	}

	/** Sets {@link #getFailure()}; returns this result. */
	public ErpOperationResult withFailure(ErpFailure failure) {
		this.failure = failure;
		return this;
	}

	/** Adds a warning (a blank one is ignored); returns this result. */
	public ErpOperationResult addWarning(String warning) {
		if (warning != null && !warning.trim().isEmpty()) {
			warnings.add(warning.trim());
		}
		return this;
	}

	/**
	 * 3.6.0: a success that posted nothing because the ERP already holds a document under this number (found by the
	 * connector's lookup). Core then compares {@link #getErpAmount()} (and {@link #getErpCount()}) with its own
	 * document's (ErpAmountConflict): a different amount is not a green success. False: posted now, or a connector that
	 * does not say (EMTOP, ZEN).
	 */
	private boolean alreadyInErp;

	/**
	 * 3.6.0, with {@link #isAlreadyInErp()}: the amount the ERP holds for the document it found (a ticket's or a return's
	 * total TTC, a closing's receipts); null: the connector does not know it (then nothing is compared).
	 */
	private BigDecimal erpAmount;

	/** 3.6.0, with {@link #isAlreadyInErp()}: a count the ERP holds for it (a closing's payment lines); null: none. */
	private Integer erpCount;

	public boolean isAlreadyInErp() {
		return alreadyInErp;
	}

	public void setAlreadyInErp(boolean alreadyInErp) {
		this.alreadyInErp = alreadyInErp;
	}

	public BigDecimal getErpAmount() {
		return erpAmount;
	}

	public void setErpAmount(BigDecimal erpAmount) {
		this.erpAmount = erpAmount;
	}

	public Integer getErpCount() {
		return erpCount;
	}

	public void setErpCount(Integer erpCount) {
		this.erpCount = erpCount;
	}

	/**
	 * 3.6.0: marks the result as a document already in the ERP, with what the ERP holds for it (each may be null);
	 * returns this result.
	 */
	public ErpOperationResult alreadyInErp(BigDecimal amount, Integer count) {
		this.alreadyInErp = true;
		this.erpAmount = amount;
		this.erpCount = count;
		return this;
	}
}
