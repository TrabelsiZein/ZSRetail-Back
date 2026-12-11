package com.digithink.zsretail.core.erp.service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;

import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.erp.api.ErpCallTrace;
import com.digithink.zsretail.erp.api.ErpConnector;
import com.digithink.zsretail.erp.api.ErpHttpCall;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;
import com.digithink.zsretail.erp.api.dto.ErpCustomerDTO;
import com.digithink.zsretail.erp.api.dto.ErpDeletionLogEntryDTO;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;
import com.digithink.zsretail.erp.api.dto.ErpItemBarcodeDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemCategoryDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemFamilyDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemSectionDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemSubFamilyDTO;
import com.digithink.zsretail.erp.api.dto.ErpLocationDTO;
import com.digithink.zsretail.erp.api.dto.ErpLocationStockDTO;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpPaymentHeaderDTO;
import com.digithink.zsretail.erp.api.dto.ErpPaymentLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpReturnLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpSalesDiscountDTO;
import com.digithink.zsretail.erp.api.dto.ErpSalesOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpSalesOrderResult;
import com.digithink.zsretail.erp.api.dto.ErpSalesPriceDTO;
import com.digithink.zsretail.erp.api.dto.ErpSessionDTO;
import com.digithink.zsretail.erp.api.dto.ErpSupplyInvoiceDTO;
import com.digithink.zsretail.erp.api.dto.ErpSyncFilter;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketLineDTO;
import com.digithink.zsretail.erp.api.dto.PullOperationResult;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ErpSynchronizationManager {

	private static final Logger LOGGER = LoggerFactory.getLogger(ErpSynchronizationManager.class);

	private final ErpConnector erpConnector;
	private final ErpCommunicationService communicationService;

	/**
	 * 3.1.1 (the catalogue job): the catégories. A connector without them answers none and reads nothing (the default of
	 * ErpConnector): then no row is written in the communications log.
	 */
	public List<ErpItemCategoryDTO> pullItemCategories(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.IMPORT_ITEM_CATEGORIES, filter,
				() -> erpConnector.fetchItemCategories(filter), true);
	}

	/** 3.1.1 (the catalogue job): the sections, as {@link #pullItemCategories}. */
	public List<ErpItemSectionDTO> pullItemSections(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.IMPORT_ITEM_SECTIONS, filter,
				() -> erpConnector.fetchItemSections(filter), true);
	}

	public List<ErpItemFamilyDTO> pullItemFamilies(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.IMPORT_ITEM_FAMILIES, filter,
				() -> erpConnector.fetchItemFamilies(filter));
	}

	public List<ErpItemSubFamilyDTO> pullItemSubFamilies(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.IMPORT_ITEM_SUBFAMILIES, filter,
				() -> erpConnector.fetchItemSubFamilies(filter));
	}

	public List<ErpItemDTO> pullItems(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.IMPORT_ITEMS, filter, () -> erpConnector.fetchItems(filter));
	}

	public List<ErpItemBarcodeDTO> pullItemBarcodes(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.IMPORT_ITEM_BARCODES, filter,
				() -> erpConnector.fetchItemBarcodes(filter));
	}

	public List<ErpLocationDTO> pullLocations(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.IMPORT_LOCATIONS, filter,
				() -> erpConnector.fetchLocations(filter));
	}

	/**
	 * 3.6.0, stock in all locations: one item's stock in every location of the ERP, read now, never stored. Logged in the
	 * communications log as READ_LOCATION_STOCK on a failure only (a success writes nothing: the till asks often). A
	 * failed read throws the connector's exception; a connector without the ability throws ErpNotSupportedException.
	 */
	public List<ErpLocationStockDTO> readLocationStock(String itemNo) {
		return executePullOperation(ErpSyncOperation.READ_LOCATION_STOCK, new ErpSyncFilter(),
				() -> erpConnector.fetchLocationStock(itemNo), false, true);
	}

	public List<ErpCustomerDTO> pullCustomers(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.IMPORT_CUSTOMERS, filter,
				() -> erpConnector.fetchCustomers(filter));
	}

	public List<ErpSalesPriceDTO> pullSalesPrices(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.IMPORT_SALES_PRICES, filter,
				() -> erpConnector.fetchSalesPrices(filter));
	}

	public List<ErpSalesDiscountDTO> pullSalesDiscounts(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.IMPORT_SALES_DISCOUNTS, filter,
				() -> erpConnector.fetchSalesDiscounts(filter));
	}

	/**
	 * Invoices from the ERP: the invoices after the highest number of each year prefix, logged in the communications log
	 * like the other imports (the connector's summary as the response).
	 */
	public List<ErpSupplyInvoiceDTO> pullSupplyInvoices(Map<String, String> highestByYear) {
		ErpSyncFilter filter = new ErpSyncFilter();
		return executePullOperation(ErpSyncOperation.IMPORT_SUPPLY_INVOICES, filter,
				() -> erpConnector.fetchSupplyInvoices(highestByYear));
	}

	/**
	 * 2.2.1: given invoices again, by number (those a 2.2.0 head office held for a decimal quantity), logged like the read
	 * of the new ones.
	 */
	public List<ErpSupplyInvoiceDTO> pullSupplyInvoicesByNumbers(List<String> numbers) {
		ErpSyncFilter filter = new ErpSyncFilter();
		return executePullOperation(ErpSyncOperation.IMPORT_SUPPLY_INVOICES, filter,
				() -> erpConnector.fetchSupplyInvoicesByNumbers(numbers));
	}

	/** Code cleanup, step 2: the seller named on the stores' purchase invoices, from the connector; null without one. */
	public String supplyInvoiceSellerName() {
		return erpConnector.supplyInvoiceSellerName();
	}

	/**
	 * 3.1.1 (store orders): one store order posted into the ERP as a sales order, logged in the communications log like
	 * the other pushes (the order as the request, the connector's answer as the response); the ERP's answer typed.
	 */
	public ErpSalesOrderResult postSalesOrder(ErpSalesOrderDTO order) {
		return (ErpSalesOrderResult) executePushOperation(ErpSyncOperation.EXPORT_SALES_ORDER, order,
				() -> erpConnector.postSalesOrder(order));
	}

	/**
	 * 3.6.0, Réception transfert: the transfers the ERP shipped to this store and not yet received (headers only), logged
	 * in the communications log as READ_TRANSFERS. A connector without the ability throws ErpNotSupportedException.
	 */
	public List<com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO> pullTransfersInTransit() {
		return executePullOperation(ErpSyncOperation.READ_TRANSFERS, new ErpSyncFilter(),
				erpConnector::fetchTransfersInTransit);
	}

	/**
	 * 3.6.0, Réception transfert: one transfer of this store with its lines, read now (READ_TRANSFERS in the log); null
	 * when the ERP has no such transfer for this store.
	 */
	public com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO pullTransferInTransit(String transferNo) {
		List<com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO> found = executePullOperation(
				ErpSyncOperation.READ_TRANSFERS, new ErpSyncFilter(), () -> {
					com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO transfer = erpConnector
							.fetchTransferInTransit(transferNo);
					return transfer == null ? java.util.Collections.emptyList()
							: java.util.Collections.singletonList(transfer);
				});
		return found == null || found.isEmpty() ? null : found.get(0);
	}

	/**
	 * 3.6.0, Réception transfert: the quantity the next reception receives on one line of a transfer (RECEIVE_TRANSFER in
	 * the log). The result carries the ERP's refusal and its failure kind.
	 */
	public ErpOperationResult setTransferLineQuantityToReceive(String transferId, String lineId,
			java.math.BigDecimal quantity) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("transferId", transferId);
		payload.put("lineId", lineId);
		payload.put("qtyToReceive", quantity);
		return executePushOperation(ErpSyncOperation.RECEIVE_TRANSFER, payload,
				() -> erpConnector.setTransferLineQuantityToReceive(transferId, lineId, quantity));
	}

	/**
	 * 3.6.0, Réception transfert: the transfer received in the ERP on that date (RECEIVE_TRANSFER in the log). Not safe
	 * to repeat: after a failure NO_ANSWER, or a throw, the ERP may have received it.
	 */
	public com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult receiveTransfer(String transferNo,
			java.time.LocalDate postingDate) {
		Map<String, Object> payload = new LinkedHashMap<>();
		payload.put("transferNo", transferNo);
		payload.put("postingDate", postingDate == null ? null : postingDate.toString());
		ErpOperationResult result = executePushOperation(ErpSyncOperation.RECEIVE_TRANSFER, payload,
				() -> erpConnector.receiveTransfer(transferNo, postingDate));
		return result instanceof com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult
				? (com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult) result
				: com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult.of(result);
	}

	public List<ErpDeletionLogEntryDTO> pullDeletionLog(ErpSyncFilter filter) {
		return executePullOperation(ErpSyncOperation.SYNC_ERP_DELETIONS, filter,
				() -> erpConnector.fetchDeletionLog(filter));
	}

	/** A ticket with all its lines in one call; 3.6.0: already in the ERP with another total, a WARNING row. */
	public ErpOperationResult pushTicket(ErpTicketDTO ticketDTO) {
		return executePushOperation(ErpSyncOperation.EXPORT_TICKET, ticketDTO,
				() -> erpConnector.pushTicket(ticketDTO),
				result -> ErpAmountConflict.ofTicket(ticketDTO, result) == null ? null
						: ErpAmountConflict.message(result, ticketDTO.getTotalAmount(), null));
	}

	public ErpOperationResult pushTicketHeader(ErpTicketDTO ticketDTO) {
		return executePushOperation(ErpSyncOperation.EXPORT_TICKET, ticketDTO,
				() -> erpConnector.pushTicketHeader(ticketDTO));
	}

	public ErpOperationResult pushTicketLine(ErpTicketDTO ticketDTO, String externalReference,
			ErpTicketLineDTO lineDTO) {
		// Create a payload object that includes both ticket and line info for logging
		Object payload = new Object() {
			public ErpTicketDTO getTicket() {
				return ticketDTO;
			}

			public ErpTicketLineDTO getLine() {
				return lineDTO;
			}

			public String getExternalReference() {
				return externalReference;
			}
		};

		return executePushOperation(ErpSyncOperation.EXPORT_TICKET_LINE, payload,
				() -> erpConnector.pushTicketLine(ticketDTO, externalReference, lineDTO));
	}

	public ErpOperationResult updateTicketStatus(String externalReference, boolean posOrder) {
		return updateTicketStatus(externalReference, posOrder, null, null, null);
	}

	public ErpOperationResult updateTicketStatus(String externalReference, boolean posOrder, Boolean posInvoice,
			String fiscalRegistration, String billToName2) {
		Object payload = new Object() {
			public String getExternalReference() {
				return externalReference;
			}

			public boolean getPosOrder() {
				return posOrder;
			}

			public Boolean getPosInvoice() {
				return posInvoice;
			}

			public String getFiscalRegistration() {
				return fiscalRegistration;
			}

			public String getBillToName2() {
				return billToName2;
			}
		};
		return executePushOperation(ErpSyncOperation.UPDATE_TICKET, payload,
				() -> erpConnector.updateTicketStatus(externalReference, posOrder, posInvoice, fiscalRegistration, billToName2));
	}

	/**
	 * 3.1.1 (ParaFendri, step 7): the invoice of a ticket already in the ERP, logged as the other pushes (REQUEST_INVOICE:
	 * the connector's request and its answer without the PDF); the ERP's answer typed.
	 */
	public ErpInvoiceResult requestInvoice(String externalReference, String fiscalRegistration,
			String invoiceCustomerName) {
		Map<String, String> payload = new LinkedHashMap<>();
		payload.put("externalReference", externalReference);
		payload.put("fiscalRegistration", fiscalRegistration);
		payload.put("invoiceCustomerName", invoiceCustomerName);
		return (ErpInvoiceResult) executePushOperation(ErpSyncOperation.REQUEST_INVOICE, payload,
				() -> erpConnector.requestInvoice(externalReference, fiscalRegistration, invoiceCustomerName));
	}

	public ErpOperationResult pushPaymentHeader(ErpPaymentHeaderDTO headerDTO) {
		return executePushOperation(ErpSyncOperation.EXPORT_PAYMENT_HEADER, headerDTO,
				() -> erpConnector.pushPaymentHeader(headerDTO));
	}

	public ErpOperationResult pushPaymentLine(String paymentHeaderDocNo, ErpPaymentLineDTO lineDTO) {
		// Create a payload object that includes both header doc no and line info for
		// logging
		Object payload = new Object() {
			public String getPaymentHeaderDocNo() {
				return paymentHeaderDocNo;
			}

			public ErpPaymentLineDTO getLine() {
				return lineDTO;
			}
		};

		return executePushOperation(ErpSyncOperation.EXPORT_PAYMENT_LINE, payload,
				() -> erpConnector.pushPaymentLine(paymentHeaderDocNo, lineDTO));
	}

	/**
	 * 3.6.0: a return with all its lines in one call (a connector posting tickets whole), logged as EXPORT_RETURN; already
	 * in the ERP with another total, a WARNING row.
	 */
	public ErpOperationResult pushReturn(ErpReturnDTO returnDTO) {
		return executePushOperation(ErpSyncOperation.EXPORT_RETURN, returnDTO,
				() -> erpConnector.pushReturn(returnDTO),
				result -> ErpAmountConflict.ofReturn(returnDTO, result) == null ? null
						: ErpAmountConflict.message(result, returnDTO.getTotalReturnAmount(), null));
	}

	public ErpOperationResult pushReturnHeader(ErpReturnDTO returnDTO) {
		return executePushOperation(ErpSyncOperation.EXPORT_RETURN, returnDTO,
				() -> erpConnector.pushReturnHeader(returnDTO));
	}

	public ErpOperationResult pushReturnLine(ErpReturnDTO returnDTO, String externalReference,
			ErpReturnLineDTO lineDTO) {
		// Create a payload object that includes both return and line info for logging
		Object payload = new Object() {
			public ErpReturnDTO getReturn() {
				return returnDTO;
			}

			public ErpReturnLineDTO getLine() {
				return lineDTO;
			}

			public String getExternalReference() {
				return externalReference;
			}
		};

		return executePushOperation(ErpSyncOperation.EXPORT_RETURN_LINE, payload,
				() -> erpConnector.pushReturnLine(returnDTO, externalReference, lineDTO));
	}

	public ErpOperationResult updateReturnStatus(String externalReference, boolean posOrder) {
		Object payload = new Object() {
			public String getExternalReference() {
				return externalReference;
			}

			public boolean getPosOrder() {
				return posOrder;
			}
		};
		return executePushOperation(ErpSyncOperation.UPDATE_RETURN, payload,
				() -> erpConnector.updateReturnStatus(externalReference, posOrder));
	}

	/**
	 * 3.6.0: a session and its payments in one call (a connector posting tickets whole), logged as EXPORT_SESSION; already
	 * in the ERP with other receipts or another number of payment lines, a WARNING row.
	 */
	public ErpOperationResult pushClosing(ErpSessionDTO sessionDTO) {
		return executePushOperation(ErpSyncOperation.EXPORT_SESSION, sessionDTO,
				() -> erpConnector.pushClosing(sessionDTO),
				result -> ErpAmountConflict.ofClosing(sessionDTO, result) == null ? null
						: ErpAmountConflict.message(result, ErpAmountConflict.paymentsSum(sessionDTO.getPayments()),
								sessionDTO.getPayments().size()));
	}

	public ErpOperationResult pushSession(ErpSessionDTO sessionDTO) {
		return executePushOperation(ErpSyncOperation.EXPORT_SESSION, sessionDTO,
				() -> erpConnector.pushSession(sessionDTO));
	}

	/**
	 * Execute a pull operation (fetch from ERP) with proper logging and
	 * thread-safety.
	 * 
	 * Thread-safety: This method uses ThreadLocal in the connector to store
	 * operation metadata. Each thread has its own ThreadLocal copy, ensuring
	 * thread-safety for concurrent operations. The metadata is read immediately
	 * after the fetch and cleaned up in a finally block to prevent memory leaks.
	 */
	private <T> List<T> executePullOperation(ErpSyncOperation operation, ErpSyncFilter filter,
			OperationExecutor<List<T>> executor) {
		return executePullOperation(operation, filter, executor, false);
	}

	/** quietWhenNothingRead: no row in the log when the connector answered none and read nothing (no pull result). */
	private <T> List<T> executePullOperation(ErpSyncOperation operation, ErpSyncFilter filter,
			OperationExecutor<List<T>> executor, boolean quietWhenNothingRead) {
		return executePullOperation(operation, filter, executor, quietWhenNothingRead, false);
	}

	/**
	 * 3.6.0: errorsOnly, a read made while someone waits and repeated often (the stock by location): no row on a success,
	 * the failure's rows as any other read.
	 */
	private <T> List<T> executePullOperation(ErpSyncOperation operation, ErpSyncFilter filter,
			OperationExecutor<List<T>> executor, boolean quietWhenNothingRead, boolean errorsOnly) {
		LocalDateTime start = LocalDateTime.now();
		// 3.6.0: the HTTP calls of this operation, one row each when the connector records them (ErpCallRecorder)
		List<ErpHttpCall> outer = ErpCallTrace.start();
		List<ErpHttpCall> calls = null;
		try {
			List<T> result;
			try {
				result = executor.execute();
			} finally {
				calls = ErpCallTrace.stop(outer);
			}
			if (errorsOnly) {
				return result;
			}
			if (!calls.isEmpty()) {
				communicationService.logCalls(operation, calls, ErpCommunicationStatus.SUCCESS, null);
				return result;
			}

			// Get metadata from connector (similar to how push operations get
			// ErpOperationResult)
			// This maintains abstraction - synchronization manager only talks to
			// ErpConnector interface
			PullOperationResult<?> pullResult = erpConnector.getLastPullOperationResult();
			if (quietWhenNothingRead && pullResult == null && (result == null || result.isEmpty())) {
				return result;
			}

			// For GET requests (pull operations), there is NO request payload/body
			// The URL is already stored in the 'url' field, so requestPayload should be
			// null
			String url = pullResult != null ? pullResult.getUrl() : null;
			// Remove quotes from URL if present (JSON serialization adds them)
			String cleanUrl = url != null ? url.replaceAll("^\"|\"$", "") : null;
			// GET requests don't have request bodies - set to null
			Object requestPayload = null;

			// Use raw ERP response instead of mapped result for logging
			Object responsePayload = pullResult != null ? pullResult.getRawResponse() : null;
			if (responsePayload == null) {
				responsePayload = result; // Fallback to mapped result if raw response not available
			}

			communicationService.logOperation(operation, requestPayload, responsePayload,
					ErpCommunicationStatus.SUCCESS, cleanUrl, null, start, LocalDateTime.now());

			return result;
		} catch (Exception ex) {
			logFailure("pull", operation, ex);

			// Extract error response body if available (from HTTP exceptions)
			Object errorResponse = extractErrorResponseBody(ex);

			// Try to get URL from connector metadata first, then from exception
			PullOperationResult<?> pullResult = erpConnector.getLastPullOperationResult();
			String url = pullResult != null ? pullResult.getUrl() : null;
			if (url == null) {
				url = extractUrlFromException(ex);
			}
			// Remove quotes from URL if present
			String cleanUrl = url != null ? url.replaceAll("^\"|\"$", "") : null;

			// For GET requests, there is NO request payload/body
			// The URL is already stored in the 'url' field, so requestPayload should be
			// null
			Object requestPayload = null;

			if (calls != null && !calls.isEmpty()) {
				communicationService.logCalls(operation, calls, ErpCommunicationStatus.ERROR, ex.getMessage());
			} else {
				communicationService.logOperation(operation, requestPayload, errorResponse,
						ErpCommunicationStatus.ERROR, cleanUrl, ex.getMessage(), start, LocalDateTime.now());
			}

			throw ex;
		} finally {
			// Always clean up ThreadLocal to prevent memory leaks and ensure thread-safety
			// This ensures cleanup happens even if an exception occurs during logging
			erpConnector.clearLastPullOperationResult();
		}
	}

	/**
	 * 3.7.0: a warning (ErpSyncWarningException: nothing done, nothing wrong, such as the store's location not chosen) is
	 * one WARN line without its stack trace; any other failure an ERROR line with its stack trace, as before.
	 */
	static void logFailure(String kind, ErpSyncOperation operation, Exception ex) {
		if (ex instanceof ErpSyncWarningException) {
			LOGGER.warn("ERP {} operation {} not done: {}", kind, operation, ex.getMessage());
		} else {
			LOGGER.error("ERP {} operation {} failed: {}", kind, operation, ex.getMessage(), ex);
		}
	}

	private ErpOperationResult executePushOperation(ErpSyncOperation operation, Object payload,
			OperationExecutor<ErpOperationResult> executor) {
		return executePushOperation(operation, payload, executor, null);
	}

	/**
	 * 3.6.0: conflict, when given, says why a success is not ours (ErpAmountConflict: already in the ERP with a
	 * different amount), else null. Then the row is a WARNING, its message the connector's followed by that sentence (the
	 * result's message too). Written once: the document is then TOTALLY_SYNCHED, never posted again.
	 */
	private ErpOperationResult executePushOperation(ErpSyncOperation operation, Object payload,
			OperationExecutor<ErpOperationResult> executor,
			java.util.function.Function<ErpOperationResult, String> conflict) {
		LocalDateTime start = LocalDateTime.now();
		// 3.6.0: the HTTP calls of this operation, one row each when the connector records them (ErpCallRecorder); the
		// last row carries the operation's outcome
		List<ErpHttpCall> outer = ErpCallTrace.start();
		List<ErpHttpCall> calls = null;
		try {
			ErpOperationResult result;
			try {
				result = executor.execute();
			} finally {
				calls = ErpCallTrace.stop(outer);
			}
			ErpCommunicationStatus status = result.isSuccess() ? ErpCommunicationStatus.SUCCESS
					: ErpCommunicationStatus.ERROR;
			String conflictText = conflict == null || !result.isSuccess() ? null : conflict.apply(result);
			if (conflictText != null) {
				status = ErpCommunicationStatus.WARNING;
				result.setMessage(result.getMessage() == null ? conflictText : result.getMessage() + " - " + conflictText);
				LOGGER.warn("ERP push operation {}: {}", operation, result.getMessage());
			}
			if (!calls.isEmpty()) {
				communicationService.logCalls(operation, calls, status, result.getMessage());
				return result;
			}

			// Use actual request payload from result if available, otherwise use the
			// abstract payload
			Object requestPayload = result.getActualRequestPayload() != null ? result.getActualRequestPayload()
					: payload;

			// Use actual response payload from result (ERP HTTP response), not the
			// ErpOperationResult object
			Object responsePayload = result.getActualResponsePayload();

			communicationService.logOperation(operation, requestPayload, responsePayload, status, result.getUrl(),
					result.getMessage(), start, LocalDateTime.now());
			return result;
		} catch (Exception ex) {
			logFailure("push", operation, ex);

			// Extract error response body if available (from HTTP exceptions)
			Object errorResponse = extractErrorResponseBody(ex);

			// Extract clean error message (without full payload)
			String cleanErrorMessage = extractCleanErrorMessage(ex);

			// Use the abstract payload as fallback for request
			// Try to extract URL from exception if it's an HTTP exception
			String url = extractUrlFromException(ex);
			if (calls != null && !calls.isEmpty()) {
				communicationService.logCalls(operation, calls, ErpCommunicationStatus.ERROR, cleanErrorMessage);
			} else {
				communicationService.logOperation(operation, payload, errorResponse, ErpCommunicationStatus.ERROR, url,
						cleanErrorMessage, start, LocalDateTime.now());
			}
			throw ex;
		}
	}

	/**
	 * Extract error response body from exception if it's an HTTP exception
	 */
	private Object extractErrorResponseBody(Exception ex) {
		// Check if the exception itself is an HttpStatusCodeException
		if (ex instanceof HttpStatusCodeException) {
			String responseBody = ((HttpStatusCodeException) ex).getResponseBodyAsString();
			if (responseBody != null && !responseBody.trim().isEmpty()) {
				return responseBody;
			}
		}

		// Check if the cause is an HttpStatusCodeException (common when wrapped in
		// RuntimeException)
		Throwable cause = ex.getCause();
		if (cause instanceof HttpStatusCodeException) {
			String responseBody = ((HttpStatusCodeException) cause).getResponseBodyAsString();
			if (responseBody != null && !responseBody.trim().isEmpty()) {
				return responseBody;
			}
		}

		// No error response body available
		return null;
	}

	/**
	 * Extract clean error message from exception (without full response payload)
	 */
	private String extractCleanErrorMessage(Exception ex) {
		// Check if the exception itself is an HttpStatusCodeException
		if (ex instanceof HttpStatusCodeException) {
			return extractCleanErrorMessageFromHttpException((HttpStatusCodeException) ex);
		}

		// Check if the cause is an HttpStatusCodeException
		Throwable cause = ex.getCause();
		if (cause instanceof HttpStatusCodeException) {
			return extractCleanErrorMessageFromHttpException((HttpStatusCodeException) cause);
		}

		// For other exceptions, check if message contains JSON and extract clean
		// message
		String message = ex.getMessage();
		if (message != null && (message.contains("{") || message.contains("["))) {
			// Try to extract clean message by removing JSON part
			// Check if message contains JSON array or object
			int jsonStart = message.indexOf('[');
			if (jsonStart == -1) {
				jsonStart = message.indexOf('{');
			}
			if (jsonStart > 0) {
				// Extract the part before JSON
				return message.substring(0, jsonStart).trim();
			}
		}

		// Fallback to original message
		return message != null ? message : "Unknown error";
	}

	/**
	 * Extract clean error message from HTTP exception
	 */
	private String extractCleanErrorMessageFromHttpException(HttpStatusCodeException ex) {
		try {
			String responseBody = ex.getResponseBodyAsString();
			if (responseBody != null && !responseBody.trim().isEmpty()) {
				com.fasterxml.jackson.databind.ObjectMapper objectMapper = new com.fasterxml.jackson.databind.ObjectMapper();
				com.fasterxml.jackson.databind.JsonNode errorNode = objectMapper.readTree(responseBody);

				// Handle array of errors: [{"error": {...}}]
				if (errorNode.isArray() && errorNode.size() > 0) {
					com.fasterxml.jackson.databind.JsonNode firstError = errorNode.get(0);
					if (firstError.has("error")) {
						com.fasterxml.jackson.databind.JsonNode error = firstError.get("error");
						if (error.has("message")) {
							return ex.getStatusCode() + " " + error.get("message").asText();
						}
						if (error.has("code")) {
							return ex.getStatusCode() + " " + error.get("code").asText();
						}
					}
				}

				// Handle single error object: {"error": {...}}
				if (errorNode.has("error")) {
					com.fasterxml.jackson.databind.JsonNode error = errorNode.get("error");
					if (error.has("message")) {
						return ex.getStatusCode() + " " + error.get("message").asText();
					}
					if (error.has("code")) {
						return ex.getStatusCode() + " " + error.get("code").asText();
					}
				}
			}
		} catch (Exception parseEx) {
			// If parsing fails, fall through to default
		}

		// Fallback to status code and status text
		return ex.getStatusCode() + " " + (ex.getStatusText() != null ? ex.getStatusText() : "Unknown error");
	}

	/**
	 * Extract URL from exception if it's an HTTP exception (from request URI)
	 */
	private String extractUrlFromException(Exception ex) {
		if (ex instanceof HttpStatusCodeException) {
			// HttpStatusCodeException doesn't have getRequestURI, but we can't get it from
			// here
			// Return null as we don't have access to the request URL from the exception
			return null;
		}
		Throwable cause = ex.getCause();
		if (cause instanceof HttpStatusCodeException) {
			return null;
		}
		return null;
	}

	@FunctionalInterface
	private interface OperationExecutor<T> {
		T execute();
	}
}
