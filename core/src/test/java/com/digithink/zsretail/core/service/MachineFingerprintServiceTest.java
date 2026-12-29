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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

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
		/** Empty: Windows names no physical disk for the system drive. */
		private volatile List<String> disks = List.of("S4EVNX0N812345");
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
			return disks;
		}
	}

	/** A Windows that never answers: each question takes all the time it is given. */
	private static class Mute extends HardwareReader {
		private final List<Duration> given = new CopyOnWriteArrayList<>();

		@Override
		Firmware firmware(Duration timeout) throws ReadFailed {
			given.add(timeout);
			try {
				Thread.sleep(timeout.toMillis());
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			throw new ReadFailed("no answer");
		}
	}

	private static final String[] SILENT = new String[0];
	private static final String[] GOOD = { UUID, BOARD };

	private MachineFingerprintService service;

	/** The minute between two reads of an ID that is not the licence's, here. */
	private static final Duration AGAIN = Duration.ofMillis(40);

	private MachineFingerprintService start(HardwareReader windows) {
		return start(windows, Duration.ofSeconds(60));
	}

	private MachineFingerprintService start(HardwareReader windows, Duration startLimit) {
		service = new MachineFingerprintService(windows, new AtomicReference<>(), Duration.ofMillis(5), startLimit, AGAIN);
		service.init();
		return service;
	}

	private static void waitFor(BooleanSupplier done) throws InterruptedException {
		for (int i = 0; i < 500 && !done.getAsBoolean(); i++) {
			Thread.sleep(10);
		}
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

	@Test
	@DisplayName("A system disk Windows cannot name, said twice: a disk that proves nothing, the one good value alone is the ID; none good: unusable")
	void diskNotFound() {
		Windows windows = new Windows(new String[] { UUID, FILLER });
		windows.disks = List.of();
		start(windows);
		assertEquals(State.READ, service.getState());
		assertEquals(List.of(Source.UUID), service.getMachine().getSources());
		assertNull(service.getMachine().getDiskSerial());
		assertEquals(2, windows.reads, "believed once two reads say the same");
		service.stop();

		Windows nothing = new Windows(new String[] { "", FILLER });
		nothing.disks = List.of();
		assertEquals(State.UNUSABLE, start(nothing).getState());
	}

	@Test
	@DisplayName("The disk found at one read and not at the next: a failed read, not an ID without it")
	void diskFoundOnce() throws Exception {
		Windows windows = new Windows(new String[] { UUID, FILLER }) {
			private int asked;

			@Override
			List<String> systemDisk(Duration timeout) {
				return asked++ % 2 == 0 ? List.of() : List.of("S4EVNX0N812345");
			}
		};
		start(windows);
		assertEquals(State.NOT_READ, service.getState());
		assertNull(service.getInstallationId());
	}

	@Test
	@DisplayName("An ID that is not the licence's (Windows answered badly at the start): read again, the right one comes back, no restart; then no more reads")
	void readAgain() throws Exception {
		Windows windows = new Windows(new String[] { UUID, "" }, new String[] { UUID, "" }, GOOD);
		start(windows);
		assertEquals(Arrays.asList(Source.UUID, Source.DISK), service.getMachine().getSources(), "the bad answer, said twice, was believed");
		assertEquals(2, windows.reads);

		service.licenceIs(EXPECTED);
		waitFor(() -> EXPECTED.equals(service.getInstallationId()));
		assertEquals(EXPECTED, service.getInstallationId());
		assertEquals(State.READ, service.getState());
		int reads = windows.reads;
		service.licenceIs(EXPECTED);
		Thread.sleep(AGAIN.toMillis() * 5);
		assertEquals(reads, windows.reads, "the same as the licence: nothing more to read");
	}

	@Test
	@DisplayName("A really different machine: read again and again, the same other ID, a failed read changes nothing; without a licence, or its own: no read")
	void otherMachine() throws Exception {
		String licence = MachineId.of(List.of(UUID.replace("33", "34")), List.of(BOARD), List.of()).getValue();
		Windows windows = new Windows(GOOD, GOOD, GOOD, SILENT);
		start(windows);
		assertEquals(1, windows.reads);
		service.licenceIs(null);
		service.licenceIs(EXPECTED.toLowerCase());
		Thread.sleep(AGAIN.toMillis() * 4);
		assertEquals(1, windows.reads);

		service.licenceIs(licence);
		service.licenceIs(licence);
		waitFor(() -> windows.reads >= 6);
		assertTrue(windows.reads >= 6, "read every \"minute\" while they differ, Windows silent or not");
		assertEquals(EXPECTED, service.getInstallationId());
		assertEquals(State.READ, service.getState());

		service.licenceIs(EXPECTED); // the licence of this machine was uploaded
		Thread.sleep(AGAIN.toMillis() * 3);
		int reads = windows.reads;
		Thread.sleep(AGAIN.toMillis() * 5);
		assertEquals(reads, windows.reads);
	}

	@Test
	@DisplayName("The start waits for Windows no longer than its limit, whatever each question may take; the read goes on in the background")
	void startLimit() {
		Mute windows = new Mute();
		long before = System.nanoTime();
		start(windows, Duration.ofMillis(400));
		long waited = Duration.ofNanos(System.nanoTime() - before).toMillis();
		assertTrue(waited >= 350 && waited < 3000, "waited " + waited + " ms");
		assertEquals(State.NOT_READ, service.getState());
		assertNull(service.getInstallationId());
		assertTrue(windows.given.get(0).toMillis() <= 400, "a question may take what is left of the start, not its own 20 s: " + windows.given);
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
