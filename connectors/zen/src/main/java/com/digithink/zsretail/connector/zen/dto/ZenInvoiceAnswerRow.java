package com.digithink.zsretail.connector.zen.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z5): a ticket's invoice as Business Central gives it, the answer of POST shipAndInvoice
 * (orderNo, invoiceNo) or a row of salesInvoices (number, orderNo, ticketNo): the invoice number, the PDF in base64, and
 * pdfError, the reason when the invoice was posted but its PDF failed (then invoicePdfBase64 is empty).
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZenInvoiceAnswerRow {

	/** salesInvoices: the invoice number. */
	private String number;
	/** shipAndInvoice: the invoice number. */
	private String invoiceNo;
	private String orderNo;
	private String ticketNo;
	private String invoicePdfBase64;
	private String pdfError;
	private String lastModifiedDateTime;

	/** The invoice number, from either page; null when none. */
	public String invoiceNumber() {
		String value = invoiceNo != null && !invoiceNo.trim().isEmpty() ? invoiceNo : number;
		return value == null || value.trim().isEmpty() ? null : value.trim();
	}
}
