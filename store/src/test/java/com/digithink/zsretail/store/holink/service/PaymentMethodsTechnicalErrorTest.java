package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.store.holink.service.PaymentMethodsDownHandler.ErrorKind;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, after the review: the head office's list not written for a technical cause (the store's database). Not a refusal:
 * tried again at each heartbeat, told to the store's page and to the head office with a short reason, in the log once while the
 * error stays the same, gone at the next success.
 */
class PaymentMethodsTechnicalErrorTest {

	private final PaymentMethodListWriter writer = mock(PaymentMethodListWriter.class);
	private final PaymentMethodsDownHandler handler;

	PaymentMethodsTechnicalErrorTest() {
		PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
		when(transactions.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
		handler = new PaymentMethodsDownHandler(writer, mock(DownRecordLog.class), transactions);
	}

	private static List<JsonNode> page(String version) throws Exception {
		return Collections.singletonList(new ObjectMapper().readTree("{\"code\":\"ALL\",\"version\":\"" + version
				+ "\",\"methods\":[],\"settings\":{}}"));
	}

	private static RuntimeException deadlock(int process) {
		return new DeadlockLoserDataAccessException("could not execute statement", new SQLException("Transaction (Process ID "
				+ process + ") was deadlocked on lock resources with another process and has been chosen as the deadlock victim.",
				"40001", 1205));
	}

	@Test
	@DisplayName("A deadlock, again, then a timeout, then it works: ERROR with its kind for the page and the heartbeat, tried again"
			+ " each time, two log lines for three failures, nothing left after the success")
	void failsThenWorks() throws Exception {
		handler.announced("v2");
		doThrow(deadlock(61)).when(writer).write(any());
		assertThrows(DeadlockLoserDataAccessException.class, () -> handler.apply(page("v2"), Collections.emptyList()));

		Map<String, Object> state = handler.state();
		assertEquals("ERROR", state.get("state").toString());
		assertEquals("TECHNICAL_ERROR", state.get("reason"));
		Map<?, ?> details = (Map<?, ?>) state.get("details");
		assertEquals("DEADLOCK", details.get("kind"));
		assertTrue(details.get("error").toString().startsWith("SQLException: Transaction (Process ID 61) was deadlocked"));
		assertNull(state.get("version"), "no list applied since the start");
		HeadOfficeHeartbeatDTO.PaymentMethods report = handler.report();
		assertNull(report.getVersion());
		assertEquals("v2", report.getRefusedVersion());
		assertEquals("TECHNICAL_ERROR", report.getReason());
		assertEquals("DEADLOCK", report.getDetails().get("kind"));
		assertTrue(handler.isBehind(), "asked again at the next heartbeat, unlike a refusal");
		assertEquals(1, handler.failuresLogged());

		doThrow(deadlock(74)).when(writer).write(any()); // the same error, another text
		assertThrows(RuntimeException.class, () -> handler.apply(page("v2"), Collections.emptyList()));
		assertEquals(1, handler.failuresLogged(), "not one line per heartbeat");
		assertTrue(handler.report().getDetails().get("error").contains("Process ID 74"), "the last text is the one told");

		doThrow(new TransactionTimedOutException("Transaction timed out: deadline was ...")).when(writer).write(any());
		assertThrows(RuntimeException.class, () -> handler.apply(page("v2"), Collections.emptyList()));
		assertEquals(2, handler.failuresLogged(), "another error is said");
		assertEquals("TIMEOUT", handler.report().getDetails().get("kind"));

		doReturn(true).when(writer).write(any());
		handler.apply(page("v2"), Collections.emptyList());
		assertFalse(handler.isBehind());
		assertEquals("RECEIVED", handler.state().get("state").toString());
		report = handler.report();
		assertEquals("v2", report.getVersion());
		assertNull(report.getRefusedVersion());
		assertNull(report.getReason());
		assertNull(report.getDetails());

		// A later failure is a new one: said again
		handler.announced("v3");
		doThrow(deadlock(80)).when(writer).write(any());
		assertThrows(RuntimeException.class, () -> handler.apply(page("v3"), Collections.emptyList()));
		assertEquals(3, handler.failuresLogged());
		report = handler.report();
		assertEquals("v2", report.getVersion(), "the list it still has");
		assertEquals("v3", report.getRefusedVersion());
	}

	@Test
	@DisplayName("A refusal of the list after a technical error takes its place: the list's own reason, asked again by the copies down only")
	void refusedAfterAnError() throws Exception {
		handler.announced("v2");
		doThrow(deadlock(61)).when(writer).write(any());
		assertThrows(RuntimeException.class, () -> handler.apply(page("v2"), Collections.emptyList()));
		doThrow(new PaymentMethodListRefused("DUPLICATE", "Twice the payment method TR.", "code", "TR")).when(writer).write(any());
		handler.apply(page("v2"), Collections.emptyList());
		assertEquals("REFUSED", handler.state().get("state").toString());
		assertEquals("DUPLICATE", handler.report().getReason());
		assertFalse(handler.isBehind());
	}

	@Test
	@DisplayName("The kind of a technical error: deadlock, timeout, constraint, another; the text is one short line")
	void kinds() throws Exception {
		assertEquals(ErrorKind.DEADLOCK, PaymentMethodsDownHandler.kind(deadlock(1)));
		assertEquals(ErrorKind.DEADLOCK, PaymentMethodsDownHandler.kind(new IllegalStateException(new SQLException("x", "40001", 1205))));
		assertEquals(ErrorKind.TIMEOUT, PaymentMethodsDownHandler.kind(new TransactionTimedOutException("deadline")));
		assertEquals(ErrorKind.TIMEOUT, PaymentMethodsDownHandler.kind(new IllegalStateException(new SQLException("The query has timed out."))));
		assertEquals(ErrorKind.CONSTRAINT, PaymentMethodsDownHandler.kind(new DataIntegrityViolationException("could not execute",
				new SQLException("Violation of UNIQUE KEY constraint 'ux_payment_method_type'"))));
		assertEquals(ErrorKind.OTHER, PaymentMethodsDownHandler.kind(new IllegalStateException("something else")));

		handler.announced("v2");
		String longText = new String(new char[400]).replace('\0', 'x');
		doThrow(new IllegalStateException("first line\n\tsecond line " + longText)).when(writer).write(any());
		assertThrows(RuntimeException.class, () -> handler.apply(page("v2"), Collections.emptyList()));
		String error = handler.report().getDetails().get("error");
		assertEquals(PaymentMethodsDownHandler.ERROR_TEXT_LENGTH, error.length());
		assertTrue(error.startsWith("IllegalStateException: first line second line x"));
		assertEquals("OTHER", handler.report().getDetails().get("kind"));
	}
}
