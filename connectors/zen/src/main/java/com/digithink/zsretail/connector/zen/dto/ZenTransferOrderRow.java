package com.digithink.zsretail.connector.zen.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z9): one row of transferOrders, a transfer shipped and not fully received, as ParaFendri's
 * (ParafendriTransferOrderRow); its lines with $expand=transferOrderLines only.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZenTransferOrderRow {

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
	private List<ZenTransferOrderLineRow> transferOrderLines;

	/**
	 * A next link of the expanded lines, when Business Central pages them: followed to the last page
	 * (ZenRestClient.readTransferOrder); a page that cannot be read refuses the transfer (a line not seen would be
	 * received whole).
	 */
	@JsonProperty("transferOrderLines@odata.nextLink")
	private String transferOrderLinesNextLink;
}
