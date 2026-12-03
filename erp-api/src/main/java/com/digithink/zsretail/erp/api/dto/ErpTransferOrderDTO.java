package com.digithink.zsretail.erp.api.dto;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0 (Réception transfert): a transfer of the ERP shipped to the store and not fully received
 * (ErpConnector.fetchTransfersInTransit, fetchTransferInTransit). Its lines are empty when only the headers were read.
 */
@Data
@NoArgsConstructor
public class ErpTransferOrderDTO {

	/** The ERP's identity of the transfer (a GUID at ParaFendri), used to address its lines. */
	private String id;

	/** The transfer's number, what the ERP receives (receiveTransfer). */
	private String number;

	private String transferFromCode;
	private String transferFromName;

	/** The store receiving it (its ERP location code). */
	private String transferToCode;
	private String transferToName;

	/** Null when the ERP gives none (an empty date). */
	private LocalDate postingDate;
	private LocalDate shipmentDate;
	private LocalDate receiptDate;

	/** The lines shipped (empty when only the headers were read). */
	private List<ErpTransferOrderLineDTO> lines = new ArrayList<>();
}
