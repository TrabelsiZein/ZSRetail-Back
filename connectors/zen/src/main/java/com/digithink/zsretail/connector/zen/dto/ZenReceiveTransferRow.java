package com.digithink.zsretail.connector.zen.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z9): Business Central's answer to POST receiveTransfer, as ParaFendri's
 * (ParafendriReceiveTransferRow): the receipt's number and whether the transfer is now completely received.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZenReceiveTransferRow {

	private String transferOrderNo;
	private String postingDate;
	private String receiptNo;
	private Boolean completelyReceived;
	private String lastModifiedDateTime;
}
