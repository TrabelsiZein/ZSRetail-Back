package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.controller.LicenseAPI;
import com.digithink.zsretail.core.model.LicenseRecord;
import com.digithink.zsretail.core.model.enumeration.LicenseStatus;
import com.digithink.zsretail.core.repository.LicenseRecordRepository;
import com.digithink.zsretail.core.service.LicenseFile.Refusal;
import com.digithink.zsretail.core.service.LicenseFile.Refused;
import com.digithink.zsretail.core.service.MachineFingerprintService.State;

/** 3.13.1: a licence of the old format, taken until 2027-02-28 on the machine of the old ID, whatever the hardware says. */
class OldLicenseTest {

	private static final String OLD_ID = "0A".repeat(32);
	private static final String OTHER_OLD_ID = "0B".repeat(32);
	private static final LocalDate LAST_DAY = LocalDate.of(2027, 2, 28);
	private static final LocalDate FAR = LocalDate.of(2099, 1, 1);
	private static final MachineId HARDWARE = MachineId.of(List.of("4C4C4544-0051-4810-8032-B4C04F515A33"), List.of("BOARD-1"), List.of());

	private static KeyPair ours;
	private static KeyPair theirs;

	private final List<LicenseRecord> rows = new ArrayList<>();
	private MachineFingerprintService hardware;
	private OldMachineId oldId;
	private LicenseService service;
	private LicenseAPI api;

