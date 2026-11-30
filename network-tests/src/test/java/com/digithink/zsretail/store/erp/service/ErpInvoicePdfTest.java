package com.digithink.zsretail.store.erp.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.InvoiceHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.support.Installations;

/**
 * 3.6.0, ParaFendri step 3 part 2: GET /sales-header/{id}/erp-invoice-pdf (ErpInvoicePdfService), the ERP's manager
 * mocked. The file present: answered, the ERP not asked. Missing: asked again with the quick timeouts, written, answered.
 * The ERP not reachable: 503 "not available now"; no ERP invoice: 404; another connector: 409; no right: 403.
 */
class ErpInvoicePdfTest {

	private static final byte[] PDF = "%PDF-1.4\n%test\n%%EOF\n".getBytes(StandardCharsets.UTF_8);

	private ErpSynchronizationManager manager;
	private SalesHeaderRepository headers;
	private CurrentUserProvider users;
	private SalesHeader ticket;
	private ErpInvoicePdfFiles files;
	@TempDir
	Path uploads;

	@BeforeEach
	void setUp() {
		manager = mock(ErpSynchronizationManager.class);
		headers = mock(SalesHeaderRepository.class);
		users = mock(CurrentUserProvider.class);
		when(users.currentUserHasPermission(InvoiceNowService.PERMISSION)).thenReturn(true);
		files = new ErpInvoicePdfFiles(uploads.toString());
		ticket = new SalesHeader();
		ticket.setId(7L);
		ticket.setSalesNumber("PV-GREMDA251130001");
		ticket.setErpNo("CV-000001");
		ticket.setInvoiced(true);
		ticket.setFiscalRegistration("1234567A/M/000");
		ticket.setInvoiceNumber("FV-000001");
		when(headers.findById(7L)).thenReturn(Optional.of(ticket));
	}

	private ErpInvoicePdfService service(String connector) {
		MockEnvironment env = Installations.type("store");
		env.setProperty("erp.connector", connector);
		return new ErpInvoicePdfService(headers, manager, files, users, env);
	}

	@Test
	@DisplayName("The file present: answered inline as FV-000001.pdf, the ERP not asked")
	void filePresent() throws Exception {
		files.write("FV-000001", PDF);
		ErpInvoicePdfService.Answer answer = service("parafendri").pdfOf(7L);
		assertEquals(HttpStatus.OK, answer.getStatus());
		assertArrayEquals(PDF, answer.getPdf());
		assertEquals("FV-000001.pdf", answer.getFileName());
		verifyNoInteractions(manager);
	}

	@Test
	@DisplayName("The file missing: asked again from the ERP (quick timeouts), written, answered; the ticket unchanged")
	void fileMissingThenFetched() throws Exception {
		boolean[] quick = { false };
		when(manager.requestInvoice("CV-000001", "1234567A/M/000", null)).thenAnswer(call -> {
			quick[0] = ErpQuickCalls.active();
			return ErpInvoiceResult.invoiced("FV-000001", PDF, null, null, null);
		});
		ErpInvoicePdfService.Answer answer = service("parafendri").pdfOf(7L);
		assertEquals(HttpStatus.OK, answer.getStatus());
		assertArrayEquals(PDF, answer.getPdf());
		assertTrue(quick[0], "the short timeouts");
		assertArrayEquals(PDF, Files.readAllBytes(files.pathOf("FV-000001")), "written for the next time");
		verify(headers, never()).save(any());

		// The next time: from the file
		service("parafendri").pdfOf(7L);
		verify(manager, org.mockito.Mockito.times(1)).requestInvoice(any(), any(), any());
	}

	@Test
	@DisplayName("The ERP not reachable (or silent): 503, the invoice exists, its PDF not available now")
	void erpNotReachable() {
		for (ErpFailure failure : new ErpFailure[] { ErpFailure.NOT_REACHABLE, ErpFailure.NO_ANSWER }) {
			when(manager.requestInvoice(any(), any(), any())).thenReturn(ErpInvoiceResult
					.of(ErpOperationResult.failure("no answer or timeout").withFailure(failure)));
			ErpInvoicePdfService.Answer answer = service("parafendri").pdfOf(7L);
			assertEquals(HttpStatus.SERVICE_UNAVAILABLE, answer.getStatus(), failure.name());
			assertEquals("ERP_NOT_REACHABLE", answer.getCode());
			assertTrue(answer.getMessage().startsWith("Invoice FV-000001 exists but its PDF is not available now"));
			assertNull(answer.getPdf());
		}
		assertFalse(Files.exists(files.pathOf("FV-000001")));
	}

	@Test
	@DisplayName("The ERP refusing: 502 with its text; answering another number: 502, nothing written")
	void refusedOrOtherNumber() {
		when(manager.requestInvoice(any(), any(), any())).thenReturn(ErpInvoiceResult
				.of(ErpOperationResult.failure("HTTP 400: Commande inconnue").withFailure(ErpFailure.REFUSED)));
		ErpInvoicePdfService.Answer refused = service("parafendri").pdfOf(7L);
		assertEquals(HttpStatus.BAD_GATEWAY, refused.getStatus());
		assertTrue(refused.getMessage().endsWith("HTTP 400: Commande inconnue"));

		when(manager.requestInvoice(any(), any(), any()))
				.thenReturn(ErpInvoiceResult.invoiced("FV-000099", PDF, null, null, null));
		ErpInvoicePdfService.Answer other = service("parafendri").pdfOf(7L);
		assertEquals(HttpStatus.BAD_GATEWAY, other.getStatus());
		assertEquals("OTHER_INVOICE", other.getCode());
		assertFalse(Files.exists(files.pathOf("FV-000001")));
		assertFalse(Files.exists(files.pathOf("FV-000099")));
	}

	@Test
	@DisplayName("No ERP invoice number (or a local invoice): 404, the ERP not asked")
	void noInvoiceNumber() {
		ticket.setInvoiceNumber(null);
		assertEquals(HttpStatus.NOT_FOUND, service("parafendri").pdfOf(7L).getStatus());
		assertEquals("NO_ERP_INVOICE", service("parafendri").pdfOf(7L).getCode());
		ticket.setInvoiceNumber("FA-LOCAL-1");
		ticket.setInvoice(new InvoiceHeader());
		assertEquals(HttpStatus.NOT_FOUND, service("parafendri").pdfOf(7L).getStatus());
		assertEquals(HttpStatus.NOT_FOUND, service("parafendri").pdfOf(99L).getStatus());
		verifyNoInteractions(manager);
	}

	@Test
	@DisplayName("Another connector (EMTOP, none): 409 NOT_SUPPORTED, nothing read")
	void notSupported() {
		for (String connector : new String[] { "emtop", "none" }) {
			ErpInvoicePdfService.Answer answer = service(connector).pdfOf(7L);
			assertEquals(HttpStatus.CONFLICT, answer.getStatus(), connector);
			assertEquals("NOT_SUPPORTED", answer.getCode());
		}
		verify(headers, never()).findById(any());
		verifyNoInteractions(manager);
	}

	@Test
	@DisplayName("Without read:prepare-invoice: 403, nothing read")
	void right() {
		when(users.currentUserHasPermission(InvoiceNowService.PERMISSION)).thenReturn(false);
		assertEquals(HttpStatus.FORBIDDEN, service("parafendri").pdfOf(7L).getStatus());
		verify(headers, never()).findById(any());
		verifyNoInteractions(manager);
	}
}
