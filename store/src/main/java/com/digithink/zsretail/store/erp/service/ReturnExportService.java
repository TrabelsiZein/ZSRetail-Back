package com.digithink.zsretail.store.erp.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.core.erp.service.ErpAmountConflict;
import com.digithink.zsretail.core.erp.service.ErpCommunicationService;
import com.digithink.zsretail.core.erp.service.ErpExportJob;
import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.ErpAbilities;
import com.digithink.zsretail.erp.api.ErpAbility;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpReturnLineDTO;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ReturnExportService implements ErpExportJob {

	private static final Logger LOGGER = LoggerFactory.getLogger(ReturnExportService.class);

	private final ErpSynchronizationManager synchronizationManager;
	private final ReturnHeaderRepository returnHeaderRepository;
	private final ReturnLineRepository returnLineRepository;
	private final GeneralSetupService generalSetupService;
	/** 3.6.0: the connector in effect's abilities are read from it (ErpAbilities). */
	private final Environment environment;
	/** 3.6.0: the warnings of a run (a connector posting returns whole), once each. */
	private final ErpCommunicationService communicationService;
	/** 3.7.0, exchange 2c: whether this store has the customer of another store's ticket (set by Spring, not final). */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.core.repository.CustomerRepository customerRepository;
	/** 3.13.1: the code of the original ticket's convention (set by Spring, not final; null in unit tests: none). */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private ConventionRepository conventionRepository;

	@Override
	public ErpSyncJobType jobType() {
		return ErpSyncJobType.EXPORT_RETURNS;
	}

	@Override
	public long waiting() {
		return returnHeaderRepository.countWaitingForErp();
	}

	/** Through the proxy, in the same transaction the export method had when the runner called it. */
	@Override
	@Transactional
	public void export() {
		exportReturns();
	}

	/**
	 * Export returns to Dynamics NAV
	 */
	@Transactional
	public void exportReturns() {
		LOGGER.info("Starting return export to ERP");

		// Find all completed returns that are not totally synched
		List<ReturnHeader> returnsToSync = returnHeaderRepository.findByStatusAndSynchronizationStatusNot(
				TransactionStatus.COMPLETED, SynchronizationStatus.TOTALLY_SYNCHED);

		if (returnsToSync.isEmpty()) {
			LOGGER.info("No returns to export");
			return;
		}

		LOGGER.info("Found {} returns to export", returnsToSync.size());

		int successCount = 0;
		int errorCount = 0;

		// 3.6.0: the connector's warnings of this run, each written once at its end
		runWarnings.set(new LinkedHashSet<>());
		try {
			for (ReturnHeader returnHeader : returnsToSync) {
				try {
					exportReturn(returnHeader);
					successCount++;
				} catch (Exception ex) {
					LOGGER.error("Failed to export return {}: {}", returnHeader.getReturnNumber(), ex.getMessage(), ex);
					errorCount++;
				}
			}
		} finally {
			Set<String> warnings = runWarnings.get();
			runWarnings.remove();
			writeWarnings(warnings);
		}

		LOGGER.info("Return export completed. Success: {}, Errors: {}", successCount, errorCount);
	}

	/** 3.6.0: the connector's warnings of the current export run (exportReturns); none outside a run. */
	private final ThreadLocal<Set<String>> runWarnings = new ThreadLocal<>();

	/** 3.6.0: a result's warnings kept for the end of the run, or written now when the return is exported alone. */
	private void keepWarnings(ErpOperationResult result) {
		if (result.getWarnings().isEmpty()) {
			return;
		}
		Set<String> run = runWarnings.get();
		Set<String> these = run != null ? run : new LinkedHashSet<>();
		these.addAll(result.getWarnings());
		if (run == null) {
			writeWarnings(these);
		}
	}

	/** 3.6.0: each warning once, a WARN line and a WARNING row of the communications log (operation EXPORT_RETURN). */
	private void writeWarnings(Set<String> warnings) {
		if (warnings == null) {
			return;
		}
		warnings.forEach(warning -> {
			LOGGER.warn("Return export: {}", warning);
			LocalDateTime now = LocalDateTime.now();
			communicationService.logOperation(ErpSyncOperation.EXPORT_RETURN, null, null,
					ErpCommunicationStatus.WARNING, null, warning, now, now);
		});
	}

	/**
	 * Export a single return to ERP
	 */
	@Transactional
	public void exportReturn(ReturnHeader returnHeader) {
		LOGGER.info("Exporting return: {}", returnHeader.getReturnNumber());

		// 3.6.0: a connector that posts a ticket whole (ErpAbility.WHOLE_TICKET_EXPORT) posts a return whole too
		if (ErpAbilities.has(environment, ErpAbility.WHOLE_TICKET_EXPORT)) {
			exportWholeReturn(returnHeader);
			return;
		}

		// If not synched at all, create header first
		if (returnHeader.getSynchronizationStatus() == SynchronizationStatus.NOT_SYNCHED) {
			exportReturnHeader(returnHeader);
		}

		// Export lines that are not synched
		exportReturnLines(returnHeader);

		// Check if all lines are synched, then update header POS_Order in ERP and status
		List<ReturnLine> allLines = returnLineRepository.findByReturnHeader(returnHeader);
		boolean allLinesSynched = allLines.stream().allMatch(line -> Boolean.TRUE.equals(line.getSynched()));

		if (allLinesSynched && !allLines.isEmpty()) {
			// Update POS_Order to true in ERP (like updateTicketStatus for tickets)
			if (returnHeader.getErpNo() != null) {
				try {
					ErpOperationResult result = synchronizationManager.updateReturnStatus(returnHeader.getErpNo(), true);
					if (result.isSuccess()) {
						returnHeader.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
						returnHeaderRepository.save(returnHeader);
						LOGGER.info("Return {} fully synchronized", returnHeader.getReturnNumber());
					} else {
						LOGGER.error("Failed to update POS_Order for return {}: {}", returnHeader.getReturnNumber(),
								result.getMessage());
						returnHeader.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
						returnHeaderRepository.save(returnHeader);
					}
				} catch (Exception ex) {
					LOGGER.error("Failed to update POS_Order for return {}: {}", returnHeader.getReturnNumber(),
							ex.getMessage(), ex);
					returnHeader.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
					returnHeaderRepository.save(returnHeader);
				}
			} else {
				returnHeader.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
				returnHeaderRepository.save(returnHeader);
				LOGGER.info("Return {} fully synchronized (no ERP document number)", returnHeader.getReturnNumber());
			}
		} else if (!allLines.isEmpty()) {
			returnHeader.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
			returnHeaderRepository.save(returnHeader);
			LOGGER.info("Return {} partially synchronized", returnHeader.getReturnNumber());
		}
	}

	/**
	 * 3.6.0 (ErpAbility.WHOLE_TICKET_EXPORT): the return with all its lines in one call (pushReturn), all or nothing, as
	 * TicketExportService's whole ticket. A success gives the ERP's document number: the return and every line are
	 * synchronized at once (also when the ERP answered it Double: the connector's warning says so, written once). A
	 * failure leaves the return as it was, retried at the next run, counted as an error. A return with its ERP number is
	 * never posted again. The connector looks a return up before posting it.
	 */
	private void exportWholeReturn(ReturnHeader returnHeader) {
		if (notBlank(returnHeader.getErpNo())) {
			returnHeader.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
			returnHeaderRepository.save(returnHeader);
			LOGGER.info("Return {} already in the ERP as {}: synchronized", returnHeader.getReturnNumber(),
					returnHeader.getErpNo());
			return;
		}
		ErpReturnDTO sent = toErpReturnDTO(returnHeader);
		ErpOperationResult result = synchronizationManager.pushReturn(sent);
		keepWarnings(result);
		if (!result.isSuccess() || !notBlank(result.getExternalReference())) {
			String errorMsg = result.getMessage() != null ? result.getMessage()
					: "Failed to get document number from ERP response";
			LOGGER.error("Failed to export return {}: {}", returnHeader.getReturnNumber(), errorMsg);
			throw new RuntimeException(errorMsg);
		}
		for (ReturnLine line : returnLineRepository.findByReturnHeader(returnHeader)) {
			if (!Boolean.TRUE.equals(line.getSynched())) {
				line.setSynched(true);
				returnLineRepository.save(line);
			}
		}
		returnHeader.setErpNo(result.getExternalReference().trim());
		// 3.6.0: already in the ERP with another total (core's rule, ErpAmountConflict): that total kept, the return still
		// TOTALLY_SYNCHED (never posted again; the WARNING row is written once by the synchronization manager)
		java.math.BigDecimal conflict = ErpAmountConflict.ofReturn(sent, result);
		returnHeader.setErpConflictAmount(conflict == null ? null : conflict.doubleValue());
		returnHeader.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
		returnHeaderRepository.save(returnHeader);
		LOGGER.info("Return {} exported whole to ERP with document number: {}", returnHeader.getReturnNumber(),
				returnHeader.getErpNo());
	}

	private static boolean notBlank(String value) {
		return value != null && !value.trim().isEmpty();
	}

	/**
	 * Export return header to ERP
	 */
	private void exportReturnHeader(ReturnHeader returnHeader) {
		// Convert to ErpReturnDTO
		ErpReturnDTO returnDTO = toErpReturnDTO(returnHeader);

		// Push header to ERP
		ErpOperationResult result = synchronizationManager.pushReturnHeader(returnDTO);

		if (result.isSuccess() && result.getExternalReference() != null) {
			// Save external reference (document number) to return header
			returnHeader.setErpNo(result.getExternalReference());
			returnHeader.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
			returnHeaderRepository.save(returnHeader);

			LOGGER.info("Return header {} exported to ERP with document number: {}", returnHeader.getReturnNumber(),
					result.getExternalReference());
		} else {
			String errorMsg = result.getMessage() != null ? result.getMessage()
					: "Failed to get document number from ERP response";
			LOGGER.error("Failed to export return header {}: {}", returnHeader.getReturnNumber(), errorMsg);
			throw new RuntimeException(errorMsg);
		}
	}

	/**
	 * Export return lines to ERP
	 */
	private void exportReturnLines(ReturnHeader returnHeader) {
		if (returnHeader.getErpNo() == null) {
			LOGGER.warn("Cannot export lines for return {} - no ERP document number", returnHeader.getReturnNumber());
			return;
		}

		List<ReturnLine> lines = returnLineRepository.findByReturnHeader(returnHeader);
		List<ReturnLine> unsynchedLines = lines.stream().filter(line -> !Boolean.TRUE.equals(line.getSynched()))
				.toList();

		if (unsynchedLines.isEmpty()) {
			LOGGER.info("All lines for return {} are already synched", returnHeader.getReturnNumber());
			return;
		}

		LOGGER.info("Exporting {} lines for return {}", unsynchedLines.size(), returnHeader.getReturnNumber());

		// Convert return to ErpReturnDTO (needed for pushReturnLine)
		ErpReturnDTO returnDTO = toErpReturnDTO(returnHeader);

		for (ReturnLine line : unsynchedLines) {
			try {
				// Convert line to ErpReturnLineDTO
				ErpReturnLineDTO lineDTO = toErpReturnLineDTO(line);

				// Push line to ERP
				ErpOperationResult result = synchronizationManager.pushReturnLine(returnDTO, returnHeader.getErpNo(),
						lineDTO);

				if (result.isSuccess()) {
					// Mark line as synched
					line.setSynched(true);
					returnLineRepository.save(line);

					LOGGER.info("Exported line {} for return {}", line.getId(), returnHeader.getReturnNumber());
				} else {
					LOGGER.error("Failed to export line {} for return {}: {}", line.getId(),
							returnHeader.getReturnNumber(), result.getMessage());
					// Continue with next line
				}
			} catch (Exception ex) {
				LOGGER.error("Failed to export line {} for return {}: {}", line.getId(), returnHeader.getReturnNumber(),
						ex.getMessage(), ex);
				// Continue with next line
			}
		}
	}

	/**
	 * Convert ReturnHeader to ErpReturnDTO
	 */
	private ErpReturnDTO toErpReturnDTO(ReturnHeader returnHeader) {
		ErpReturnDTO dto = new ErpReturnDTO();
		dto.setReturnNumber(returnHeader.getReturnNumber());
		dto.setReturnDate(returnHeader.getReturnDate());
		dto.setExternalId(returnHeader.getErpNo());

		// Set customer external ID from original sales header
		if (returnHeader.getOriginalSalesHeader() != null
				&& returnHeader.getOriginalSalesHeader().getCustomer() != null) {
			dto.setCustomerExternalId(returnHeader.getOriginalSalesHeader().getCustomer().getCustomerCode());
		} else if (returnHeader.foreignOriginal()) {
			// 3.7.0, exchange 2c: a ticket of another store: its customer when this store has it, else the store's default
			dto.setCustomerExternalId(foreignCustomerCode(returnHeader.getOriginalCustomerCode()));
		}
		// 3.6.0: the original sale's number whatever its customer (ParaFendri's originalTicketNo; EMTOP does not send it)
		// 3.7.0, exchange 2c: a ticket of another store's number, as a plain string (the snapshot's)
		dto.setOriginalSalesNumber(returnHeader.originalTicketNumber());
		// 3.13.1 (ParaFendri, ZEN): the original ticket's promotion and convention; EMTOP does not read them. A ticket of
		// another store: its promotion on the whole ticket is not in the snapshot, none (each line keeps its own)
		if (returnHeader.getOriginalSalesHeader() != null) {
			dto.setPromotionCode(TicketExportService.promotionCode(returnHeader.getOriginalSalesHeader()));
			dto.setConventionCode(
					TicketExportService.conventionCode(returnHeader.getOriginalSalesHeader(), conventionRepository));
		}

		// Set responsibility center and location from GeneralSetup
		String responsibilityCenter = generalSetupService.findValueByCode("RESPONSIBILITY_CENTER");
		if (responsibilityCenter != null) {
			dto.setResponsibilityCenter(responsibilityCenter);
		}

		String locationCode = generalSetupService.findValueByCode("DEFAULT_LOCATION");
		if (locationCode != null) {
			dto.setLocationExternalId(locationCode);
		}

		// Set cashier session ID
		if (returnHeader.getCashierSession() != null) {
			dto.setCashierSessionId(returnHeader.getCashierSession().getSessionNumber());
		}

		// Set total amount
		if (returnHeader.getTotalReturnAmount() != null) {
			dto.setTotalReturnAmount(BigDecimal.valueOf(returnHeader.getTotalReturnAmount()));
		}

		dto.setDiscountPercentage(returnHeader.getDiscountPercentage());

		// Convert lines
		List<ReturnLine> returnLines = returnLineRepository.findByReturnHeader(returnHeader);
		for (ReturnLine returnLine : returnLines) {
			dto.getLines().add(toErpReturnLineDTO(returnLine));
		}

		return dto;
	}

	/**
	 * 3.7.0, exchange 2c: the customer sent for a return of another store's ticket: its customer's code when this store
	 * has that customer, else the store's default customer (PASSENGER_CUSTOMER, as a sale without a customer; null when
	 * the row is empty).
	 */
	String foreignCustomerCode(String customerCode) {
		if (customerCode != null && customerRepository != null
				&& customerRepository.findByCustomerCode(customerCode).isPresent()) {
			return customerCode;
		}
		String passenger = generalSetupService.findValueByCode("PASSENGER_CUSTOMER");
		return passenger == null || passenger.trim().isEmpty() ? null : passenger.trim();
	}

	void setCustomerRepository(com.digithink.zsretail.core.repository.CustomerRepository customerRepository) {
		this.customerRepository = customerRepository;
	}

	void setConventionRepository(ConventionRepository conventionRepository) {
		this.conventionRepository = conventionRepository;
	}

	/**
	 * Convert ReturnLine to ErpReturnLineDTO
	 */
	private ErpReturnLineDTO toErpReturnLineDTO(ReturnLine line) {
		ErpReturnLineDTO dto = new ErpReturnLineDTO();

		if (line.getItem() != null) {
			dto.setItemExternalId(line.getItem().getItemCode());
		}

		dto.setQuantity(line.getQuantity()); // 2.2.2: normalized, 1 stays 1 (NAV gets 1.0 as in 2.2.1), 0.2 travels
		dto.setUnitPrice(BigDecimal.valueOf(line.getUnitPrice()));
		dto.setUnitPriceIncludingVat(BigDecimal.valueOf(line.getUnitPriceIncludingVat()));
		dto.setLineTotal(BigDecimal.valueOf(line.getLineTotal()));
		dto.setLineTotalIncludingVat(BigDecimal.valueOf(line.getLineTotalIncludingVat()));

		// The original sales line's discount %, as its ticket sent it: stored, else derived from its line total vs its
		// price × quantity (3.6.0: before, a line with no stored % was returned with none)
		dto.setDiscountPercentage(TicketExportService.lineDiscountPercent(line.getOriginalSalesLine()));

		// 3.6.0 (a return posted whole): the original sales line's promotion code, as a ticket's line sends it
		if (line.getOriginalSalesLine() != null && line.getOriginalSalesLine().getPromotion() != null) {
			dto.setPromotionCode(line.getOriginalSalesLine().getPromotion().getCode());
		}

		// Set original sales line number if available
		if (line.getOriginalSalesLine() != null && line.getOriginalSalesLine().getSalesHeader() != null) {
			dto.setOriginalSalesLineNumber(line.getOriginalSalesLine().getSalesHeader().getSalesNumber());
		}

		// 3.7.0, exchange 2c: a line of another store's ticket: its snapshot (discount %, promotion code, ticket number)
		if (line.getOriginalSalesLine() == null) {
			if (line.getOriginalDiscountPercentage() != null) {
				dto.setDiscountPercentage(BigDecimal.valueOf(line.getOriginalDiscountPercentage()));
			}
			dto.setPromotionCode(line.getOriginalPromotionCode());
			if (line.getReturnHeader() != null) {
				dto.setOriginalSalesLineNumber(line.getReturnHeader().originalTicketNumber());
			}
		}

		String locationCode = generalSetupService.findValueByCode("DEFAULT_LOCATION");
		if (locationCode != null) {
			dto.setLocationCode(locationCode);
		}

		return dto;
	}
}