	@BeforeAll
	static void keys() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		ours = generator.generateKeyPair();
		theirs = generator.generateKeyPair();
	}

	/** ZEN's headoffice server: no hardware ID, an old one. */
	@BeforeEach
	void anInstallation() {
		LicenseRecordRepository repository = mock(LicenseRecordRepository.class);
		when(repository.findByCurrentLicenseTrue()).thenAnswer(i -> rows.stream().filter(LicenseRecord::isCurrentLicense).findFirst());
		when(repository.findAllByOrderByUploadedAtDesc()).thenReturn(rows);
		doAnswer(i -> {
			rows.forEach(r -> r.setCurrentLicense(false));
			return null;
		}).when(repository).clearCurrentLicense();
		when(repository.save(any())).thenAnswer(i -> {
			rows.add(i.getArgument(0));
			return i.getArgument(0);
		});
		hardware = mock(MachineFingerprintService.class);
		hardwareIs(State.NOT_READ, null);
		oldId = mock(OldMachineId.class);
		oldIdIs(OLD_ID);
		service = new LicenseService(repository, hardware, oldId);
		ReflectionTestUtils.setField(service, "publicKey", ours.getPublic());
		api = new LicenseAPI(service, hardware);
		today(LocalDate.of(2026, 12, 31));
	}

	private void hardwareIs(State state, MachineId id) {
		when(hardware.getState()).thenReturn(state);
		when(hardware.readNow()).thenReturn(state);
		when(hardware.getMachine()).thenReturn(id);
		when(hardware.getInstallationId()).thenReturn(id == null ? null : id.getValue());
	}

	private void oldIdIs(String id) {
		when(oldId.get()).thenReturn(id);
		when(oldId.readNow()).thenReturn(id);
	}

	private void today(LocalDate day) {
		ZoneId zone = ZoneId.systemDefault();
		ReflectionTestUtils.setField(service, "clock", Clock.fixed(day.atTime(12, 0).atZone(zone).toInstant(), zone));
	}

	private static String licence(String version, String id, LocalDate expires, KeyPair key) {
		return LicenseServiceTest.signed("{" + version + "\"company\":\"Société Exemple\",\"installationId\":\"" + id
				+ "\",\"issuedAt\":\"2026-04-03\",\"expiresAt\":\"" + expires + "\"}", key.getPrivate());
	}

	private static String old(String id, LocalDate expires) {
		return licence("", id, expires, ours);
	}

	/** As 3.11.0 left it in the database: the columns say what the file says. */
	private void inPlace(String file, LocalDate expires) {
		rows.clear();
		LicenseRecord row = new LicenseRecord();
		row.setRawJson(file);
		row.setInstallationId(OLD_ID);
		row.setExpiresAt(expires);
		row.setCurrentLicense(true);
		rows.add(row);
	}

	private Refusal refused(String file) {
		int before = rows.size();
		Refusal refusal = assertThrows(Refused.class, () -> service.uploadLicense(file)).getRefusal();
		assertEquals(before, rows.size(), "a refused file changes nothing");
		return refusal;
	}

	@Test
	@DisplayName("In place, until 2099: valid, its end is 2027-02-28 for the days left and the page; the last 14 days a warning; the day after, OLD_FORMAT")
	void inPlaceUntilTheLastDay() {
		inPlace(old(OLD_ID, FAR), FAR);
		assertEquals(LicenseStatus.VALID, service.getStatus());
		assertEquals(59, service.getDaysUntilExpiry());
		LicenseAPI.LicenseStatusDTO page = api.getStatus().getBody();
		assertEquals(LAST_DAY, page.getExpiresAt());
		assertEquals(LAST_DAY, page.getHistory().get(0).getExpiresAt());
		assertNull(page.getMachineInstallationId());
		assertEquals("NOT_READ", page.getMachineState());

		today(LocalDate.of(2027, 2, 13));
		assertEquals(LicenseStatus.VALID, service.getStatus());
		today(LocalDate.of(2027, 2, 14));
		assertEquals(LicenseStatus.WARNING, service.getStatus());
		assertEquals(14, service.getDaysUntilExpiry());
		today(LAST_DAY);
		assertEquals(LicenseStatus.WARNING, service.getStatus());
		assertEquals(0, service.getDaysUntilExpiry());
		today(LAST_DAY.plusDays(1)); // the same running application, the file already checked
		assertEquals(LicenseStatus.OLD_FORMAT, service.getStatus());
		assertTrue(service.getStatus().isBlocking());
		assertEquals(-1, service.getDaysUntilExpiry());
	}

	@Test
	@DisplayName("Its own end when it comes first: a warning before, expired after, and OLD_FORMAT once the format is over")
	void itsOwnEnd() {
		LocalDate end = LocalDate.of(2027, 1, 20);
		inPlace(old(OLD_ID, end), end);
		assertEquals(LicenseStatus.VALID, service.getStatus());
		assertEquals(20, service.getDaysUntilExpiry());
		assertEquals(end, api.getStatus().getBody().getExpiresAt());
		today(LocalDate.of(2027, 1, 6));
		assertEquals(LicenseStatus.WARNING, service.getStatus());
		today(LocalDate.of(2027, 1, 21));
		assertEquals(LicenseStatus.EXPIRED, service.getStatus());
		assertEquals(-1, service.getDaysUntilExpiry());
		today(LAST_DAY.plusDays(1));
		assertEquals(LicenseStatus.OLD_FORMAT, service.getStatus());
	}

	@Test
	@DisplayName("In place for another old ID: another machine; the old ID not read: it goes on, until it is read; changed or signed by others: its signature")
	void inPlaceElsewhere() {
		inPlace(old(OTHER_OLD_ID, FAR), FAR);
		assertEquals(LicenseStatus.OTHER_MACHINE, service.getStatus());
		oldIdIs(null);
		assertEquals(LicenseStatus.VALID, service.getStatus(), "not known yet");
		oldIdIs(OLD_ID);
		assertEquals(LicenseStatus.OTHER_MACHINE, service.getStatus());
		inPlace(old(OLD_ID.toLowerCase(), FAR), FAR);
		assertEquals(LicenseStatus.VALID, service.getStatus());
		inPlace(licence("", OLD_ID, FAR, theirs), FAR);
		assertEquals(LicenseStatus.BAD_SIGNATURE, service.getStatus());
		inPlace(old(OTHER_OLD_ID, FAR).replace(OTHER_OLD_ID, OLD_ID), FAR);
		assertEquals(LicenseStatus.BAD_SIGNATURE, service.getStatus());
	}

	@Test
	@DisplayName("Whatever the hardware says, the old licence is valid, and the hardware is never told its ID")
	void hardwareCountsForNothing() {
		inPlace(old(OLD_ID, FAR), FAR);
		for (State state : State.values()) {
			hardwareIs(state, state == State.READ ? HARDWARE : null);
			assertEquals(LicenseStatus.VALID, service.getStatus(), state.name());
			assertEquals(59, service.getDaysUntilExpiry());
			service.uploadLicense(old(OLD_ID, FAR));
			assertEquals(LicenseStatus.VALID, service.getStatus(), state.name());
		}
		verify(hardware, never()).licenceIs(anyString());
		verify(hardware, atLeastOnce()).licenceIs(null);
		verify(hardware, never()).readNow();

		// The hardware ID is not an old one, nor the reverse
		hardwareIs(State.READ, HARDWARE);
		assertEquals(Refusal.LICENSE_OTHER_MACHINE, refused(old(HARDWARE.getValue(), FAR)));
		assertEquals(Refusal.LICENSE_OTHER_MACHINE, refused(licence("\"version\":2,", OLD_ID, FAR, ours)));
	}

	@Test
	@DisplayName("Uploaded with the hardware not read: taken, its end cut; each refusal its reason, the licence in place stays")
	void upload() {
		LicenseRecord taken = service.uploadLicense(old(OLD_ID, FAR));
		assertEquals(LAST_DAY, taken.getExpiresAt());
		assertEquals(LicenseStatus.VALID, service.getStatus());

		assertEquals(Refusal.LICENSE_OTHER_MACHINE, refused(old(OTHER_OLD_ID, FAR)));
		assertEquals(Refusal.LICENSE_BAD_SIGNATURE, refused(licence("", OLD_ID, FAR, theirs)));
		assertEquals(Refusal.LICENSE_BAD_SIGNATURE, refused(old(OLD_ID, FAR).replace("2099", "2098")));
		assertEquals(Refusal.LICENSE_EXPIRED, refused(old(OLD_ID, LocalDate.of(2026, 12, 30))));
		assertEquals(Refusal.LICENSE_FILE_INVALID, refused(old("", FAR)));
		oldIdIs(null);
		assertEquals(Refusal.LICENSE_MACHINE_NOT_READ, refused(old(OLD_ID, FAR)));
		oldIdIs(OLD_ID);
		// The hardware not read: a licence of version 2 is refused as before
		assertEquals(Refusal.LICENSE_MACHINE_NOT_READ, refused(licence("\"version\":2,", HARDWARE.getValue(), FAR, ours)));

		today(LAST_DAY);
		service.uploadLicense(old(OLD_ID, FAR));
		assertEquals(LicenseStatus.WARNING, service.getStatus());
		today(LAST_DAY.plusDays(1));
		assertEquals(Refusal.LICENSE_OLD_FORMAT, refused(old(OLD_ID, FAR)));
	}

	@Test
	@DisplayName("Version 2 in place: the old ID is never asked for, its end is the one of the file, also after 2027-02-28")
	void versionTwo() {
		hardwareIs(State.READ, HARDWARE);
		inPlace(licence("\"version\":2,", HARDWARE.getValue(), FAR, ours), FAR);
		today(LAST_DAY.plusDays(1));
		service.lookAtStart();
		assertEquals(LicenseStatus.VALID, service.getStatus());
		assertEquals(FAR, api.getStatus().getBody().getExpiresAt());
		verify(oldId, never()).get();
		verify(oldId, never()).readNow();
		verify(oldId, never()).say();
		verify(hardware, atLeastOnce()).licenceIs(HARDWARE.getValue());
	}

	@Test
	@DisplayName("No valid licence: the old ID goes in the log, from the start on; not with a valid one, not once the format is over")
	void saidInTheLog() {
		inPlace(old(OLD_ID, FAR), FAR);
		service.lookAtStart();
		verify(oldId, never()).say();
		today(LAST_DAY.plusDays(1));
		service.lookAtStart();
		verify(oldId, never()).say();
		today(LAST_DAY);
		rows.clear();
		service.lookAtStart();
		verify(oldId).say();
	}

	@Test
	@DisplayName("LicenseGenerator --old: the old format, cut to 2027-02-28, taken by the application; without it, version 2")
	void generator(@TempDir Path folder) throws Exception {
		assertEquals(LAST_DAY, LicenseFile.OLD_FORMAT_END);
		assumeFalse(LocalDate.now().isAfter(LAST_DAY), "the generator refuses the old format now");
		Files.write(folder.resolve("private_key.pem"), ("-----BEGIN PRIVATE KEY-----\n"
				+ Base64.getMimeEncoder(64, new byte[] { '\n' }).encodeToString(ours.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n")
						.getBytes(StandardCharsets.US_ASCII));
		assertEquals(0, LicenseServiceTest.generate(folder, "Zen", OLD_ID, "2099-01-01", "--old"));
		assertTrue(LicenseServiceTest.said(folder).contains("cut to that day"));
		String file = read(folder, "license-Zen-0A0A0A0A.json");
		assertFalse(file.contains("version"));
		assertTrue(file.contains("\"expiresAt\":\"2027-02-28\""), file);
		service.uploadLicense(file);
		assertEquals(LicenseStatus.VALID, service.getStatus());

		assertEquals(0, LicenseServiceTest.generate(folder, "Zen", OLD_ID, LAST_DAY.toString(), "--old"));
		assertFalse(LicenseServiceTest.said(folder).contains("cut to that day"));
		assertEquals(0, LicenseServiceTest.generate(folder, "Zen", OLD_ID, "2099-01-01"));
		assertTrue(read(folder, "license-Zen-0A0A0A0A-3.json").contains("\"version\":2,"));
		assertTrue(read(folder, "license-Zen-0A0A0A0A-3.json").contains("\"expiresAt\":\"2099-01-01\""));
	}

	private static String read(Path folder, String name) throws Exception {
		return new String(Files.readAllBytes(folder.resolve(name)), StandardCharsets.UTF_8);
	}
}
