package com.digithink.zsretail.erp.api.dto;

import java.math.BigDecimal;

public class ErpTicketPaymentDTO {

	private String paymentMethodExternalId;
	private String paymentReference;
	private BigDecimal amount;
	private String currency;
	/** 3.13.1: the payment's N° titre, as stored; null without one. */
	private String titleNumber;

	public String getPaymentMethodExternalId() {
		return paymentMethodExternalId;
	}

	public void setPaymentMethodExternalId(String paymentMethodExternalId) {
		this.paymentMethodExternalId = paymentMethodExternalId;
	}

	public String getPaymentReference() {
		return paymentReference;
	}

	public void setPaymentReference(String paymentReference) {
		this.paymentReference = paymentReference;
	}

	public BigDecimal getAmount() {
		return amount;
	}

	public void setAmount(BigDecimal amount) {
		this.amount = amount;
	}

	public String getCurrency() {
		return currency;
	}

	public void setCurrency(String currency) {
		this.currency = currency;
	}

	public String getTitleNumber() {
		return titleNumber;
	}

	public void setTitleNumber(String titleNumber) {
		this.titleNumber = titleNumber;
	}
}

