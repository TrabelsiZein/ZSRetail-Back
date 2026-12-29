package com.digithink.zsretail.core.service;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 3.13.0: what Windows says of the hardware (WMI, root\cimv2), read by a short PowerShell. An ordinary account may read these classes, the one of
 * the Tomcat service too (LocalService): nothing here needs an administrator.
 * <p>
 * An answer is whole or it is no answer: a timeout, an error, an answer cut before its end is a {@link ReadFailed}, never a value.
 */
class HardwareReader {

	/** Windows could not be asked, or did not answer: nothing is known of the machine. Never the same as an empty value. */
	static class ReadFailed extends Exception {
		private static final long serialVersionUID = 1L;

		ReadFailed(String message) {
			super(message);
		}
	}

	/** What the firmware says: the UUIDs (one) and the motherboard serials (none on some virtual machines). */
	static class Firmware {
		final List<String> uuids;
		final List<String> boards;

		Firmware(List<String> uuids, List<String> boards) {
			this.uuids = uuids;
			this.boards = boards;
		}
	}

	private static final String END = "END";

	/** No double quote in these scripts: they are one argument of the command line. Visible ASCII only is kept: no code page counts. */
	private static final String SAY = "function Say($n,$v){ $n + '=' + (([string]$v) -replace '[^\\x21-\\x7E]','') }; ";

	static final String FIRMWARE = SAY + "$p=@(Get-CimInstance Win32_ComputerSystemProduct -OperationTimeoutSec 60); "
			+ "if ($p.Count -eq 0) { throw 'Win32_ComputerSystemProduct is empty' }; " + "$b=@(Get-CimInstance Win32_BaseBoard -OperationTimeoutSec 60); "
			+ "$p | ForEach-Object { Say 'UUID' $_.UUID }; $b | ForEach-Object { Say 'BOARD' $_.SerialNumber }; ";

	/**
	 * The physical disk that holds the drive Windows starts from; the others (data, USB) are never read. Windows names none for some system
	 * drives (a mirror or a dynamic disk of Windows, a storage space): that is an answer, with no line, not an error. Such a disk proves
	 * nothing, as one without a serial: the ID is made of the one good value of the firmware ({@link MachineId}), believed as every value
	 * that is missing, once two reads in a row say the same.
	 */
	static final String DISK = SAY + "$c=Get-CimInstance Win32_LogicalDisk -OperationTimeoutSec 60 -Filter ('DeviceID=''' + $env:SystemDrive + ''''); "
			+ "$d=@($c | Get-CimAssociatedInstance -ResultClassName Win32_DiskPartition | Get-CimAssociatedInstance -ResultClassName Win32_DiskDrive); "
			+ "$d | ForEach-Object { Say 'DISK' $_.SerialNumber }; ";

	Firmware firmware(Duration timeout) throws ReadFailed {
		List<String> lines = run(FIRMWARE, timeout);
		return new Firmware(values(lines, "UUID="), values(lines, "BOARD="));
	}

	/** The serials of the system disk; empty when Windows names no physical disk for the system drive. */
	List<String> systemDisk(Duration timeout) throws ReadFailed {
		return values(run(DISK, timeout), "DISK=");
	}

	private static List<String> values(List<String> lines, String prefix) {
		List<String> values = new ArrayList<>();
		for (String line : lines) {
			if (line.startsWith(prefix)) {
				values.add(line.substring(prefix.length()));
			}
		}
		return values;
	}

	/** The lines the script wrote before its END. */
	List<String> run(String script, Duration timeout) throws ReadFailed {
		ProcessBuilder builder = new ProcessBuilder(powershell(), "-NoProfile", "-NonInteractive", "-Command",
				"$ErrorActionPreference='Stop'; $ProgressPreference='SilentlyContinue'; try { " + script + "'" + END + "' } catch { 'ERROR=' + $_.Exception.Message; exit 1 }");
		// Started from a PowerShell 7 window, Java hands its module path down and Windows PowerShell no longer finds its own modules
		builder.environment().remove("PSModulePath");
		builder.redirectError(ProcessBuilder.Redirect.DISCARD);
		Process process = null;
		try {
			process = builder.start();
			process.getOutputStream().close();
			// The answer is a few lines, less than the pipe holds: read once the process has ended
			if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
				throw new ReadFailed("no answer from Windows after " + timeout.getSeconds() + " s");
			}
			List<String> lines = new ArrayList<>();
			for (String line : new String(process.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).split("\\R")) {
				if (!line.isBlank()) {
					lines.add(line.trim());
				}
			}
			if (process.exitValue() != 0 || lines.isEmpty() || !END.equals(lines.get(lines.size() - 1))) {
				String error = lines.stream().filter(l -> l.startsWith("ERROR=")).findFirst().orElse("exit code " + process.exitValue());
				throw new ReadFailed("Windows did not give the hardware values: " + error);
			}
			return lines;
		} catch (IOException e) {
			throw new ReadFailed("PowerShell could not be started: " + e.getMessage());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new ReadFailed("stopped while reading");
		} finally {
			if (process != null) {
				process.destroyForcibly();
			}
		}
	}

	/** Its whole path: the PATH of a service is not the one of a user. */
	private static String powershell() {
		String windows = System.getenv("SystemRoot");
		File file = new File((windows == null ? "C:\\Windows" : windows) + "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe");
		return file.exists() ? file.getPath() : "powershell.exe";
	}
}
