package com.digithink.zsretail.connector.parafendri.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.6.0, Réception transfert: Business Central's answer (201) to POST receiveTransfer (API "Ordres de transfert" v1.0,
 * § 6): the transfer and date as sent, the receipt's number, and true when nothing is left in transit (the transfer is
 * then deleted in Business Central).
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ParafendriReceiveTransferRow {

	private String transferOrderNo;
	private String postingDate;
	private String receiptNo;
	private Boolean completelyReceived;
	private String lastModifiedDateTime;
}
