package com.digithink.zsretail.core.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.digithink.zsretail.erp.api.ErpConnector;
import com.digithink.zsretail.erp.api.ErpStoreLocationMissingException;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * 3.7.0: an ERP operation stopped by a warning (ErpSyncWarningException, such as the store's location not chosen) is
 * one WARN line of ErpSynchronizationManager without a stack trace; any other failure stays an ERROR line with its
 * stack trace. The exception goes on to the caller unchanged in both cases.
 */
class ErpSyncWarningLogTest {

	private final ErpConnector connector = mock(ErpConnector.class);
	private final ErpSynchronizationManager manager = new ErpSynchronizationManager(connector,
			mock(ErpCommunicationService.class));
	private ListAppender<ILoggingEvent> logs;

	@BeforeEach
	void setUp() {
		logs = new ListAppender<>();
		logs.start();
		logger().addAppender(logs);
	}

	@AfterEach
	void tearDown() {
		logger().detachAppender(logs);
	}

	@Test
	@DisplayName("The store's location not chosen: one WARN line, no stack trace, the same exception thrown")
	void locationMissingIsOneWarnLine() {
		ErpStoreLocationMissingException missing = new ErpStoreLocationMissingException(
				"zen: no transfer read or received: DEFAULT_LOCATION is not configured");
		when(connector.fetchTransfersInTransit()).thenThrow(missing);

		assertSame(missing, assertThrows(ErpStoreLocationMissingException.class, manager::pullTransfersInTransit));

		List<ILoggingEvent> lines = lines();
		assertEquals(1, lines.size(), String.valueOf(lines));
		assertEquals(Level.WARN, lines.get(0).getLevel());
		assertNull(lines.get(0).getThrowableProxy(), "no stack trace");
		assertEquals("ERP pull operation READ_TRANSFERS not done: zen: no transfer read or received:"
				+ " DEFAULT_LOCATION is not configured", lines.get(0).getFormattedMessage());
	}

	@Test
	@DisplayName("Any warning of a push: one WARN line too")
	void aPushWarningIsOneWarnLine() {
		when(connector.receiveTransfer("TR-1", null)).thenThrow(new ErpSyncWarningException("not now"));

		assertThrows(ErpSyncWarningException.class, () -> manager.receiveTransfer("TR-1", null));

		List<ILoggingEvent> lines = lines();
		assertEquals(1, lines.size(), String.valueOf(lines));
		assertEquals(Level.WARN, lines.get(0).getLevel());
		assertNull(lines.get(0).getThrowableProxy());
		assertEquals("ERP push operation RECEIVE_TRANSFER not done: not now", lines.get(0).getFormattedMessage());
	}

	@Test
	@DisplayName("A real failure (the ERP not reached): an ERROR line with its stack trace, as before")
	void aFailureStaysAnError() {
		when(connector.fetchTransfersInTransit()).thenThrow(new IllegalStateException("I/O error on GET: Connect timed out"));

		assertThrows(IllegalStateException.class, manager::pullTransfersInTransit);

		List<ILoggingEvent> lines = lines();
		assertEquals(1, lines.size(), String.valueOf(lines));
		assertEquals(Level.ERROR, lines.get(0).getLevel());
		assertNotNull(lines.get(0).getThrowableProxy(), "the stack trace kept");
		assertEquals("ERP pull operation READ_TRANSFERS failed: I/O error on GET: Connect timed out",
				lines.get(0).getFormattedMessage());
	}

	private List<ILoggingEvent> lines() {
		return logs.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN)).collect(Collectors.toList());
	}

	private static Logger logger() {
		return (Logger) LoggerFactory.getLogger(ErpSynchronizationManager.class);
	}
}
