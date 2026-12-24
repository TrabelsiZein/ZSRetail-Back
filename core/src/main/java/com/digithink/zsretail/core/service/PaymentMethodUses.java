package com.digithink.zsretail.core.service;

import java.time.LocalDate;

import com.digithink.zsretail.core.model.AcceptedTicket;
import com.digithink.zsretail.core.model.PaymentMethod;

/**
 * 3.12.0: what the rules of the payment methods (PaymentMethodService, AcceptedTicketService) ask about the sales, which
 * only the application knows: a store counts its own payments, a head office the ones of the tickets it received. One bean
 * per application.
 */
public interface PaymentMethodUses {

	/** The rows that point to the method: above 0, it is never deleted and its behaviour never changes. */
	int ofMethod(PaymentMethod method);

	/** The sales an accepted ticket paid: above 0, it is never deleted. */
	long ofTicket(AcceptedTicket line);

	/** The admin's "test a barcode": the reading and, where the sales are known, the one that holds the barcode. */
	TicketBarcodeParser.Reading test(PaymentMethod method, String barcode, LocalDate date);
}
