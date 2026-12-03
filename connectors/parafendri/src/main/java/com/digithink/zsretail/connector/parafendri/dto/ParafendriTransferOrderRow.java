package com.digithink.zsretail.connector.parafendri.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.6.0, Réception transfert: a row of the page transferOrders of the company (API "Ordres de transfert" v1.0, § 4), a
 * transfer with at least one line shipped and not fully received; its lines with $expand=transferOrderLines. Dates as
 * yyyy-MM-dd (0001-01-01: none). Read, not used: inTransitCode, externalDocumentNo, lastModifiedDateTime.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ParafendriTransferOrderRow {

	private String id;
	private String number;
	private String transferFromCode;
	private String transferFromName;
	private String transferToCode;
	private String transferToName;
	private String inTransitCode;
	private String postingDate;
	private String shipmentDate;
	private String receiptDate;
	private String externalDocumentNo;
	private String lastModifiedDateTime;

	/** With $expand=transferOrderLines only; null otherwise. */
	private List<ParafendriTransferOrderLineRow> transferOrderLines;

	/**
	 * A next link of the expanded lines, when Business Central pages them: the lines were not all given, so the client
	 * follows it to the last page (ParafendriRestClient.readTransferOrder); a page that cannot be read refuses the
	 * transfer (a line not seen would be received whole).
	 */
	@JsonProperty("transferOrderLines@odata.nextLink")
	private String transferOrderLinesNextLink;
}
