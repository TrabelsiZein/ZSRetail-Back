package com.digithink.zsretail.store.service;

import java.time.LocalDate;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.AcceptedTicket;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.service.PaymentMethodUses;
import com.digithink.zsretail.core.service.TicketBarcodeParser.Reading;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;

/** 3.12.0: a store's answers about its payment methods: its own payments, payment changes and session counts. */
@Component
public class StorePaymentMethodUses implements PaymentMethodUses {

	/** The rows that point to a method: its payments, the payment changes from or to it, the session count lines. */
	static final String USES = "SELECT (SELECT COUNT(*) FROM payment WHERE payment_method_id = ?)"
			+ " + (SELECT COUNT(*) FROM payment_change_log WHERE old_payment_method_id = ? OR new_payment_method_id = ?)"
			+ " + (SELECT COUNT(*) FROM session_cash_count WHERE payment_method_id = ?)";

	private final JdbcTemplate jdbc;
	private final ScannedTicketPaymentRepository scannedTicketPayments;
	private final ScannedTicketService scannedTickets;

	public StorePaymentMethodUses(JdbcTemplate jdbc, ScannedTicketPaymentRepository scannedTicketPayments,
			ScannedTicketService scannedTickets) {
		this.jdbc = jdbc;
		this.scannedTicketPayments = scannedTicketPayments;
		this.scannedTickets = scannedTickets;
	}

	@Override
	public int ofMethod(PaymentMethod method) {
		Long id = method.getId();
		Integer uses = jdbc.queryForObject(USES, Integer.class, id, id, id, id);
		return uses != null ? uses : 0;
	}

	@Override
	public long ofTicket(AcceptedTicket line) {
		return scannedTicketPayments.countByAcceptedTicket(line);
	}

	@Override
	public Reading test(PaymentMethod method, String barcode, LocalDate date) {
		return scannedTickets.test(method, barcode, date);
	}
}
