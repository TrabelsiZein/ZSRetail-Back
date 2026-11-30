package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.store.erp.service.InvoiceNowService;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.support.Installations;

/**
 * 3.6.0: prepare-invoice applies the matricule limit the connector in effect declares, as invoice-now: ParaFendri
 * (WHOLE_TICKET_EXPORT) refuses more than ErpTicketDTO.INVOICE_FISCAL_REGISTRATION_MAX (20) with invoice-now's message,
 * nothing stored; EMTOP declares none and keeps any length.
 */
class PrepareInvoiceLimitTest {

	private static final String TWENTY = "12345678901234567890";

	private SalesHeaderRepository headers;
	private SalesHeader ticket;

	@BeforeEach
	void setUp() {
		headers = mock(SalesHeaderRepository.class);
		ticket = new SalesHeader();
		ticket.setId(7L);
		ticket.setSalesNumber("PV-GREMDA261130099");
		ticket.setStatus(TransactionStatus.COMPLETED);
		when(headers.findById(7L)).thenReturn(Optional.of(ticket));
		when(headers.save(any())).thenAnswer(call -> call.getArgument(0));
	}

	private SalesHeaderService service(String connector) {
		SalesHeaderService service = new SalesHeaderService();
		ReflectionTestUtils.setField(service, "salesHeaderRepository", headers);
		MockEnvironment env = Installations.type("store");
		env.setProperty("erp.connector", connector);
		ReflectionTestUtils.setField(service, "environment", env);
		return service;
	}

	@Test
	@DisplayName("ParaFendri: 21 characters refused with invoice-now's message, nothing stored")
	void parafendriRefusesLonger() {
		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> service("parafendri").prepareInvoice(7L, TWENTY + "1", null));
		assertEquals("Fiscal Registration must not exceed 20 characters (ERP limit). Current length: 21",
				refused.getMessage());
		verify(headers, never()).save(any());
		assertNull(ticket.getFiscalRegistration());
	}

	@Test
	@DisplayName("ParaFendri: 20 characters (spaces around trimmed) accepted and stored")
	void parafendriAcceptsTwenty() {
		SalesHeader saved = service("parafendri").prepareInvoice(7L, "  " + TWENTY + " ", null);
		assertEquals(TWENTY, saved.getFiscalRegistration());
		assertTrue(saved.getInvoiced());
	}

	@Test
	@DisplayName("EMTOP declares no limit: 30 characters stored as before")
	void emtopKeepsAnyLength() {
		String thirty = TWENTY + "1234567890";
		SalesHeader saved = service("emtop").prepareInvoice(7L, thirty, null);
		assertEquals(thirty, saved.getFiscalRegistration());
	}

	@Test
	@DisplayName("The limit declared: 20 for ParaFendri, none for EMTOP or without an ERP")
	void declaredLimit() {
		MockEnvironment parafendri = Installations.type("store");
		parafendri.setProperty("erp.connector", "parafendri");
		MockEnvironment emtop = Installations.type("store");
		emtop.setProperty("erp.connector", "emtop");
		assertEquals(20, InvoiceNowService.fiscalRegistrationMax(parafendri));
		assertNull(InvoiceNowService.fiscalRegistrationMax(emtop));
		assertNull(InvoiceNowService.fiscalRegistrationMax(Installations.type("store")));
		assertNull(InvoiceNowService.fiscalRegistrationMax(null));
	}
}
