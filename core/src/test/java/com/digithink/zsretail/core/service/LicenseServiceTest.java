package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.controller.LicenseAPI;
import com.digithink.zsretail.core.model.LicenseRecord;
import com.digithink.zsretail.core.model.enumeration.LicenseStatus;
import com.digithink.zsretail.core.repository.LicenseRecordRepository;
import com.digithink.zsretail.core.security.LicenseFilter;
import com.digithink.zsretail.core.service.LicenseFile.Refusal;
import com.digithink.zsretail.core.service.LicenseFile.Refused;
import com.digithink.zsretail.core.service.MachineFingerprintService.State;

/** 3.13.0: a licence works on one machine, each refusal says its reason, a machine not read yet stops nobody. Keys of the test's own. */
class LicenseServiceTest {

	private static final MachineId HERE = MachineId.of(List.of("4C4C4544-0051-4810-8032-B4C04F515A33"), List.of("None"), List.of("S4EVNX0N812345"));
	private static final String ELSEWHERE = MachineId.of(List.of("4C4C4544-0051-4810-8032-B4C04F515A34"), List.of("BOARD-1"), List.of()).getValue();

	private static KeyPair ours;
	private static KeyPair theirs;

	private final List<LicenseRecord> rows = new ArrayList<>();
	private MachineFingerprintService machine;
	private LicenseService service;
	private LicenseAPI api;

