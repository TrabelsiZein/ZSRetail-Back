package com.digithink.zsretail.store.transfer.dto;

import java.time.LocalDate;

import lombok.Data;

/**
 * 3.6.0, Réception transfert: one transfer the ERP shipped to this store, read now ("Transferts à recevoir"), with the
 * reception open on it here, if any (its id and status: the page goes on with it instead of opening another), and how
 * many receptions of it this store already validated (a transfer still in transit after one: "Reçu en partie").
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
	/** The receptions of this transfer validated at this store (0: none). */
	private long validatedReceptions;
}
