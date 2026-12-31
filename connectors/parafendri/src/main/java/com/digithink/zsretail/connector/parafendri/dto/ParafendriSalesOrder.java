package com.digithink.zsretail.connector.parafendri.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Step 6: one ticket as the body of POST companies(id)/salesOrders, the header and its lines (salesOrderLines, a
 * contained navigation property: inserted in the same POST). orderStatus is never sent: Business Central sets it; nor
 * amountIncludingVAT, header or line: Business Central computes it (sent, it answers HTTP 400 "Control
 * 'amountIncludingVAT' is read-only"), and answers the header's (ParafendriSalesOrderRow).
 */
@Getter
@Setter
@NoArgsConstructor
public class ParafendriSalesOrder {

	/**
	 * 3.13.1: the names in Business Central of the two B2C fields, written here only. PROVISIONAL: Business Central has not
	 * published them yet; erp.parafendri.b2c-payment-classes stays empty until it has them.
	 */
	public static final String EXTERNAL_DOCUMENT_NO = "externalDocumentNo";
	public static final String B2C = "b2c";

	@JsonProperty("ticketNo")
	private String ticketNo;
	@JsonProperty("customerNo")
	private String customerNo;
	@JsonProperty("locationCode")
	private String locationCode;
	/** yyyy-MM-dd */
	@JsonProperty("orderDate")
	private String orderDate;
	/** yyyy-MM-dd */
	@JsonProperty("postingDate")
	private String postingDate;
	@JsonProperty("ticketAmount")
	private BigDecimal ticketAmount;
	@JsonProperty("discountPercent")
	private BigDecimal discountPercent;
	/** 3.6.0: never sent (null, left out of the body): it would win over invoiceDiscountPercent in Business Central. */
	@JsonProperty("invoiceDiscountAmount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private BigDecimal invoiceDiscountAmount;
	@JsonProperty("invoiceDiscountPercent")
	private BigDecimal invoiceDiscountPercent;
	@JsonProperty("fenceNo")
	private String fenceNo;
	/**
	 * 3.6.0 (step 3, part 4a): a ticket prepared for an invoice carries the invoice's name and fiscal registration (BC's
	 * order cannot be updated afterwards: Insertable, not Updatable); left out of the body otherwise.
	 */
	@JsonProperty("billToName")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String billToName;
	@JsonProperty("vatRegistrationNo")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String vatRegistrationNo;
	/**
	 * 3.13.1: the code of the promotion on the whole ticket; left out of the body without one, or when it
	 * is longer than Business Central takes ({@code ParafendriMapper.CODE_MAX}). Each line keeps its own promotionNo.
	 */
	@JsonProperty("promotionNo")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String promotionNo;
	/** 3.13.1: the code of the ticket's convention, in the header only; left out as promotionNo. */
	@JsonProperty("conventionNo")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionNo;
	/** 3.13.1: the N° titre of the ticket's B2C payment; left out of the body without one (ParafendriMapper.b2cFields). */
	@JsonProperty(EXTERNAL_DOCUMENT_NO)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String externalDocumentNo;
	/** 3.13.1: true for a ticket with a B2C payment; left out of the body otherwise, never false. */
	@JsonProperty(B2C)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Boolean b2c;
	@JsonProperty("salesOrderLines")
	private List<Line> salesOrderLines = new ArrayList<>();

	/** One line of the order. */
	@Getter
	@Setter
	@NoArgsConstructor
	public static class Line {

		@JsonProperty("lineNo")
		private Integer lineNo;
		@JsonProperty("itemNo")
		private String itemNo;
		@JsonProperty("quantity")
		private BigDecimal quantity;
		@JsonProperty("unitPrice")
		private BigDecimal unitPrice;
		@JsonProperty("lineDiscountPercent")
		private BigDecimal lineDiscountPercent;
		@JsonProperty("promotionNo")
		private String promotionNo;
	}
}
