package com.digithink.zsretail.headoffice.service;

import java.time.LocalDate;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.AcceptedTicket;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.repository.AcceptedTicketRepository;
import com.digithink.zsretail.core.service.PaymentMethodUses;
import com.digithink.zsretail.core.service.TicketBarcodeParser;
import com.digithink.zsretail.core.service.TicketBarcodeParser.Reading;

/**
 * 3.12.0: a head office's answers about its payment methods. It takes no payment: a method is used when a ticket received
 * from a store was paid with its code (one seek of ix_ho_ticket_payment_method; the parameter cast to the column's varchar,
 * an nvarchar one would scan). The accepted ticket lines used in the stores are not known here.
 */
@Component
public class HoPaymentMethodUses implements PaymentMethodUses {

	static final String USED = "select top 1 1 from ho_ticket_payment where payment_method_code = cast(? as varchar(255))";

	private final JdbcTemplate jdbc;
	private final AcceptedTicketRepository acceptedTickets;

	public HoPaymentMethodUses(JdbcTemplate jdbc, AcceptedTicketRepository acceptedTickets) {
		this.jdbc = jdbc;
		this.acceptedTickets = acceptedTickets;
	}

	@Override
	public int ofMethod(PaymentMethod method) {
		return jdbc.queryForList(USED, Integer.class, method.getCode()).size();
	}

	@Override
	public long ofTicket(AcceptedTicket line) {
		return 0;
	}

	@Override
	public Reading test(PaymentMethod method, String barcode, LocalDate date) {
		return TicketBarcodeParser.read(barcode, date, acceptedTickets.findAll(), method.getId());
	}
}
