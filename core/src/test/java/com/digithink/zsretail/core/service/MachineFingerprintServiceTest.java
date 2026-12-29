package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.digithink.zsretail.core.service.HardwareReader.ReadFailed;
import com.digithink.zsretail.core.service.MachineFingerprintService.State;
import com.digithink.zsretail.core.service.MachineId.Source;

/** 3.13.0: a failed read is tried again and never makes another ID; the real reading of this PC. */
class MachineFingerprintServiceTest {

	private static final String UUID = "4C4C4544-0051-4810-8032-B4C04F515A33";
	private static final String BOARD = "1VQ2QZ3CNFCW0019B00A1";
	private static final String FILLER = "Default string";
	private static final String EXPECTED = MachineId.of(List.of(UUID), List.of(BOARD), List.of()).getValue();

	/** A Windows that answers what it is told to, in order; the last answer again and again. Null: it does not answer. */
	private static class Windows extends HardwareReader {
		private final Deque<String[]> answers = new ArrayDeque<>();
		private volatile boolean diskAnswers = true;
		private volatile int reads;

		Windows(String[]... answers) {
			this.answers.addAll(Arrays.asList(answers.length == 0 ? new String[][] { SILENT } : answers));
		}

		@Override
		synchronized Firmware firmware(Duration timeout) throws ReadFailed {
			reads++;
			String[] answer = answers.size() > 1 ? answers.poll() : answers.peek();
			if (answer == SILENT) {
				throw new ReadFailed("no answer");
			}
			return new Firmware(Arrays.asList(answer[0]), Arrays.asList(answer[1]));
		}

		@Override
		List<String> systemDisk(Duration timeout) throws ReadFailed {
			if (!diskAnswers) {
				throw new ReadFailed("no answer for the disk");
			}
			return List.of("S4EVNX0N812345");
		}
	}

	private static final String[] SILENT = new String[0];
	private static final String[] GOOD = { UUID, BOARD };

	private MachineFingerprintService service;

	private MachineFingerprintService start(HardwareReader windows) {
		service = new MachineFingerprintService(windows, new AtomicReference<>(), Duration.ofMillis(5));
		service.init();
		return service;
	}

	@AfterEach
	void stop() {
		if (service != null) {
			service.stop();
		}
	}

	private void waitForTheId() throws InterruptedException {
		for (int i = 0; i < 500 && service.getInstallationId() == null; i++) {
			Thread.sleep(10);
		}
	}

	@Test
	@DisplayName("Both values good: read once, the ID is there when the start goes on")
	void good() {
		Windows windows = new Windows(GOOD);
		windows.diskAnswers = false; // not asked for
		start(windows);
		assertEquals(State.READ, service.getState());
		assertEquals(EXPECTED, service.getInstallationId());
		assertEquals(1, windows.reads);
	}

	@Test
	@DisplayName("Windows starting: no answer, tried again during the start, the same ID as on any other day")
	void slowStart() {
		assertEquals(EXPECTED, start(new Windows(SILENT, SILENT, GOOD)).getInstallationId());
	}

	@Test
	@DisplayName("No answer during the whole start: it goes on without an ID, which comes later in the background, the same")
	void later() throws Exception {
		start(new Windows(SILENT, SILENT, SILENT, SILENT, SILENT, GOOD));
		waitForTheId();
		assertEquals(EXPECTED, service.getInstallationId());
		assertEquals(State.READ, service.getState());
	}

	@Test
	@DisplayName("Never an answer: no ID and no other one; the state says that nothing was read, not that the PC is unusable")
	void never() {
		start(new Windows());
		assertNull(service.getInstallationId());
		assertNull(service.getMachine());
		assertEquals(State.NOT_READ, service.getState());
		assertEquals(State.NOT_READ, service.readNow());
	}

	@Test
	@DisplayName("Empty values said once by a Windows still starting are not believed: the ID stays the one of the hardware")
	void emptyOnce() {
		assertEquals(EXPECTED, start(new Windows(new String[] { "", "" }, GOOD)).getInstallationId());
		service.stop();
		assertEquals(EXPECTED, start(new Windows(new String[] { UUID, "" }, SILENT, GOOD)).getInstallationId());
	}

	@Test
	@DisplayName("A filler said twice: the disk takes its place; the disk not answering is a failed read, not an ID without it")
	void filler() throws Exception {
		Windows windows = new Windows(new String[] { UUID, FILLER });
		windows.diskAnswers = false;
		start(windows);
		assertEquals(State.NOT_READ, service.getState());
		assertNull(service.getInstallationId());
		windows.diskAnswers = true;
		waitForTheId();
		assertEquals(Arrays.asList(Source.UUID, Source.DISK), service.getMachine().getSources());
		assertEquals("S4EVNX0N812345", service.getMachine().getDiskSerial());
	}

	@Test
	@DisplayName("Nothing usable, said twice: unusable, no ID")
	void unusable() {
		start(new Windows(new String[] { "", FILLER }) {
			@Override
			List<String> systemDisk(Duration timeout) {
				return List.of("0000_0000_0000_0000.");
			}
		});
		assertEquals(State.UNUSABLE, service.getState());
		assertNull(service.getInstallationId());
	}

	// ─── The real reading ───

	@Test
	@EnabledOnOs(OS.WINDOWS)
	@DisplayName("This PC: the ID is read, twice the same; its system disk answers")
	void thisPc() throws Exception {
		HardwareReader windows = new HardwareReader();
		MachineId first = start(windows).getMachine();
		assertNotNull(first, "the hardware of this PC was not read: " + service.getState());
		service.stop();
		assertEquals(first.getValue(), start(new HardwareReader()).getInstallationId());
		assertTrue(first.getValue().matches("[0-9A-F]{64}"));
		assertEquals(1, windows.systemDisk(Duration.ofSeconds(60)).stream().filter(s -> !s.isBlank()).count());
		System.out.println("Machine ID of this PC: " + first.getValue().substring(0, 8) + "..., made of " + first.getSources());
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	@DisplayName("A class that does not exist, an error, an answer cut before its end, a timeout: each a failed read, never a value")
	void failedReads() {
		HardwareReader windows = new HardwareReader();
		Duration time = Duration.ofSeconds(60);
		assertThrows(ReadFailed.class, () -> windows.run("Get-CimInstance Win32_NoSuchClass; ", time));
		assertThrows(ReadFailed.class, () -> windows.run("'UUID=half'; throw 'broken'; ", time));
		assertThrows(ReadFailed.class, () -> windows.run("'UUID=half'; exit 0; ", time));
		long before = System.nanoTime();
		assertThrows(ReadFailed.class, () -> windows.run("Start-Sleep 30; ", Duration.ofSeconds(1)));
		assertTrue(Duration.ofNanos(System.nanoTime() - before).getSeconds() < 15);
	}
}
