package com.digithink.zsretail.store.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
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
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.support.Installations;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * 3.6.0, ParaFendri step 3: "invoice now" (InvoiceNowService → TicketExportService.invoiceNow), the ERP's manager
 * mocked. The outcomes: invoiced (posted, then invoiced, the PDF written), queued (the ERP not reached), uncertain (sent,
 * no answer: one WARN naming the ticket), refused (the ERP's text); a second click replaces the matricule and the name,
 * an invoiced ticket answers already invoiced and changes nothing. 409 for another connector, 403 without the right,
 * nothing changed. The lock: the job and the click never send the same ticket at the same time. The calls of the click
 * run with ErpQuickCalls (the short timeouts), the job's not.
 */
class InvoiceNowTest {

	private static final String PDF = "%PDF-1.4\n%test\n%%EOF\n";

	private ErpSynchronizationManager manager;
	private SalesHeaderRepository headers;
	private SalesLineRepository lines;
	private CurrentUserProvider users;
	private SalesHeader ticket;
	private TicketExportService exports;
	private ListAppender<ILoggingEvent> log;
	@TempDir
	Path uploads;

	@BeforeEach
	void setUp() {
		manager = mock(ErpSynchronizationManager.class);
		headers = mock(SalesHeaderRepository.class);
		lines = mock(SalesLineRepository.class);
		users = mock(CurrentUserProvider.class);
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
		List<SalesLine> ticketLines = Arrays.asList(line);
		when(lines.findBySalesHeader(ticket)).thenReturn(ticketLines);
		when(headers.findById(7L)).thenReturn(Optional.of(ticket));
		exports = new TicketExportService(manager, headers, lines, setup, env("parafendri"),
				mock(ErpCommunicationService.class), new ErpInvoicePdfFiles(uploads.toString()), null);

		log = new ListAppender<>();
		log.start();
		((Logger) LoggerFactory.getLogger(TicketExportService.class)).addAppender(log);
	}

	@AfterEach
	void tearDown() {
		((Logger) LoggerFactory.getLogger(TicketExportService.class)).detachAppender(log);
	}

	private static MockEnvironment env(String connector) {
		MockEnvironment env = Installations.type("store");
		env.setProperty("erp.connector", connector);
		return env;
	}

	private InvoiceNowService service(String connector) {
		TicketExportService tickets = "parafendri".equals(connector) ? exports
				: new TicketExportService(manager, headers, lines, mock(GeneralSetupService.class), env(connector),
						mock(ErpCommunicationService.class), new ErpInvoicePdfFiles(uploads.toString()), null);
		return new InvoiceNowService(tickets, users, env(connector), new ErpInvoicePdfFiles(uploads.toString()));
	}

	private static ErpInvoiceResult invoice(String number) {
		return ErpInvoiceResult.invoiced(number, PDF.getBytes(StandardCharsets.UTF_8), null, null, null);
	}

	@Test
	@DisplayName("Invoiced: prepared, posted, invoiced at once with the quick timeouts; the number, the PDF written")
	void invoiced() {
		boolean[] quick = new boolean[2];
		when(manager.pushTicket(any())).thenAnswer(call -> {
			quick[0] = ErpQuickCalls.active();
			return ErpOperationResult.success("CV-000001");
		});
		when(manager.requestInvoice("CV-000001", "1234567A/M/000", "Société Test")).thenAnswer(call -> {
			quick[1] = ErpQuickCalls.active();
			return invoice("FV-000001");
		});
		InvoiceNowService.Answer answer = service("parafendri").invoiceNow(7L, " 1234567A/M/000 ", "Société Test");

		assertEquals(HttpStatus.OK, answer.getStatus());
		assertEquals("INVOICED", answer.getBody().get("outcome"));
		assertEquals("FV-000001", answer.getBody().get("invoiceNumber"));
		assertEquals("CV-000001", answer.getBody().get("erpNo"));
		assertTrue(quick[0] && quick[1], "the click's calls with the short timeouts");
		assertFalse(ErpQuickCalls.active(), "the mark removed after");
		assertTrue(ticket.getInvoiced());
		assertEquals("1234567A/M/000", ticket.getFiscalRegistration());
		assertEquals("FV-000001", ticket.getInvoiceNumber());
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ticket.getSynchronizationStatus());
		assertTrue(uploads.resolve("erp-invoices").resolve("FV-000001.pdf").toFile().exists());
		assertEquals(Boolean.TRUE, answer.getBody().get("pdfAvailable"), "the PDF here: the screen opens it");
	}

	@Test
	@DisplayName("3.6.0: invoiced without a PDF (the test BC's empty invoicePdfBase64): pdfAvailable false, no file")
	void invoicedWithoutPdf() {
		when(manager.pushTicket(any())).thenReturn(ErpOperationResult.success("CV-000001"));
		when(manager.requestInvoice(anyString(), any(), any()))
				.thenReturn(ErpInvoiceResult.invoiced("FV-000002", new byte[0], null, null, null));
		InvoiceNowService.Answer answer = service("parafendri").invoiceNow(7L, "1234567A/M/000", null);

		assertEquals("INVOICED", answer.getBody().get("outcome"));
		assertEquals("FV-000002", answer.getBody().get("invoiceNumber"));
		assertEquals(Boolean.FALSE, answer.getBody().get("pdfAvailable"), "no PDF: the screen does not ask it");
		assertFalse(uploads.resolve("erp-invoices").resolve("FV-000002.pdf").toFile().exists());
	}

	@Test
	@DisplayName("Queued: the ERP not reached, nothing sent; the ticket stays prepared for the job")
	void queued() {
		when(manager.pushTicket(any())).thenReturn(ErpOperationResult
				.failure("parafendri: posting the ticket ... failed: no answer or timeout").withFailure(ErpFailure.NOT_REACHABLE));
		InvoiceNowService.Answer answer = service("parafendri").invoiceNow(7L, "1234567A/M/000", null);

		assertEquals(HttpStatus.OK, answer.getStatus());
		assertEquals("QUEUED", answer.getBody().get("outcome"));
		assertTrue(ticket.getInvoiced(), "prepared: the job asks the invoice later");
		assertNull(ticket.getErpNo());
		assertNull(ticket.getInvoiceNumber());
		verify(manager, never()).requestInvoice(anyString(), any(), any());
		assertFalse(warned(), "no uncertain WARN");
	}

	@Test
	@DisplayName("Uncertain: sent, no answer in time: one WARN naming the ticket; nothing marked as sent")
	void uncertain() {
		when(manager.pushTicket(any())).thenReturn(ErpOperationResult
				.failure("parafendri: posting the ticket ... failed: Read timed out").withFailure(ErpFailure.NO_ANSWER));
		InvoiceNowService.Answer answer = service("parafendri").invoiceNow(7L, "1234567A/M/000", null);

		assertEquals(HttpStatus.OK, answer.getStatus());
		assertEquals("UNCERTAIN", answer.getBody().get("outcome"));
		assertNull(ticket.getErpNo());
		assertTrue(warned(), "one WARN naming the ticket");
		assertEquals(1, log.list.stream().filter(e -> e.getLevel() == Level.WARN
				&& e.getFormattedMessage().contains("PV-GREMDA251130001")
				&& e.getFormattedMessage().contains("UNCERTAIN")).count());
	}

	@Test
	@DisplayName("Uncertain on the invoice request too (posted, the invoice asked, no answer): the post kept")
	void uncertainInvoice() {
		when(manager.pushTicket(any())).thenReturn(ErpOperationResult.success("CV-000001"));
		when(manager.requestInvoice(anyString(), any(), any())).thenReturn(ErpInvoiceResult.of(
				ErpOperationResult.failure("Read timed out").withFailure(ErpFailure.NO_ANSWER)));
		InvoiceNowService.Answer answer = service("parafendri").invoiceNow(7L, "1234567A/M/000", null);
		assertEquals("UNCERTAIN", answer.getBody().get("outcome"));
		assertEquals("CV-000001", ticket.getErpNo(), "the post kept");
		assertEquals(SynchronizationStatus.PARTIALLY_SYNCHED, ticket.getSynchronizationStatus());
		assertTrue(warned());
	}

	@Test
	@DisplayName("Refused: the ERP's own text; a second click with another matricule and name replaces them, then invoiced")
	void refusedThenSecondClick() {
		// The order refused (not in the ERP): a second click replaces the matricule and the name, then sends
		when(manager.pushTicket(any())).thenReturn(ErpOperationResult
				.failure("parafendri: posting the ticket ... failed: HTTP 400 : Le client est bloqué.")
				.withFailure(ErpFailure.REFUSED));
		InvoiceNowService.Answer refused = service("parafendri").invoiceNow(7L, "OLD/M/000", "Ancien nom");
		assertEquals(HttpStatus.OK, refused.getStatus());
		assertEquals("REFUSED", refused.getBody().get("outcome"));
		assertTrue(String.valueOf(refused.getBody().get("message")).endsWith("Le client est bloqué."));
		assertEquals("OLD/M/000", ticket.getFiscalRegistration());
		assertNull(ticket.getErpNo());

		when(manager.pushTicket(any())).thenReturn(ErpOperationResult.success("CV-000001"));
		when(manager.requestInvoice("CV-000001", "NEW/M/000", "Nouveau nom")).thenReturn(invoice("FV-000009"));
		InvoiceNowService.Answer second = service("parafendri").invoiceNow(7L, "NEW/M/000", "Nouveau nom");
		assertEquals("INVOICED", second.getBody().get("outcome"));
		assertEquals("NEW/M/000", ticket.getFiscalRegistration(), "replaced");
		assertEquals("Nouveau nom", ticket.getInvoiceCustomerName(), "replaced");
		verify(manager, times(2)).pushTicket(any());
	}

	@Test
	@DisplayName("Step 3 part 4b: the order already in the ERP: prepared, the invoice asked with these fields (the connector updates the order); not reachable: QUEUED")
	void orderAlreadyInErp() {
		// Posted before any invoice was asked: the connector sets the fields on the order, then invoices
		ticket.setErpNo("CV-000001");
		ticket.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
		when(manager.requestInvoice("CV-000001", "1234567A/M/000", "Société Test")).thenReturn(invoice("FV-000001"));
		InvoiceNowService.Answer answer = service("parafendri").invoiceNow(7L, "1234567A/M/000", "Société Test");
		assertEquals(HttpStatus.OK, answer.getStatus());
		assertEquals("INVOICED", answer.getBody().get("outcome"));
		assertTrue(ticket.getInvoiced());
		assertEquals("1234567A/M/000", ticket.getFiscalRegistration());
		verify(manager, never()).pushTicket(any());

		// Another ticket in the ERP, the modification not reachable: QUEUED, prepared (the job does it again)
		ticket.setInvoiceNumber(null);
		ticket.setInvoiced(false);
		ticket.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
		when(manager.requestInvoice("CV-000001", "NEW/M/000", null)).thenReturn(ErpInvoiceResult.of(ErpOperationResult
				.failure("parafendri: changing the invoice name and matricule of sales order ... no answer")
				.withFailure(ErpFailure.NOT_REACHABLE)));
		InvoiceNowService.Answer queued = service("parafendri").invoiceNow(7L, "NEW/M/000", null);
		assertEquals("QUEUED", queued.getBody().get("outcome"));
		assertEquals("NEW/M/000", ticket.getFiscalRegistration(), "prepared with the new matricule");
		assertEquals(SynchronizationStatus.PARTIALLY_SYNCHED, ticket.getSynchronizationStatus());
	}

	@Test
	@DisplayName("Step 3 part 4a: a matricule over 20 characters: 400, nothing read")
	void fiscalRegistrationTooLong() {
		InvoiceNowService.Answer answer = service("parafendri").invoiceNow(7L, "123456789012345678901", null);
		assertEquals(HttpStatus.BAD_REQUEST, answer.getStatus());
		assertTrue(String.valueOf(answer.getBody().get("message")).startsWith("Fiscal Registration must not exceed 20"));
		verify(headers, never()).findById(any());
		assertEquals(HttpStatus.NOT_FOUND, service("parafendri").invoiceNow(99L, "12345678901234567890", null).getStatus(),
				"20 characters pass the check (then an unknown ticket: 404)");
	}

	@Test
	@DisplayName("The invoice made but its PDF not written here: INVOICED with its number kept (fetched again when opened)")
	void pdfNotWritten() throws Exception {
		// app.upload.dir is a plain file: the folder erp-invoices cannot be made under it
		Path notADirectory = Files.createFile(uploads.resolve("not-a-directory"));
		GeneralSetupService setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode("DEFAULT_LOCATION")).thenReturn("PV-GREMDA");
		TicketExportService broken = new TicketExportService(manager, headers, lines, setup, env("parafendri"),
				mock(ErpCommunicationService.class), new ErpInvoicePdfFiles(notADirectory.toString()), null);
		when(manager.pushTicket(any())).thenReturn(ErpOperationResult.success("CV-000001"));
		when(manager.requestInvoice(anyString(), any(), any())).thenReturn(invoice("FV-000001"));
		InvoiceNowService.Answer answer = new InvoiceNowService(broken, users, env("parafendri"),
				new ErpInvoicePdfFiles(notADirectory.toString())).invoiceNow(7L, "1234567A/M/000", null);

		assertEquals("INVOICED", answer.getBody().get("outcome"));
		assertEquals("FV-000001", answer.getBody().get("invoiceNumber"));
		assertTrue(String.valueOf(answer.getBody().get("message")).contains("fetched again from the ERP when it is opened"));
		assertEquals("FV-000001", ticket.getInvoiceNumber(), "the number kept");
		assertEquals(Boolean.FALSE, answer.getBody().get("pdfAvailable"), "not written here: not opened at once");
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ticket.getSynchronizationStatus());
	}

	@Test
	@DisplayName("Already invoiced: the number answered, nothing changed, nothing sent")
	void alreadyInvoiced() {
		ticket.setInvoiced(true);
		ticket.setErpNo("CV-000001");
		ticket.setFiscalRegistration("KEPT/M/000");
		ticket.setInvoiceNumber("FV-000001");
		ticket.setSynchronizationStatus(SynchronizationStatus.TOTALLY_SYNCHED);
		InvoiceNowService.Answer answer = service("parafendri").invoiceNow(7L, "OTHER/M/000", "Autre");
		assertEquals(HttpStatus.OK, answer.getStatus());
		assertEquals("ALREADY_INVOICED", answer.getBody().get("outcome"));
		assertEquals("FV-000001", answer.getBody().get("invoiceNumber"));
		assertEquals("KEPT/M/000", ticket.getFiscalRegistration(), "unchanged");
		assertEquals(Boolean.FALSE, answer.getBody().get("pdfAvailable"), "no file of FV-000001 here");
		verifyNoInteractions(manager);
		verify(headers, never()).save(any());
	}

	@Test
	@DisplayName("409 for a connector that does not make the invoices (EMTOP, no ERP): nothing read, nothing changed")
	void notSupported() {
		for (String connector : new String[] { "emtop", "none" }) {
			InvoiceNowService.Answer answer = service(connector).invoiceNow(7L, "1234567A/M/000", null);
			assertEquals(HttpStatus.CONFLICT, answer.getStatus(), connector);
			assertEquals("NOT_SUPPORTED", answer.getBody().get("outcome"));
		}
		verifyNoInteractions(manager);
		verify(headers, never()).findById(any());
		assertFalse(Boolean.TRUE.equals(ticket.getInvoiced()));
	}

	@Test
	@DisplayName("The right read:prepare-invoice: without it 403, nothing read, nothing changed")
	void right() {
		when(users.currentUserHasPermission(InvoiceNowService.PERMISSION)).thenReturn(false);
		InvoiceNowService.Answer answer = service("parafendri").invoiceNow(7L, "1234567A/M/000", null);
		assertEquals(HttpStatus.FORBIDDEN, answer.getStatus());
		verifyNoInteractions(manager);
		verify(headers, never()).findById(any());
		assertFalse(Boolean.TRUE.equals(ticket.getInvoiced()));
	}

	@Test
	@DisplayName("The lock: while the job sends the ticket the click answers BUSY (409), and the reverse: the job leaves it")
	void lock() throws Exception {
		CountDownLatch inside = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		when(manager.pushTicket(any())).thenAnswer(call -> {
			inside.countDown();
			release.await(10, TimeUnit.SECONDS);
			return ErpOperationResult.success("CV-000001");
		});
		ExecutorService other = Executors.newSingleThreadExecutor();
		try {
			// The job is sending it
			Future<?> job = other.submit(() -> exports.exportTicket(ticket));
			assertTrue(inside.await(10, TimeUnit.SECONDS));
			InvoiceNowService.Answer busy = service("parafendri").invoiceNow(7L, "1234567A/M/000", null);
			assertEquals(HttpStatus.CONFLICT, busy.getStatus());
			assertEquals("BUSY", busy.getBody().get("outcome"));
			assertFalse(Boolean.TRUE.equals(ticket.getInvoiced()), "nothing changed by the click");
			release.countDown();
			job.get(10, TimeUnit.SECONDS);
			assertEquals("CV-000001", ticket.getErpNo());

			// The click is sending it (the invoice asked): the job leaves it, no error, no second call. The ticket was
			// prepared with this matricule (its order already in the ERP: the connector would set the fields first)
			ticket.setInvoiced(true);
			ticket.setFiscalRegistration("1234567A/M/000");
			CountDownLatch inside2 = new CountDownLatch(1);
			CountDownLatch release2 = new CountDownLatch(1);
			when(manager.requestInvoice(anyString(), any(), any())).thenAnswer(call -> {
				inside2.countDown();
				release2.await(10, TimeUnit.SECONDS);
				return invoice("FV-000001");
			});
			Future<InvoiceNowService.Answer> click = other
					.submit(() -> service("parafendri").invoiceNow(7L, "1234567A/M/000", null));
			assertTrue(inside2.await(10, TimeUnit.SECONDS));
			exports.exportTicket(ticket); // the job's turn: left, not thrown
			release2.countDown();
			assertEquals("INVOICED", click.get(10, TimeUnit.SECONDS).getBody().get("outcome"));
			verify(manager, times(1)).pushTicket(any());
			verify(manager, times(1)).requestInvoice(anyString(), any(), any());
		} finally {
			release.countDown();
			other.shutdownNow();
		}
	}

	@Test
	@DisplayName("The job's calls are not quick (its own timeouts)")
	void jobNotQuick() {
		boolean[] quick = { true };
		when(manager.pushTicket(any())).thenAnswer(call -> {
			quick[0] = ErpQuickCalls.active();
			return ErpOperationResult.success("CV-000001");
		});
		exports.exportTicket(ticket);
		assertFalse(quick[0]);
	}

	private boolean warned() {
		return log.list.stream().anyMatch(e -> e.getLevel() == Level.WARN && e.getFormattedMessage().contains("UNCERTAIN"));
	}
}
