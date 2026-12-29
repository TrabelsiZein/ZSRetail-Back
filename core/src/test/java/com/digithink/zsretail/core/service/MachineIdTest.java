package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.digithink.zsretail.core.service.MachineId.Source;

/** 3.13.0: the ID of a machine is its hardware's, and a value that proves nothing is never in it. */
class MachineIdTest {

	private static final String UUID = "4C4C4544-0051-4810-8032-B4C04F515A33";
	private static final String BOARD = "/1VQ2QZ3/CNFCW0019B00A1/";
	private static final String DISK = "E823_8FA6_BF53_0001_001B_448B_4A1C_77D2.";

	private static MachineId id(String uuid, String board, String disk) {
		return MachineId.of(Collections.singletonList(uuid), Collections.singletonList(board), Collections.singletonList(disk));
	}

	@Test
	@DisplayName("The ID of known values, written here: it may never change, every licence given would be refused")
	void neverChanges() {
		assertEquals("ZSR2|UUID=4C4C4544005148108032B4C04F515A33|BOARD=1VQ2QZ3CNFCW0019B00A1", "ZSR2|UUID=" + plain(UUID) + "|BOARD=" + plain(BOARD));
		assertEquals(EXPECTED_BOTH, id(UUID, BOARD, DISK).getValue());
		assertEquals(EXPECTED_DISK, id(UUID, "Default string", DISK).getValue());
	}

	// printf 'ZSR2|UUID=...|BOARD=...' | sha256sum, in upper case
	private static final String EXPECTED_BOTH = "E744FF3ADD4E41A4036B863A4BA9697C0AD52574AF9214BB7D381349A7554599";
	private static final String EXPECTED_DISK = "4878450B6C0977935C6D8DEE87E2DDAADE3867B72CF7BDBFACC5395CF91C3FD9";

	private static String plain(String value) {
		return value.replaceAll("[^A-Za-z0-9]", "");
	}

	@Test
	@DisplayName("UUID and motherboard: the disk is not in the ID, another disk keeps it; case, spaces and dashes count for nothing")
	void uuidAndBoard() {
		MachineId machine = id(UUID, BOARD, DISK);
		assertEquals(Arrays.asList(Source.UUID, Source.BOARD), machine.getSources());
		assertNull(machine.getDiskSerial());
		assertEquals(machine.getValue(), id(UUID, BOARD, "ANOTHER-DISK-1").getValue());
		assertEquals(machine.getValue(), id(UUID.toLowerCase().replace("-", ""), " " + BOARD + " ", DISK).getValue());
		assertNotEquals(machine.getValue(), id(UUID.replace("33", "34"), BOARD, DISK).getValue());
		assertNotEquals(machine.getValue(), id(UUID, BOARD + "2", DISK).getValue());
		assertFalse(MachineId.needsDisk(List.of(UUID), List.of(BOARD)));
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " ", "00000000-0000-0000-0000-000000000000", "FFFFFFFF-FFFF-FFFF-FFFF-FFFFFFFFFFFF", "ffffffff-ffff-ffff-ffff-ffffffffffff",
			"03000200-0400-0500-0006-000700080009", "00020003-0004-0005-0006-000700080009", "03020100-0504-0706-0809-0A0B0C0D0E0F",
			"00010203-0405-0607-0809-0a0b0c0d0e0f", "12345678-1234-1234-1234-123456789012", "12345678-1234-5678-90AB-CDDEEFAABBCC",
			"4C4C4544-0000-2010-8020-80C04F202020", "To be filled by O.E.M.", "Not Settable", "11111111-2222-3333-4444-555555555555",
			"00112233-4455-6677-8899-AABBCCDDEEFF", "00112233-4455-6677-8899-aabbccddeeff", "FEFEFEFE-FEFE-FEFE-FEFE-FEFEFEFEFEFE",
			"fefefefe-fefe-fefe-fefe-fefefefefefe", "A5A5A5A5-A5A5-A5A5-A5A5-A5A5A5A5A5A5" })
	@DisplayName("A UUID that proves nothing: the disk takes its place")
	void uselessUuid(String uuid) {
		MachineId machine = id(uuid, BOARD, DISK);
		assertEquals(Arrays.asList(Source.BOARD, Source.DISK), machine.getSources());
		assertEquals(plain(DISK), machine.getDiskSerial());
		assertTrue(MachineId.needsDisk(Collections.singletonList(uuid), List.of(BOARD)));
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", "   ", "0", "00000000", "FFFFFFFF", "xxxxxxxxxx", ".........", "To be filled by O.E.M.", "To Be Filled By O.E.M", "TobefilledbyO.E.M.",
			"Default string", "Defaultstring", "None", "N/A", "Not Applicable", "Not Specified", "Base Board Serial Number", "System Serial Number", "123456789",
			"OEM", "00000001", "BSN12345678901234567", "Type2 - Board Serial Number", "Unknow", "UNKNOW", "Unknown" })
	@DisplayName("A motherboard serial that proves nothing: the disk takes its place")
	void uselessBoard(String board) {
		assertEquals(Arrays.asList(Source.UUID, Source.DISK), id(UUID, board, DISK).getSources());
	}

	@Test
	@DisplayName("A real number that looks like a filler is still one: FE repeated but for its last byte, a serial that only starts with \"Unknow\"")
	void nearFillers() {
		assertEquals(Arrays.asList(Source.UUID, Source.BOARD), id("FEFEFEFE-FEFE-FEFE-FEFE-FEFEFEFEFE01", BOARD, DISK).getSources());
		assertEquals(Arrays.asList(Source.UUID, Source.BOARD), id("11111111-2222-3333-4444-555555555556", BOARD, DISK).getSources());
		assertEquals(Arrays.asList(Source.UUID, Source.BOARD), id(UUID, "UNKNOW7731", DISK).getSources());
	}

	@Test
	@DisplayName("The disk proves nothing either: the one good value alone; none at all: no ID, never one made of empty values")
	void noDisk() {
		assertEquals(List.of(Source.UUID), id(UUID, "Default string", "0000_0000_0000_0001.").getSources());
		assertEquals(List.of(Source.UUID), MachineId.of(List.of(UUID), List.of(), List.of()).getSources()); // a virtual machine without a board
		assertNull(id("", "Default string", "0000_0000_0000_0000."));
		assertNull(id(null, null, null));
		assertNull(MachineId.of(List.of(), List.of(), List.of()));
	}

	@Test
	@DisplayName("Two PCs cloned from one disk image, without a usable motherboard serial, are two machines")
	void sameFillers() {
		assertNotEquals(id("03000200-0400-0500-0006-000700080009", "Default string", DISK).getValue(),
				id("03000200-0400-0500-0006-000700080009", "Default string", "S4EVNX0N812345").getValue());
		// The same text at another place is another machine
		assertNotEquals(id("", BOARD, "").getValue(), id("", "", BOARD).getValue());
	}

	@Test
	@DisplayName("Several boards or disks: the same one whatever the order Windows gives them in; a filler among them is not taken")
	void anyOrder() {
		assertEquals(MachineId.of(List.of(UUID), List.of("BOARD-2", "None", "BOARD-1"), List.of()).getValue(),
				MachineId.of(List.of(UUID), List.of("BOARD-1", "BOARD-2"), List.of()).getValue());
	}
}
