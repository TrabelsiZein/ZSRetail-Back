package com.digithink.zsretail.erp.api.dto;

import java.time.LocalDate;

import lombok.Getter;
import lombok.Setter;

/**
 * 3.6.0 (Réception transfert): what the ERP answered to a transfer received (ErpConnector.receiveTransfer). On success
 * its receipt number (also the external reference) and whether nothing is left in transit. On a failure,
 * {@link #getFailure()} says whether the ERP may have received it (NO_ANSWER: read the transfer again before anything
 * else, never send it again blindly).
 */
@Getter
@Setter
public class ErpTransferReceiptResult extends ErpOperationResult {

	/** The transfer's number, as sent. */
	private String transferOrderNo;

	/** The date of the reception, as sent. */
	private LocalDate postingDate;

	/** The ERP's receipt number; null on a failure. */
	private String receiptNo;

	/** True: everything received, the transfer is gone from the ERP; false: some is still in transit; null: unknown. */
	private Boolean completelyReceived;

	/** The same outcome, as a receipt's result without the receipt. */
	public static ErpTransferReceiptResult of(ErpOperationResult result) {
		ErpTransferReceiptResult typed = new ErpTransferReceiptResult();
		typed.setSuccess(result.isSuccess());
		typed.setExternalReference(result.getExternalReference());
		typed.setUrl(result.getUrl());
		typed.setMessage(result.getMessage());
		typed.setActualRequestPayload(result.getActualRequestPayload());
		typed.setActualResponsePayload(result.getActualResponsePayload());
		result.getWarnings().forEach(typed::addWarning);
		typed.setFailure(result.getFailure());
		return typed;
	}

	/** A success: the receipt number (the external reference too) and whether the transfer is completely received. */
	public static ErpTransferReceiptResult received(String transferOrderNo, LocalDate postingDate, String receiptNo,
			Boolean completelyReceived, Object actualRequestPayload, Object actualResponsePayload, String url) {
		ErpTransferReceiptResult result = of(
				ErpOperationResult.success(receiptNo, actualRequestPayload, actualResponsePayload, url));
		result.setTransferOrderNo(transferOrderNo);
		result.setPostingDate(postingDate);
		result.setReceiptNo(receiptNo);
		result.setCompletelyReceived(completelyReceived);
		return result;
	}
}
