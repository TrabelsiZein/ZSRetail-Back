package com.digithink.zsretail.erp.api.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class ErpTicketDTO {

	/**
	 * 3.6.0 (ParaFendri step 3, part 4a): the longest fiscal registration an ERP invoice takes, BC's VAT Registration No.
	 * (Text[20] in standard Business Central; this BC's $metadata gives no MaxLength: the standard assumed). Checked by
	 * "invoice now" and by the connector before posting a ticket prepared for an invoice.
	 */
	public static final int INVOICE_FISCAL_REGISTRATION_MAX = 20;

	private String externalId;
	private String ticketNumber;
	private LocalDateTime saleDate;
	private String customerExternalId;
	private String locationExternalId;
	private BigDecimal totalAmount;
	private String currency;
	private List<ErpTicketLineDTO> lines = new ArrayList<>();
	/** 3.13.1: its payments in the order they were recorded, for a ticket posted whole; empty for any other connector. */
	private List<ErpTicketPaymentDTO> payments = new ArrayList<>();
	
	// Additional fields for ERP export
	private String responsibilityCenter;
	private String cashierSessionId;
	private Double discountPercentage;
	private Boolean posInvoice;
	private String fiscalRegistration;
	private String invoiceCustomerName;
	/** 3.1.1 (a ticket posted whole): its total excluding VAT after the ticket-wide reduction (SalesHeader.subtotal). */
	private BigDecimal totalAmountExcludingVat;
	/** 3.1.1 (a ticket posted whole): its ticket-wide reduction including VAT, the discount plus the loyalty points spent. */
	private BigDecimal ticketDiscountAmount;
	/** 3.13.1: the code of the promotion on the whole ticket (each line has its own); null without one. */
	private String promotionCode;
	/** 3.13.1: the code of the convention whose card is on the ticket; null without one. */
	private String conventionCode;

	public String getExternalId() {
		return externalId;
	}

	public void setExternalId(String externalId) {
		this.externalId = externalId;
	}

	public String getTicketNumber() {
		return ticketNumber;
	}

	public void setTicketNumber(String ticketNumber) {
		this.ticketNumber = ticketNumber;
	}

	public LocalDateTime getSaleDate() {
		return saleDate;
	}

	public void setSaleDate(LocalDateTime saleDate) {
		this.saleDate = saleDate;
	}

	public String getCustomerExternalId() {
		return customerExternalId;
	}

	public void setCustomerExternalId(String customerExternalId) {
		this.customerExternalId = customerExternalId;
	}

	public String getLocationExternalId() {
		return locationExternalId;
	}

	public void setLocationExternalId(String locationExternalId) {
		this.locationExternalId = locationExternalId;
	}

	public BigDecimal getTotalAmount() {
		return totalAmount;
	}

	public void setTotalAmount(BigDecimal totalAmount) {
		this.totalAmount = totalAmount;
	}

	public String getCurrency() {
		return currency;
	}

	public void setCurrency(String currency) {
		this.currency = currency;
	}

	public List<ErpTicketLineDTO> getLines() {
		return lines;
	}

	public void setLines(List<ErpTicketLineDTO> lines) {
		this.lines = lines != null ? lines : new ArrayList<>();
	}

	public List<ErpTicketPaymentDTO> getPayments() {
		return payments;
	}

	public void setPayments(List<ErpTicketPaymentDTO> payments) {
		this.payments = payments != null ? payments : new ArrayList<>();
	}

	public String getResponsibilityCenter() {
		return responsibilityCenter;
	}

	public void setResponsibilityCenter(String responsibilityCenter) {
		this.responsibilityCenter = responsibilityCenter;
	}

	public String getCashierSessionId() {
		return cashierSessionId;
	}

	public void setCashierSessionId(String cashierSessionId) {
		this.cashierSessionId = cashierSessionId;
	}

	public Double getDiscountPercentage() {
		return discountPercentage;
	}

	public void setDiscountPercentage(Double discountPercentage) {
		this.discountPercentage = discountPercentage;
	}

	public Boolean getPosInvoice() {
		return posInvoice;
	}

	public void setPosInvoice(Boolean posInvoice) {
		this.posInvoice = posInvoice;
	}

	public String getFiscalRegistration() {
		return fiscalRegistration;
	}

	public void setFiscalRegistration(String fiscalRegistration) {
		this.fiscalRegistration = fiscalRegistration;
	}

	public String getInvoiceCustomerName() {
		return invoiceCustomerName;
	}

	public void setInvoiceCustomerName(String invoiceCustomerName) {
		this.invoiceCustomerName = invoiceCustomerName;
	}

	public BigDecimal getTotalAmountExcludingVat() {
		return totalAmountExcludingVat;
	}

	public void setTotalAmountExcludingVat(BigDecimal totalAmountExcludingVat) {
		this.totalAmountExcludingVat = totalAmountExcludingVat;
	}

	public BigDecimal getTicketDiscountAmount() {
		return ticketDiscountAmount;
	}

	public void setTicketDiscountAmount(BigDecimal ticketDiscountAmount) {
		this.ticketDiscountAmount = ticketDiscountAmount;
	}

	public String getPromotionCode() {
		return promotionCode;
	}

	public void setPromotionCode(String promotionCode) {
		this.promotionCode = promotionCode;
	}

	public String getConventionCode() {
		return conventionCode;
	}

	public void setConventionCode(String conventionCode) {
		this.conventionCode = conventionCode;
	}
}
