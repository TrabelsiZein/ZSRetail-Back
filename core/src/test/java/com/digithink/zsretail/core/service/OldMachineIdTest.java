package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.Charset;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.service.HardwareReader.ReadFailed;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** 3.13.1: the ID of before, as 3.11.0 made it; a failed read is never another ID. */
class OldMachineIdTest {

	private static final String REG = "\r\nHKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Cryptography\r\n    MachineGuid    REG_SZ    6f1c2d3e-aaaa-4bbb-8ccc-0123456789ab\r\n\r\n";
	/** The name of the volume looks like a serial: the last one counts. */
	private static final String VOL = " Le volume dans le lecteur C s'appelle 1111-2222\r\n Le numéro de série du volume est a1b2-c3d4\r\n";
	/** SHA-256 of 6F1C2D3E-AAAA-4BBB-8CCC-0123456789AB|A1B2-C3D4, computed outside Java. */
	private static final String EXPECTED = "C6AE65F719CB767DDCB459ABBF96192F1EAA6C2C32D1867A3CD4AB5CA1BA9A0B";
	/** The same GUID with |00BC-614E: 12345678 read as a decimal number. */
	private static final String FROM_WMI = "F0200EB8BAB1B35387ACEE9B7CF263C04E0450853FBEEB1296908418388504C9";

	/** A Windows that answers what it is told to; null: no answer in its time. */
	private static class Windows extends OldMachineId {
		private volatile String reg = REG;
		private volatile String vol = VOL;
		private volatile String wmi = "";
		private final List<String> asked = new CopyOnWriteArrayList<>();

		@Override
		String run(Charset charset, String... command) throws ReadFailed {
			asked.add(command[0]);
			String answer = command[0].equals("reg") ? reg : command[0].equals("cmd") ? vol : wmi;
			if (answer == null) {
				throw new ReadFailed("no answer");
			}
			return answer;
		}
	}

	private final Windows windows = new Windows();
	private final ListAppender<ILoggingEvent> lines = new ListAppender<>();

	@BeforeEach
	void listen() {
		lines.start();
		((Logger) LoggerFactory.getLogger(OldMachineId.class)).addAppender(lines);
	}

	@AfterEach
	void stopListening() {
		((Logger) LoggerFactory.getLogger(OldMachineId.class)).detachAppender(lines);
	}

	private List<String> info() {
		return List.copyOf(lines.list).stream().filter(e -> e.getLevel() == Level.INFO).map(ILoggingEvent::getFormattedMessage).collect(Collectors.toList());
	}

	private String wait(OldMachineId id) throws InterruptedException {
		for (int i = 0; i < 500 && id.get() == null; i++) {
			Thread.sleep(10);
		}
		return id.get();
	}

	@Test
	@DisplayName("The value of 3.11.0, read once, nothing read before it is asked for")
	void value() {
		assertTrue(windows.asked.isEmpty());
		assertEquals(EXPECTED, windows.readNow());
		windows.reg = null;
		windows.vol = null;
		assertEquals(EXPECTED, windows.readNow());
		assertEquals(EXPECTED, windows.get());
		assertEquals(List.of("reg", "cmd"), windows.asked);
	}

	@Test
	@DisplayName("`vol` answers without a serial: Win32_LogicalDisk, as 3.11.0 read it; it gives nothing usable either: no ID")
	void fallback() {
		windows.vol = "Accès refusé.\r\n";
		windows.wmi = "12345678\r\n";
		assertEquals(FROM_WMI, windows.readNow());

		Windows none = new Windows();
		none.vol = "";
		for (String answer : new String[] { "", "A1B2C3D4", "Get-CimInstance : Access denied" }) {
			none.wmi = answer;
			assertNull(none.readNow(), answer);
		}
	}

	@Test
	@DisplayName("A command that does not answer: no ID, never the one of the next command; read later, the right one")
	void failedRead() {
		windows.vol = null;
		windows.wmi = "12345678";
		assertNull(windows.readNow());
		assertEquals(List.of("reg", "cmd"), windows.asked, "the other way is for an answer without a serial only");
		windows.vol = VOL;
		windows.reg = "ERROR: Access is denied.";
		assertNull(windows.readNow());
		windows.reg = REG;
		assertEquals(EXPECTED, windows.readNow());
	}

	@Test
	@DisplayName("Asked at every request: it waits for nothing, one read at a time, after a failure none before the pause")
	void background() throws Exception {
		windows.reg = null;
		assertNull(windows.get());
		for (int i = 0; i < 500 && List.copyOf(lines.list).isEmpty(); i++) {
			Thread.sleep(10);
		}
		Thread.sleep(50);
		for (int i = 0; i < 20; i++) {
			assertNull(windows.get());
		}
		Thread.sleep(50);
		assertEquals(1, windows.asked.size());
		assertEquals(Duration.ofMinutes(2), ReflectionTestUtils.getField(windows, "pause"));
		windows.reg = REG;
		ReflectionTestUtils.setField(windows, "notBefore", System.nanoTime());
		assertEquals(EXPECTED, wait(windows));
	}

	@Test
	@DisplayName("Without a valid licence: one INFO line with the whole ID, whatever the number of requests; none otherwise")
	void said() throws Exception {
		assertEquals(EXPECTED, windows.readNow());
		assertTrue(info().isEmpty());
		windows.say();
		windows.say();
		assertEquals(1, info().size());
		assertTrue(info().get(0).contains(EXPECTED) && info().get(0).contains("2027-02-28"), info().get(0));

		// Asked before it is known: said by the read that finds it
		lines.list.clear();
		Windows later = new Windows();
		later.say();
		assertEquals(EXPECTED, wait(later));
		for (int i = 0; i < 500 && info().isEmpty(); i++) {
			Thread.sleep(10);
		}
		later.say();
		assertEquals(1, info().size());
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	@DisplayName("The real reading of this PC: an ID, twice the same")
	void thisPc() {
		String id = new OldMachineId().readNow();
		assertTrue(id != null && id.matches("[0-9A-F]{64}"));
		assertEquals(id, new OldMachineId().readNow());
	}
}
