package com.digithink.zsretail.core.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 3.13.0: the ID of the physical machine, made of what its hardware says and of nothing else (docs/modules/licensing.md): the UUID of the PC and
 * the serial of its motherboard. Nothing of Windows, no volume serial: a cloned disk carries them to the next PC.
 * <p>
 * A value that proves nothing (empty, a filler of the manufacturer, the same on thousands of PCs) is not used; the serial of the physical disk
 * Windows starts from takes its place. No usable value at all: no ID, never one made of empty values.
 * <p>
 * <b>The rules of this class never change once a licence was given</b>: a filler added to a list, a character kept or dropped, and the ID of the
 * machines concerned is another one: their licence is refused.
 */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class MachineId {

	/** What an ID is made of. The names are written in the ID and shown by the Licence page. */
	public enum Source {
		/** Win32_ComputerSystemProduct.UUID */
		UUID,
		/** Win32_BaseBoard.SerialNumber */
		BOARD,
		/** Win32_DiskDrive.SerialNumber of the disk that holds the system drive. */
		DISK
	}

	/** Written in the ID: another way to make it is another number. */
	private static final String FORMAT = "ZSR2";

	/**
	 * Factory UUIDs seen on many PCs, letters and digits only. One character repeated (all 0, all F) and one byte repeated (FE FE FE...) need
	 * no line.
	 */
	private static final Set<String> FILLER_UUIDS = new HashSet<>(Arrays.asList(
			"03000200040005000006000700080009", // boards whose maker left the BIOS editor's value (Gigabyte and others)
			"00020003000400050006000700080009", // the same, its first bytes read in the other order (MSI)
			"030201000504070608090A0B0C0D0E0F", "000102030405060708090A0B0C0D0E0F", // 00 to 0F, both orders
			"12345678123412341234123456789012", "123456781234567890ABCDDEEFAABBCC",
			"11111111222233334444555555555555", "00112233445566778899AABBCCDDEEFF", // each group one digit, the bytes 00 11 22 ... FF
			"4C4C454400002010802080C04F202020")); // Dell without its service tag

	/** A UUID made of one byte written 16 times (FEFEFEFE-FEFE-...): a memory never written, not a number. */
	private static final String ONE_BYTE_REPEATED = "(..)\\1{15}";

	/** Texts and counts written where a serial should be, letters and digits only. */
	private static final Set<String> FILLER_SERIALS = new HashSet<>(Arrays.asList("TOBEFILLEDBYOEM", "TOBEFILLED", "FILLBYOEM", "DEFAULTSTRING",
			"DEFAULT", "NONE", "NOTAPPLICABLE", "NOTAVAILABLE", "NOTSPECIFIED", "NOTDEFINED", "UNKNOWN", "UNKNOW", "UNDEFINED", "INVALID", "EMPTY", "NULL",
			"SERIAL", "SERIALNUMBER", "SYSTEMSERIALNUMBER", "BASEBOARDSERIALNUMBER", "BOARDSERIALNUMBER", "TYPE2BOARDSERIALNUMBER", "CHASSISSERIALNUMBER",
			"SERNUM0", "OEMSERIAL",
			"0123456789", "1234567890", "123456789", "12345678", "1234567", "123456", "12345", "MB1234567890", "BSN12345678901234567",
			"0123456789ABCDEF", "123456789ABCDEF"));

	/** Fewer characters than this are no serial ("0", "N/A", "OEM", "1.0"). */
	private static final int SHORTEST = 5;

	/** 64 characters, upper case. */
	private final String value;
	/** What it was made of, in the order of {@link Source}. */
	private final List<Source> sources;
	/** The serial of the system disk when it is part of the ID, as compared (letters and digits), else null. */
	private final String diskSerial;

	/** What the PC says of itself without its disk: both values prove something. */
	static boolean needsDisk(Collection<String> uuids, Collection<String> boards) {
		return usable(Source.UUID, uuids) == null || usable(Source.BOARD, boards) == null;
	}

	/** The ID, or null when no value proves anything. {@code disks} is read only when {@link #needsDisk}. */
	static MachineId of(Collection<String> uuids, Collection<String> boards, Collection<String> disks) {
		Map<Source, String> used = new EnumMap<>(Source.class);
		put(used, Source.UUID, uuids);
		put(used, Source.BOARD, boards);
		if (used.size() < 2) {
			put(used, Source.DISK, disks);
		}
		if (used.isEmpty()) {
			return null;
		}
		StringBuilder text = new StringBuilder(FORMAT);
		used.forEach((source, value) -> text.append('|').append(source.name()).append('=').append(value));
		return new MachineId(sha256(text.toString()), Collections.unmodifiableList(new ArrayList<>(used.keySet())), used.get(Source.DISK));
	}

	private static void put(Map<Source, String> used, Source source, Collection<String> values) {
		String value = usable(source, values);
		if (value != null) {
			used.put(source, value);
		}
	}

	/** The value that counts: the first in alphabetical order when there are several (Windows gives them in no fixed order). */
	private static String usable(Source source, Collection<String> values) {
		return values.stream().map(MachineId::plain).filter(v -> proves(source, v)).sorted().findFirst().orElse(null);
	}

	private static boolean proves(Source source, String plain) {
		if (plain.chars().distinct().count() < 2) {
			return false; // empty, all 0, all F, XXXXXXXX
		}
		if (source == Source.UUID) {
			return plain.matches("[0-9A-F]{32}") && !plain.matches(ONE_BYTE_REPEATED) && !FILLER_UUIDS.contains(plain);
		}
		// 0000_0000_0000_0001: what some disks answer for "none"
		return plain.length() >= SHORTEST && plain.replace("0", "").length() >= 3 && !FILLER_SERIALS.contains(plain);
	}

	/** Upper case, letters and digits only: spaces, dashes and points are written differently from one Windows to another. */
	private static String plain(String value) {
		return value == null ? "" : value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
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