	@BeforeAll
	static void keys() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		ours = generator.generateKeyPair();
		theirs = generator.generateKeyPair();
	}

	@BeforeEach
	void anInstallation() {
		SecurityContextHolder.clearContext();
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
		machine = mock(MachineFingerprintService.class);
		machineIs(State.READ, HERE);
		service = new LicenseService(repository, machine);
		ReflectionTestUtils.setField(service, "publicKey", ours.getPublic());
		api = new LicenseAPI(service, machine);
	}

	private void machineIs(State state, MachineId id) {
		when(machine.getState()).thenReturn(state);
		when(machine.readNow()).thenReturn(state);
		when(machine.getMachine()).thenReturn(id);
		when(machine.getInstallationId()).thenReturn(id == null ? null : id.getValue());
	}

	private static String signed(String data, PrivateKey key) {
		try {
			Signature signature = Signature.getInstance("SHA256withRSA");
			signature.initSign(key);
			signature.update(data.getBytes(StandardCharsets.UTF_8));
			return "{\n  \"data\": " + data + ",\n  \"signature\": \"" + Base64.getEncoder().encodeToString(signature.sign()) + "\"\n}";
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private static String data(String version, String id, LocalDate expires) {
		return "{" + version + "\"company\":\"Société \\\"Éxemple\\\"\",\"installationId\":\"" + id + "\",\"issuedAt\":\"2026-12-29\",\"expiresAt\":\"" + expires + "\"}";
	}

	private static String licence(String id, int days) {
		return signed(data("\"version\":2,", id, LocalDate.now().plusDays(days)), ours.getPrivate());
	}

	private Refusal refused(String file) {
		int before = rows.size();
		Refusal refusal = assertThrows(Refused.class, () -> service.uploadLicense(file)).getRefusal();
		assertEquals(before, rows.size(), "a refused file changes nothing");
		return refusal;
	}

	/** As a database holds it, whatever this version thinks of it. */
	private void stored(String file) {
		rows.clear();
		LicenseRecord row = new LicenseRecord();
		row.setRawJson(file);
		row.setInstallationId(HERE.getValue());
		row.setExpiresAt(LocalDate.now().plusYears(9));
		row.setCurrentLicense(true);
		rows.add(row);
	}

	@Test
	@DisplayName("The licence of this machine: taken, valid, a warning in its last 14 days, expired the day after its end")
	void valid() {
		assertEquals(LicenseStatus.MISSING, service.getStatus());
		assertEquals("Société \"Éxemple\"", service.uploadLicense(licence(HERE.getValue(), 300)).getCompanyName());
		assertEquals(LicenseStatus.VALID, service.getStatus());
		assertEquals(300, service.getDaysUntilExpiry());
		service.uploadLicense(licence(HERE.getValue().toLowerCase(), 14));
		assertEquals(LicenseStatus.WARNING, service.getStatus());
		service.uploadLicense(licence(HERE.getValue(), 0));
		assertEquals(LicenseStatus.WARNING, service.getStatus());
		assertEquals(3, rows.size());
		stored(licence(HERE.getValue(), -3));
		assertEquals(LicenseStatus.EXPIRED, service.getStatus());
		assertEquals(-3, service.getDaysUntilExpiry());
	}

	@Test
	@DisplayName("Refused at the upload, each for its own reason, the good licence stays")
	void refusals() {
		service.uploadLicense(licence(HERE.getValue(), 300));
		assertEquals(Refusal.LICENSE_OTHER_MACHINE, refused(licence(ELSEWHERE, 300)));
		assertEquals(Refusal.LICENSE_EXPIRED, refused(licence(HERE.getValue(), -1)));
		assertEquals(Refusal.LICENSE_OLD_FORMAT, refused(signed(data("", HERE.getValue(), LocalDate.now().plusDays(300)), ours.getPrivate())));
		assertEquals(Refusal.LICENSE_BAD_SIGNATURE, refused(signed(data("\"version\":2,", HERE.getValue(), LocalDate.now().plusDays(300)), theirs.getPrivate())));
		// Each field is signed, the version too
		String good = licence(HERE.getValue(), 300);
		String expires = LocalDate.now().plusDays(300).toString();
		for (String[] change : new String[][] { { "Société", "Autre" }, { HERE.getValue(), ELSEWHERE }, { "2026-12-29", "2026-12-28" }, { expires, "2099-01-01" },
				{ "\"version\":2,", "" }, { "\"version\":2", "\"version\":3" } }) {
			assertTrue(good.contains(change[0]));
			assertEquals(Refusal.LICENSE_BAD_SIGNATURE, refused(good.replace(change[0], change[1])), change[0]);
		}
		assertEquals(Refusal.LICENSE_BAD_SIGNATURE, refused("{\"data\":{\"version\":2},\"signature\":\"not base 64 !\"}"));
		for (String file : Arrays.asList("", "null", "not json", "[]", "{}", "{\"data\":{}}", "{\"data\":\"x\",\"signature\":\"eA==\"}",
				signed(data("\"version\":3,", HERE.getValue(), LocalDate.now().plusDays(300)), ours.getPrivate()),
				signed("{\"version\":2,\"company\":\"A\",\"installationId\":\"" + HERE.getValue() + "\"}", ours.getPrivate()))) {
			assertEquals(Refusal.LICENSE_FILE_INVALID, refused(file), file);
		}
		assertEquals(LicenseStatus.VALID, service.getStatus());
		assertEquals(300, service.getDaysUntilExpiry());
	}

	@Test
	@DisplayName("The stored licence: its signed file counts, not the columns; an old one after the upgrade says that a new one is needed")
	void storedLicence() {
		stored(signed(data("", HERE.getValue(), LocalDate.now().plusDays(300)), ours.getPrivate()));
		assertEquals(LicenseStatus.OLD_FORMAT, service.getStatus());
		assertEquals(-1, service.getDaysUntilExpiry());
		stored(licence(ELSEWHERE, 300)); // a database copied from another PC, its columns changed by hand
		assertEquals(LicenseStatus.OTHER_MACHINE, service.getStatus());
		stored(licence(ELSEWHERE, 300).replace(ELSEWHERE, HERE.getValue()));
		assertEquals(LicenseStatus.BAD_SIGNATURE, service.getStatus());
		stored(null);
		assertEquals(LicenseStatus.BAD_SIGNATURE, service.getStatus());
	}

	@Test
	@DisplayName("Windows does not answer: a valid licence goes on, an expired one does not; an upload is asked to wait. Read again: the verdict")
	void machineNotRead() {
		machineIs(State.NOT_READ, null);
		stored(licence(HERE.getValue(), 300));
		assertEquals(LicenseStatus.VALID, service.getStatus());
		assertEquals(300, service.getDaysUntilExpiry());
		assertEquals(Refusal.LICENSE_MACHINE_NOT_READ, refused(licence(HERE.getValue(), 300)));
		stored(licence(HERE.getValue(), -1));
		assertEquals(LicenseStatus.EXPIRED, service.getStatus());
		stored(licence(ELSEWHERE, 300));
		assertEquals(LicenseStatus.VALID, service.getStatus(), "not known yet");
		machineIs(State.READ, HERE);
		assertEquals(LicenseStatus.OTHER_MACHINE, service.getStatus());
		machineIs(State.UNUSABLE, null);
		assertEquals(LicenseStatus.MACHINE_UNUSABLE, service.getStatus());
		assertEquals(Refusal.LICENSE_MACHINE_UNUSABLE, refused(licence(HERE.getValue(), 300)));
	}

	@Test
	@DisplayName("An ID read badly, then read again (MachineFingerprintService): the licence of this machine is valid again by itself; the reader is told the licence's ID")
	void readAgain() {
		stored(licence(HERE.getValue(), 300));
		MachineId badAnswer = MachineId.of(List.of(), List.of("None"), List.of("S4EVNX0N812345"));
		machineIs(State.READ, badAnswer);
		assertEquals(LicenseStatus.OTHER_MACHINE, service.getStatus());
		verify(machine, atLeastOnce()).licenceIs(HERE.getValue());
		machineIs(State.READ, HERE);
		assertEquals(LicenseStatus.VALID, service.getStatus());

		// A file that was changed says nothing of the ID to look for
		stored(licence(ELSEWHERE, 300).replace(ELSEWHERE, HERE.getValue()));
		assertEquals(LicenseStatus.BAD_SIGNATURE, service.getStatus());
		verify(machine, never()).licenceIs(ELSEWHERE);
	}

	@Test
	@DisplayName("An application built without the public key: its own status and refusal, never \"signature\"")
	void keyMissing() {
		stored(licence(HERE.getValue(), 300));
		assertEquals(LicenseStatus.VALID, service.getStatus());
		LicenseRecordRepository repository = (LicenseRecordRepository) ReflectionTestUtils.getField(service, "licenseRepo");
		LicenseService withoutKey = new LicenseService(repository, machine);
		assertEquals(LicenseStatus.KEY_MISSING, withoutKey.getStatus());
		assertEquals(-1, withoutKey.getDaysUntilExpiry());
		assertTrue(LicenseStatus.KEY_MISSING.isBlocking());
		assertEquals(Refusal.LICENSE_KEY_MISSING, assertThrows(Refused.class, () -> withoutKey.uploadLicense(licence(HERE.getValue(), 300))).getRefusal());
		assertEquals(1, rows.size());
	}

	@Test
	@DisplayName("The upload is one transaction: the licence in place and the new one change together")
	void oneTransaction() throws Exception {
		assertTrue(LicenseService.class.getMethod("uploadLicense", String.class).isAnnotationPresent(Transactional.class));
	}

	@Test
	@DisplayName("The filter: 402 with the reason for every status but VALID and WARNING; the licence's own addresses pass")
	void filter() throws Exception {
		for (LicenseStatus status : LicenseStatus.values()) {
			LicenseService fixed = mock(LicenseService.class);
			when(fixed.getStatus()).thenReturn(status);
			boolean passes = status == LicenseStatus.VALID || status == LicenseStatus.WARNING;
			assertEquals(!passes, status.isBlocking());
			for (String path : new String[] { "/item", "/license/status" }) {
				MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
				request.setServletPath(path);
				MockHttpServletResponse response = new MockHttpServletResponse();
				new LicenseFilter(fixed).doFilter(request, response, new MockFilterChain());
				assertEquals(passes || path.startsWith("/license") ? 200 : 402, response.getStatus(), status + path);
				if (response.getStatus() == 402) {
					assertEquals("{\"licenseError\":true,\"status\":\"" + status + "\"}", response.getContentAsString());
				}
			}
		}
	}

	@Test
	@DisplayName("The page: the ID and what it is made of; the disk's serial for who is signed in only; a refusal with its code")
	void page() {
		LicenseAPI.LicenseStatusDTO open = api.getStatus().getBody();
		assertEquals(HERE.getValue(), open.getMachineInstallationId());
		assertEquals("READ", open.getMachineState());
		assertEquals(Arrays.asList("UUID", "DISK"), open.getMachineSources());
		assertNull(open.getMachineDiskSerial());
		SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("admin", null, "ADMIN"));
		assertEquals("S4EVNX0N812345", api.getStatus().getBody().getMachineDiskSerial());
		SecurityContextHolder.clearContext();

		LicenseAPI.ErrorResponse error = (LicenseAPI.ErrorResponse) api
				.uploadLicense(new MockMultipartFile("file", licence(ELSEWHERE, 9).getBytes(StandardCharsets.UTF_8))).getBody();
		assertEquals("LICENSE_OTHER_MACHINE", error.getCode());
		assertFalse(error.getError().isBlank());

		machineIs(State.NOT_READ, null);
		LicenseAPI.LicenseStatusDTO unknown = api.getStatus().getBody();
		assertNull(unknown.getMachineInstallationId());
		assertEquals("NOT_READ", unknown.getMachineState());
	}

	@Test
	@DisplayName("LicenseGenerator: its file is taken by the application; its name has the company, a second run writes another file; its register warns of an ID given to another company")
	void generator(@TempDir Path folder) throws Exception {
		String pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, new byte[] { '\n' }).encodeToString(ours.getPrivate().getEncoded())
				+ "\n-----END PRIVATE KEY-----\n";
		Files.write(folder.resolve("private_key.pem"), pem.getBytes(StandardCharsets.US_ASCII));
		String expires = LocalDate.now().plusYears(1).toString();
		String start = HERE.getValue().substring(0, 8);
		assertEquals(0, generate(folder, "Para & Fendri / Sfax", HERE.getValue(), expires));
		assertEquals(0, generate(folder, "Para &  Fendri / Sfax ", HERE.getValue().toLowerCase(), expires));
		assertFalse(said(folder).contains("WARNING"), "the same company again, with other spaces: nothing to say");
		assertEquals(1, generate(folder, "Para", HERE.getValue().substring(1), expires));
		assertEquals(1, generate(folder, "Para", HERE.getValue(), "2020-01-01"));
		// The register: the ID asked for another company is said, and the licence is made all the same
		assertEquals(0, generate(folder, "Autre Client", HERE.getValue(), expires));
		String warning = said(folder);
		assertTrue(warning.contains("WARNING") && warning.contains("Para & Fendri / Sfax") && warning.contains("made all the same"), warning);
		assertEquals(0, generate(folder, "Third Company", ELSEWHERE, expires));
		assertFalse(said(folder).contains("WARNING"), "an ID never given");
		List<String> register = Files.readAllLines(folder.resolve("licences-given.tsv"), StandardCharsets.UTF_8);
		assertEquals(4, register.size(), "one line per licence made, none for a refusal");
		assertTrue(register.get(2).contains(HERE.getValue() + "\t" + expires + "\tAutre Client\tlicense-Autre-Client-" + start + ".json"), register.get(2));
		List<String> files;
		try (Stream<Path> all = Files.list(folder)) {
			files = all.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".json") && n.contains("Para")).sorted().collect(Collectors.toList());
		}
		assertEquals(Arrays.asList("license-Para-Fendri-Sfax-" + start + "-2.json", "license-Para-Fendri-Sfax-" + start + ".json"), files);
		LicenseRecord taken = service.uploadLicense(new String(Files.readAllBytes(folder.resolve(files.get(1))), StandardCharsets.UTF_8));
		assertEquals("Para & Fendri / Sfax", taken.getCompanyName());
		assertEquals(LicenseStatus.VALID, service.getStatus());
	}

	/** What the last run of the generator wrote on the screen. */
	private static String said(Path folder) throws Exception {
		return new String(Files.readAllBytes(folder.resolve("out.txt")), StandardCharsets.UTF_8);
	}

	private static int generate(Path folder, String... args) throws Exception {
		List<String> command = new ArrayList<>(Arrays.asList(Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
				Paths.get("..", "LicenseGenerator", "LicenseGenerator.java").toAbsolutePath().normalize().toString()));
		command.addAll(Arrays.asList(args));
		Process run = new ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true)
				.redirectOutput(new File(folder.toFile(), "out.txt")).start();
		assertTrue(run.waitFor(60, TimeUnit.SECONDS));
		return run.exitValue();
	}

	@Test
	@DisplayName("Without a licence")
	void none() {
		assertEquals(Optional.empty(), service.getCurrentLicense());
		assertEquals(-1, service.getDaysUntilExpiry());
	}
}
