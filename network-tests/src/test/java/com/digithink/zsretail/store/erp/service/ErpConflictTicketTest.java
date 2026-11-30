package com.digithink.zsretail.store.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.erp.service.ErpCommunicationService;
import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.store.service.SalesHeaderService;
import com.digithink.zsretail.support.Installations;

/**
 * 3.6.0, "already in the ERP with a different amount", a ticket (ErpAmountConflict, the manager mocked): the ERP's
 * ticket under our number is not ours. Kept, TOTALLY_SYNCHED, the ERP's total in erp_conflict_amount, and never
 * invoiced (its erpNo is the other ticket's): the job does not ask the invoice nor pick the ticket again, "invoice now"
 * answers ERP_CONFLICT with both totals and sends nothing, prepare-invoice refuses it. Within 10 millimes: ours, as
 * before.
 */
class ErpConflictTicketTest {

	private ErpSynchronizationManager manager;
	private SalesHeaderRepository headers;
	private CurrentUserProvider users;
	private ErpCommunicationService communications;
	private SalesHeader ticket;
	private TicketExportService exports;
	@TempDir
	Path uploads;

	@BeforeEach
	void setUp() {
		manager = mock(ErpSynchronizationManager.class);
		headers = mock(SalesHeaderRepository.class);
		SalesLineRepository lines = mock(SalesLineRepository.class);
		users = mock(CurrentUserProvider.class);
		communications = mock(ErpCommunicationService.class);
		when(users.currentUserHasPermission(InvoiceNowService.PERMISSION)).thenReturn(true);
		GeneralSetupService setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode("DEFAULT_LOCATION")).thenReturn("PV-GREMDA");
		ticket = new SalesHeader();
		ticket.setId(7L);
		ticket.setSalesNumber("PV-GREMDA251130001");
		ticket.setSalesDate(LocalDateTime.of(2026, 11, 30, 10, 0));
		ticket.setStatus(TransactionStatus.COMPLETED);
		ticket.setTotalAmount(45.0);
		ticket.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		Item item = new Item();
		item.setItemCode("COS-COF-PAR-0001");
		SalesLine line = new SalesLine();
		line.setItem(item);
		line.setQuantity(BigDecimal.ONE);
		line.setUnitPrice(37.81513);
		line.setLineTotal(37.815);
		line.setLineTotalIncludingVat(45.0);
		line.setSynched(false);
		when(lines.findBySalesHeader(ticket)).thenReturn(Arrays.asList(line));
		when(headers.findById(7L)).thenReturn(Optional.of(ticket));
		exports = new TicketExportService(manager, headers, lines, setup, parafendri(), communications,
				new ErpInvoicePdfFiles(uploads.toString()), null);
	}

	private static MockEnvironment parafendri() {
		MockEnvironment env = Installations.type("store");
		env.setProperty("erp.connector", "parafendri");
		return env;
	}

	private InvoiceNowService invoiceNow() {
		return new InvoiceNowService(exports, users, parafendri(), new ErpInvoicePdfFiles(uploads.toString()));
	}

	private static ErpOperationResult found(String amount) {
		return ErpOperationResult.success("CV-000099").alreadyInErp(new BigDecimal(amount), null);
	}

	private void prepared() {
		ticket.setInvoiced(true);
		ticket.setFiscalRegistration("1234567A/M/000");
	}

	@Test
	@DisplayName("The job, a ticket prepared for an invoice found with another total: kept, TOTALLY_SYNCHED, the ERP's"
			+ " total kept, no invoice asked, not an error of the run")
	void jobConflict() {
		prepared();
		when(manager.pushTicket(any())).thenReturn(found("152.001"));
		exports.exportTicket(ticket); // no exception: not an error of the run
		assertEquals("CV-000099", ticket.getErpNo(), "never posted again: the number found");
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ticket.getSynchronizationStatus(), "never picked again");
		assertEquals(Double.valueOf(152.001), ticket.getErpConflictAmount());
		verify(manager, never()).requestInvoice(anyString(), any(), any());
		assertNull(ticket.getInvoiceNumber());
	}

	@Test
	@DisplayName("The job, found within 10 millimes (45.004): ours, the invoice asked as before")
	void jobSameTicket() {
		prepared();
		when(manager.pushTicket(any())).thenReturn(found("45.004"));
		when(manager.requestInvoice("CV-000099", "1234567A/M/000", null))
				.thenReturn(ErpInvoiceResult.invoiced("FV-000001", "%PDF".getBytes(StandardCharsets.UTF_8), null, null,
						null));
		exports.exportTicket(ticket);
		assertNull(ticket.getErpConflictAmount());
		assertEquals("FV-000001", ticket.getInvoiceNumber());
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ticket.getSynchronizationStatus());
	}

	@Test
	@DisplayName("A ticket in conflict picked again (left PARTIALLY_SYNCHED): TOTALLY_SYNCHED, nothing sent, no log row")
	void conflictPickedAgain() {
		prepared();
		ticket.setErpNo("CV-000099");
		ticket.setErpConflictAmount(152.001);
		ticket.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
		exports.exportTicket(ticket);
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ticket.getSynchronizationStatus());
		verifyNoInteractions(manager);
		verifyNoInteractions(communications);
	}

	@Test
	@DisplayName("\"Invoice now\" finding the conflict: ERP_CONFLICT (200) with both totals, no invoice asked")
	void invoiceNowFindsConflict() {
		when(manager.pushTicket(any())).thenReturn(found("152.001"));
		InvoiceNowService.Answer answer = invoiceNow().invoiceNow(7L, "1234567A/M/000", "Société Test");
		assertEquals(HttpStatus.OK, answer.getStatus());
		assertEquals("ERP_CONFLICT", answer.getBody().get("outcome"));
		assertEquals(152.001, answer.getBody().get("erpAmount"));
		assertEquals(45.0, answer.getBody().get("ourAmount"));
		assertEquals("CV-000099", answer.getBody().get("erpNo"));
		verify(manager, never()).requestInvoice(anyString(), any(), any());
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ticket.getSynchronizationStatus());
		assertEquals(Double.valueOf(152.001), ticket.getErpConflictAmount());
	}

	@Test
	@DisplayName("\"Invoice now\" on a ticket in conflict: ERP_CONFLICT, nothing prepared, nothing sent")
	void invoiceNowOnConflict() {
		ticket.setErpNo("CV-000099");
		ticket.setErpConflictAmount(152.001);
		ticket.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
		InvoiceNowService.Answer answer = invoiceNow().invoiceNow(7L, "1234567A/M/000", "Société Test");
		assertEquals("ERP_CONFLICT", answer.getBody().get("outcome"));
		assertTrue(String.valueOf(answer.getBody().get("message")).contains("already in the ERP with a different amount"));
		assertFalse(Boolean.TRUE.equals(ticket.getInvoiced()), "not prepared");
		assertNull(ticket.getFiscalRegistration());
		verifyNoInteractions(manager);
		verify(headers, never()).save(any());
	}

	@Test
	@DisplayName("prepare-invoice refuses a ticket in conflict (400 through IllegalArgumentException), nothing changed")
	void prepareInvoiceRefused() throws Exception {
		ticket.setErpNo("CV-000099");
		ticket.setErpConflictAmount(152.001);
		ticket.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
		SalesHeaderService service = new SalesHeaderService();
		Field repository = SalesHeaderService.class.getDeclaredField("salesHeaderRepository");
		repository.setAccessible(true);
		repository.set(service, headers);
		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> service.prepareInvoice(7L, "1234567A/M/000", "Société Test"));
		assertTrue(refused.getMessage().contains("already in the ERP with a different amount (ERP 152.001, ours 45.0)"),
				refused.getMessage());
		assertFalse(Boolean.TRUE.equals(ticket.getInvoiced()));
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ticket.getSynchronizationStatus());
		verify(headers, never()).save(any());
	}
}
