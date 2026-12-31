package com.digithink.zsretail.core.service;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.service.HardwareReader.ReadFailed;

/**
 * 3.13.1: the ID of the machine as it was made until 3.12.0, for the licences of the old format only ({@link LicenseFile#OLD_FORMAT_END}):
 * SHA-256 of {@code MachineGuid|serial of the system volume}. <b>Its rules are those of 3.11.0, letter for letter</b> (the last serial `vol`
 * writes, the reading of Win32_LogicalDisk when it writes none, spaces out, upper case): anything else and the licences in place are refused.
 * To delete with the old format, after its last day.
 * <p>
 * Nothing is read before somebody asks. Once read it is kept: these values do not change under a running Java. <b>A failed read is not a value</b>:
 * a command that does not answer in its time gives no ID, never the one of the next command, and is asked again later.
 */
@Service
public class OldMachineId {

	private static final Logger log = LoggerFactory.getLogger(OldMachineId.class);

	/** Four hex digits, a dash, four hex digits: the same in every language of Windows. */
	private static final Pattern VOLUME_SERIAL = Pattern.compile("\\b([0-9A-Fa-f]{4}-[0-9A-Fa-f]{4})\\b");
	private static final Duration ONE_COMMAND = Duration.ofSeconds(20);
	private static final Duration LONGEST_PAUSE = Duration.ofMinutes(10);

	private volatile String id;
	/** Between a failed read and the next one of the background, twice as long each time. */
	private volatile Duration pause = Duration.ofMinutes(1);
	private volatile long notBefore = System.nanoTime();
	private final AtomicBoolean reading = new AtomicBoolean();
	private volatile boolean toSay;
	private final AtomicBoolean said = new AtomicBoolean();

	/** The ID, or null while it is not known: it is then read in the background. Asked at every request, so it waits for nothing. */
	public String get() {
		if (id == null && System.nanoTime() - notBefore >= 0 && reading.compareAndSet(false, true)) {
			Thread thread = new Thread(() -> {
				try {
					readNow();
				} finally {
					reading.set(false);
				}
			}, "old-machine-id");
			thread.setDaemon(true);
			thread.start();
		}
		return id;
	}

	/** The ID, read now when it is not known: who uploads a licence is waiting for it. Null: Windows did not give it. */
	public synchronized String readNow() {
		if (id == null) {
			try {
				id = compute();
				sayIfAsked();
			} catch (ReadFailed e) {
				log.warn("Old machine ID: not read, tried again later; a licence of the old format in place goes on. {}", e.getMessage());
				notBefore = System.nanoTime() + pause.toNanos();
				Duration twice = pause.multipliedBy(2);
				pause = twice.compareTo(LONGEST_PAUSE) > 0 ? LONGEST_PAUSE : twice;
			}
		}
		return id;
	}

	/** There is no valid licence: the whole ID in the log, once, as soon as it is known. A machine without a hardware ID has no other one to give. */
	public void say() {
		if (!said.get()) {
			toSay = true;
			get();
			sayIfAsked();
		}
	}

	private void sayIfAsked() {
		if (toSay && id != null && said.compareAndSet(false, true)) {
			log.info("No valid licence. Old machine ID, for a licence of the old format (LicenseGenerator --old, until {}): {}", LicenseFile.OLD_FORMAT_END, id);
		}
	}

	private String compute() throws ReadFailed {
		return sha256(normalize(machineGuid()) + "|" + normalize(volumeSerial()));
	}

	private String machineGuid() throws ReadFailed {
		String output = run(StandardCharsets.UTF_8, "reg", "query", "HKLM\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid");
		for (String line : output.split("\\R")) {
			if (line.toLowerCase(Locale.ROOT).contains("machineguid")) {
				String[] parts = line.trim().split("\\s+");
				return parts[parts.length - 1].trim();
			}
		}
		throw new ReadFailed("MachineGuid not found");
	}

	private String volumeSerial() throws ReadFailed {
		String drive = systemDrive();
		String last = null;
		Matcher serial = VOLUME_SERIAL.matcher(run(Charset.defaultCharset(), "cmd", "/c", "vol " + drive));
		while (serial.find()) {
			last = serial.group(1);
		}
		return last != null ? last : volumeSerialFromWmi(drive);
	}

	/** Read as a decimal number, as 3.11.0 did: the licences given to such a machine were made with what comes out. */
	private String volumeSerialFromWmi(String drive) throws ReadFailed {
		String output = run(Charset.defaultCharset(), "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
				"(Get-CimInstance Win32_LogicalDisk -Filter \"DeviceID='" + drive.toUpperCase(Locale.ROOT) + "'\").VolumeSerialNumber");
		try {
			long serial = Long.parseLong(output.replaceAll("\\s+", "")) & 0xFFFFFFFFL;
			return String.format(Locale.ROOT, "%04X-%04X", (serial >> 16) & 0xFFFFL, serial & 0xFFFFL);
		} catch (NumberFormatException e) {
			throw new ReadFailed("the serial of the volume " + drive + " not found");
		}
	}

	private static String systemDrive() {
		String drive = System.getenv("SystemDrive");
		if (drive == null || drive.isBlank()) {
			return "C:";
		}
		drive = drive.trim();
		return drive.endsWith(":") ? drive : drive + ":";
	}

	/** What the command wrote, its errors too. */
	String run(Charset charset, String... command) throws ReadFailed {
		Process process = null;
		try {
			process = new ProcessBuilder(command).redirectErrorStream(true).start();
			process.getOutputStream().close();
			// The answer is a few lines, less than the pipe holds: read once the process has ended
			if (!process.waitFor(ONE_COMMAND.toMillis(), TimeUnit.MILLISECONDS)) {
				throw new ReadFailed(command[0] + ": no answer after " + ONE_COMMAND.getSeconds() + " s");
			}
			return new String(process.getInputStream().readAllBytes(), charset);
		} catch (IOException e) {
			throw new ReadFailed(command[0] + " could not be run: " + e.getMessage());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new ReadFailed("stopped while reading");
		} finally {
			if (process != null) {
				process.destroyForcibly();
			}
		}
	}

	private static String normalize(String text) {
		return text.trim().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
	}

	private static String sha256(String text) {
		try {
			StringBuilder hex = new StringBuilder(64);
			for (byte b : MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))) {
				hex.append(String.format(Locale.ROOT, "%02X", b));
			}
			return hex.toString();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}
}
