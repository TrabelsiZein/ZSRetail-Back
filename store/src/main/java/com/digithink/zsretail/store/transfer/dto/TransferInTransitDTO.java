package com.digithink.zsretail.store.transfer.dto;

import java.time.LocalDate;

import lombok.Data;

/**
 * 3.6.0, Réception transfert: one transfer the ERP shipped to this store, read now ("Transferts à recevoir"), with the
 * reception open on it here, if any (its id and status: the page goes on with it instead of opening another).
 */
@Data
public class TransferInTransitDTO {

	private String number;
	private String transferFromCode;
	private String transferFromName;
	private LocalDate shipmentDate;
	private LocalDate receiptDate;
	private Long openReceptionId;
	private String openReceptionStatus;
}
