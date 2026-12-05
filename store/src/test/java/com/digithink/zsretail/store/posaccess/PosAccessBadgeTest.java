package com.digithink.zsretail.store.posaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.digithink.zsretail.core.eventlog.EventImportance;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.posaccess.PosManagementSettings;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.security.JwtTokens;
import com.digithink.zsretail.core.security.SecurityParams;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.support.InMemoryEventLog;

/**
 * 3.6.0, "Gestion" from a POS machine, B3: POST /pos-access by badge, the setting that closes it, and the block after
 * five refusals in a row from one address (password and badge tries together). The password mode's own rules:
 * PosAccessServiceTest.
 */
class PosAccessBadgeTest {

	private static final String ISSUER = "/zsretail/api/pos-access";
	private static final String POS_1 = "192.168.1.20";
	private static final String POS_2 = "192.168.1.21";

	private final Map<String, String> setup = new HashMap<>();
	private final UserAccountRepository users = mock(UserAccountRepository.class);
	private final InMemoryEventLog log = new InMemoryEventLog();
	private final PosAccessEvents events = new PosAccessEvents(log.eventLog(), user -> Optional.empty());
	private int passwordChecks;
	private Instant now = Instant.parse("2026-12-04T10:00:00Z");
	private UserAccount logged;
	private PosAccessService service;

	private final AppRole adminRole = role(1L, "ADMIN", "Administrateur", false, "read:home", "write:admin-users");
	private final AppRole responsibleRole = role(2L, "RESPONSIBLE", "Responsable", false, "read:home",
			"read:admin-sales");
	private final AppRole cashierRole = role(3L, "POS_USER", "Caissier", true, "read:cashier-interface");

	private final UserAccount admin = user(10L, "admin", "Amal Admin", "admin-pw", "BDG-ADMIN", adminRole);
	private final UserAccount responsible = user(11L, "resp", "Rim Responsable", "resp-pw", "BDG-RESP", responsibleRole);
	private final UserAccount cashier = user(12L, "caissier1", "Karim Caissier", "caisse-pw", "BDG-CAISSE", cashierRole);

	private static AppRole role(Long id, String name, String label, boolean pos, String... permissions) {
		AppRole role = new AppRole(name, label, pos);
		role.setId(id);
		role.setPermissions(new HashSet<>(Arrays.asList(permissions)));
		return role;
	}

	private UserAccount user(Long id, String login, String fullName, String password, String badge, AppRole role) {
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername(login);
		user.setFullName(fullName);
		user.setPassword("hash:" + password);
		user.setActive(true);
		user.setAppRole(role);
		user.setBadgeCode(badge);
		user.setBadgeRevoked(false);
		when(users.findByUsername(login)).thenReturn(Optional.of(user));
		when(users.findByBadgeCode(badge)).thenReturn(Optional.of(user));
		return user;
	}

	@BeforeEach
	void service() {
		CurrentUserProvider current = new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return logged;
			}
		};
		GeneralSetupService generalSetup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return setup.get(code);
			}
		};
		PasswordEncoder encoder = new PasswordEncoder() {
			@Override
			public String encode(CharSequence raw) {
				return "hash:" + raw;
			}

			@Override
			public boolean matches(CharSequence raw, String encoded) {
				passwordChecks++;
				return encoded.equals("hash:" + raw);
			}
		};
		service = new PosAccessService(current, users, encoder, generalSetup, new PosAccessTries(() -> now), events);
		// a cashier's POS with the button on: the case the badge is made for
		setup.put(PosManagementSettings.FOR_CASHIERS, "true");
		logged = cashier;
	}

	private PosAccessAnswer badge(String code, String address) {
		return service.open(PosAccessRequest.badge(code), ISSUER, address);
	}

	private PosAccessRefusal badgeRefused(String code, String address) {
		return assertThrows(PosAccessRefusal.class, () -> badge(code, address));
	}

	private PosAccessAnswer password(String login, String password, String address) {
		return service.open(new PosAccessRequest("PASSWORD", login, password), ISSUER, address);
	}

	private PosAccessRefusal passwordRefused(String login, String password, String address) {
		return assertThrows(PosAccessRefusal.class, () -> password(login, password, address));
	}

	private static DecodedJWT verified(String token) {
		return JWT.require(Algorithm.HMAC256(SecurityParams.SECRET)).build().verify(token);
	}

	// ─── A badge that opens ─────────────────────────────────────────

	@Test
	@DisplayName("A responsible's badge on a cashier's POS: a visit, its token says via BADGE; no password is asked or checked")
	void aVisitByBadge() {
		setup.put(PosManagementSettings.IDLE_MINUTES, "3");
		for (String scanned : Arrays.asList("BDG-RESP", "  BDG-RESP\n")) {
			PosAccessAnswer answer = badge(scanned, POS_1);
			assertFalse(answer.isSameUser());
			assertEquals("resp", answer.getUsername());
			assertEquals(responsibleRole.getPermissions(), answer.getPermissions());
			assertEquals("caissier1", answer.getVisit().getHost());
			assertEquals("BADGE", answer.getVisit().getVia());
			assertEquals(3, answer.getVisit().getIdleMinutes());

			DecodedJWT token = verified(answer.getToken());
			assertEquals("resp", token.getSubject());
			assertEquals(Boolean.TRUE, token.getClaim(JwtTokens.CLAIM_VISIT).asBoolean());
			assertEquals("caissier1", token.getClaim(JwtTokens.CLAIM_HOST).asString());
			assertEquals("BADGE", token.getClaim(JwtTokens.CLAIM_VIA).asString());
			assertEquals(answer.getVisit().getExpiresAt() / 1000, token.getExpiresAt().getTime() / 1000);
		}
		assertEquals(0, passwordChecks);

		// B4: the visit's start says how he entered and whose badge it was
		assertEquals(Arrays.asList("POS_VISIT_STARTED", "POS_VISIT_STARTED"), log.codes());
		EventLogEntry event = log.rows.get(0);
		assertEquals("resp", event.getUserLogin());
		assertEquals("BADGE", event.getNewValue());
		assertEquals(Long.valueOf(11), event.getBadgeOwnerId());
		assertEquals("Visite de gestion : Rim Responsable (Responsable) entre par badge sur le poste de Karim Caissier,"
				+ " depuis 192.168.1.20.", event.getDetails());
	}

	@Test
	@DisplayName("The POS machine's own user scans his own badge: his return, and no token at all (he keeps his own)")
	void sameUserByBadgeGetsNoToken() {
		setup.put(PosManagementSettings.FOR_CASHIERS, "false");
		logged = admin; // a user in till mode
		PosAccessAnswer answer = badge("BDG-ADMIN", POS_1);
		assertTrue(answer.isSameUser());
		assertNull(answer.getToken(), "a badge alone never makes a five-month token");
		assertNull(answer.getVisit());
		assertEquals("admin", answer.getUsername());
		assertEquals("Amal Admin", answer.getFullName());
		assertEquals(adminRole.getPermissions(), answer.getPermissions(), "his rights as they are now");
		assertEquals("ADMIN", answer.getAppRoleName());
		assertEquals(Boolean.FALSE, answer.getIsPosRole());

		// by password he still gets the login's token of before
		assertTrue(password(null, "admin-pw", POS_1).getToken().length() > 0);

		// B4: one event each, the same code, saying by what
		assertEquals(Arrays.asList("ADMIN_RETURN_VERIFIED", "ADMIN_RETURN_VERIFIED"), log.codes());
		assertEquals("Accès à la gestion — badge vérifié pour Amal Admin, depuis 192.168.1.20.",
				log.rows.get(0).getDetails());
		assertEquals(Long.valueOf(10), log.rows.get(0).getBadgeOwnerId());
		assertEquals("Accès à la gestion — mot de passe vérifié pour Amal Admin, depuis 192.168.1.20.",
				log.rows.get(1).getDetails());
		assertNull(log.rows.get(1).getBadgeOwnerId());
	}

	// ─── A badge that does not ──────────────────────────────────────

	@Test
	@DisplayName("A badge that is nobody's, revoked or past its date is refused with its own code, whoever owns it")
	void badgesRefused() {
		PosAccessRefusal unknown = badgeRefused("BDG-NOBODY", POS_1);
		assertEquals(PosAccessRefusal.BADGE_UNKNOWN, unknown.getCode());
		assertEquals(HttpStatus.FORBIDDEN, unknown.getStatus());
		assertFalse(unknown.getMessage().contains("BDG-NOBODY"), "the code is never repeated");

		responsible.setBadgeRevoked(true);
		PosAccessRefusal revoked = badgeRefused("BDG-RESP", POS_1);
		assertEquals(PosAccessRefusal.BADGE_REVOKED, revoked.getCode());
		assertEquals(HttpStatus.FORBIDDEN, revoked.getStatus());
		responsible.setBadgeRevoked(false);

		responsible.setBadgeExpirationDate(LocalDateTime.now().minusMinutes(1));
		PosAccessRefusal expired = badgeRefused("BDG-RESP", POS_1);
		assertEquals(PosAccessRefusal.BADGE_EXPIRED, expired.getCode());
		assertEquals(HttpStatus.FORBIDDEN, expired.getStatus());

		// B4: a refusal each; a badge that is nobody's names nobody and its code is in no column
		assertEquals(Arrays.asList("POS_ACCESS_REFUSED", "POS_ACCESS_REFUSED", "POS_ACCESS_REFUSED"), log.codes());
		EventLogEntry ofNobody = log.rows.get(0);
		assertEquals("Badge inconnu", ofNobody.getSubjectLabel());
		assertNull(ofNobody.getUserLogin());
		assertNull(ofNobody.getBadgeOwnerId());
		for (EventLogEntry row : log.rows) {
			for (String column : Arrays.asList(row.getDetails(), row.getSubjectLabel(), row.getNewValue(),
					String.valueOf(row.getSubjectId()), String.valueOf(row.getOldValue()))) {
				assertFalse(column.contains("BDG-"), "a badge's code is in no column: " + column);
			}
		}
		assertEquals(PosAccessRefusal.BADGE_REVOKED, log.rows.get(1).getNewValue());
		assertEquals("resp", log.rows.get(1).getUserLogin());
		assertEquals(Long.valueOf(11), log.rows.get(1).getBadgeOwnerId());
		assertTrue(log.rows.get(1).getDetails().contains("(par badge) : badge de Rim Responsable révoqué, depuis "),
				log.rows.get(1).getDetails());
		assertTrue(log.rows.get(2).getDetails().contains("(par badge) : badge de Rim Responsable expiré, depuis "),
				log.rows.get(2).getDetails());

		responsible.setBadgeExpirationDate(LocalDateTime.now().plusDays(1));
		assertFalse(badge("BDG-RESP", POS_1).isSameUser(), "a date to come: the badge opens");
		responsible.setBadgeExpirationDate(null);
		assertFalse(badge("BDG-RESP", POS_1).isSameUser(), "no date: it never ends");
	}

	@Test
	@DisplayName("A valid badge of a deactivated account is refused as the account is, and one of a user without a role too")
	void ownerInactiveOrWithoutARole() {
		responsible.setActive(false);
		PosAccessRefusal inactive = badgeRefused("BDG-RESP", POS_1);
		assertEquals(PosAccessRefusal.ACCOUNT_INACTIVE, inactive.getCode());
		assertEquals(HttpStatus.FORBIDDEN, inactive.getStatus());
		// B4: a refusal of the access, never a refused login
		assertEquals(Arrays.asList("POS_ACCESS_REFUSED"), log.codes());
		assertEquals(PosAccessRefusal.ACCOUNT_INACTIVE, log.rows.get(0).getNewValue());
		assertEquals("resp", log.rows.get(0).getUserLogin());

		// the badge's own state is said first: a revoked badge of a deactivated account is a revoked badge
		responsible.setBadgeRevoked(true);
		assertEquals(PosAccessRefusal.BADGE_REVOKED, badgeRefused("BDG-RESP", POS_1).getCode());

		user(20L, "bare", "Sans Rôle", "bare-pw", "BDG-BARE", null);
		assertEquals(PosAccessRefusal.NO_ROLE, badgeRefused("BDG-BARE", POS_1).getCode());
	}

	@Test
	@DisplayName("A cashier's badge is refused as a cashier's only when the badge is valid")
	void cashierBadge() {
		PosAccessRefusal ownBadge = badgeRefused("BDG-CAISSE", POS_1);
		assertEquals(PosAccessRefusal.CASHIER_ROLE, ownBadge.getCode());
		assertEquals("Caissier", ownBadge.getParams().get("role"));

		cashier.setBadgeExpirationDate(LocalDateTime.now().minusDays(1));
		assertEquals(PosAccessRefusal.BADGE_EXPIRED, badgeRefused("BDG-CAISSE", POS_1).getCode(),
				"a badge past its date does not say whose it is");
		cashier.setBadgeExpirationDate(null);
		cashier.setBadgeRevoked(true);
		assertEquals(PosAccessRefusal.BADGE_REVOKED, badgeRefused("BDG-CAISSE", POS_1).getCode());
	}

	@Test
	@DisplayName("POS_MANAGEMENT_BADGE false: a badge body is refused 403 before the badge is looked up; the password still opens")
	void passwordOnly() {
		setup.put(PosManagementSettings.BADGE, "false");
		for (String code : Arrays.asList("BDG-RESP", "BDG-NOBODY", "", null)) {
			PosAccessRefusal refusal = badgeRefused(code, POS_1);
			assertEquals(PosAccessRefusal.BADGE_NOT_ACCEPTED, refusal.getCode());
			assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
		}
		verify(users, never()).findByBadgeCode(anyString());

		// B4: said in the journal (no screen of ours sends a badge then), nobody named, not counted
		assertEquals(java.util.Collections.nCopies(4, "POS_ACCESS_REFUSED"), log.codes());
		for (EventLogEntry row : log.rows) {
			assertEquals(PosAccessRefusal.BADGE_NOT_ACCEPTED, row.getNewValue());
			assertNull(row.getUserLogin());
			assertNull(row.getGroupKey());
			assertEquals("Accès à la gestion refusé sur le poste de Karim Caissier (par badge) : le badge n'est pas"
					+ " accepté (mot de passe seulement), depuis 192.168.1.20.", row.getDetails());
		}
		assertFalse(password("resp", "resp-pw", POS_1).isSameUser());

		// the row absent or anything but "false": the badge is accepted
		for (String on : Arrays.asList(null, "true", "")) {
			setup.put(PosManagementSettings.BADGE, on);
			assertFalse(badge("BDG-RESP", POS_1).isSameUser());
		}
	}

	@Test
	@DisplayName("A badge body without a code: 400, nothing looked up; a cashier's POS with the button off: refused first")
	void badgeRequiredAndOffForCashiers() {
		for (String code : Arrays.asList(null, "", "   ")) {
			PosAccessRefusal refusal = badgeRefused(code, POS_1);
			assertEquals(PosAccessRefusal.BADGE_REQUIRED, refusal.getCode());
			assertEquals(HttpStatus.BAD_REQUEST, refusal.getStatus());
		}
		setup.put(PosManagementSettings.FOR_CASHIERS, "false");
		assertEquals(PosAccessRefusal.OFF_FOR_CASHIERS, badgeRefused("BDG-RESP", POS_1).getCode());
		verify(users, never()).findByBadgeCode(anyString());
	}

	// ─── The block ──────────────────────────────────────────────────

	@Test
	@DisplayName("Five refusals in a row from one POS, password and badge together: the fifth says the block, then nothing"
			+ " is looked at for five minutes, the right badge and the right password included")
	void theBlock() {
		assertNull(passwordRefused("resp", "wrong", POS_1).getParams().get("blocked"));
		assertNull(badgeRefused("BDG-NOBODY", POS_1).getParams().get("blocked"));
		assertNull(passwordRefused("nobody", "x", POS_1).getParams().get("blocked"));
		assertNull(badgeRefused("BDG-CAISSE", POS_1).getParams().get("blocked"), "a cashier's badge counts too");

		PosAccessRefusal fifth = badgeRefused("BDG-OTHER", POS_1);
		assertEquals(PosAccessRefusal.BADGE_UNKNOWN, fifth.getCode(), "the fifth keeps its own reason");
		assertEquals(HttpStatus.FORBIDDEN, fifth.getStatus());
		assertEquals(Boolean.TRUE, fifth.getParams().get("blocked"));
		assertEquals(5L, fifth.getParams().get("minutes"));
		assertEquals(300L, fifth.getParams().get("seconds"), "the exact end, for the screens' clock");
		assertEquals(300L, service.blockedSeconds(POS_1), "GET /pos-access/block says it at once");
		assertEquals(0L, service.blockedSeconds(POS_2), "another POS is not blocked");

		int checksBefore = passwordChecks;
		now = now.plusSeconds(61);
		for (PosAccessRefusal blocked : Arrays.asList(badgeRefused("BDG-RESP", POS_1),
				passwordRefused("resp", "resp-pw", POS_1), passwordRefused("resp", "wrong", POS_1))) {
			assertEquals(PosAccessRefusal.BLOCKED, blocked.getCode());
			assertEquals(HttpStatus.TOO_MANY_REQUESTS, blocked.getStatus());
			assertEquals(4L, blocked.getParams().get("minutes"), "3 min 59 s left, said 4");
			assertEquals(239L, blocked.getParams().get("seconds"), "the same end as the fifth refusal's, never a new block");
		}
		assertEquals(239L, service.blockedSeconds(POS_1), "reading the block neither counts nor makes it longer");
		assertEquals(checksBefore, passwordChecks, "no password is checked while blocked");
		verify(users, never()).findByBadgeCode("BDG-RESP");

		// another POS is not blocked
		assertFalse(badge("BDG-RESP", POS_2).isSameUser());

		// calls during the block did not make it longer: five minutes after the fifth refusal the POS is free
		now = now.plus(Duration.ofMinutes(4));
		assertFalse(badge("BDG-RESP", POS_1).isSameUser());
		verify(users, times(2)).findByBadgeCode("BDG-RESP"); // POS_2's scan and this one: none during the block

		// B4: four refusals, the Alert of the fifth, an Alert for each call during the block; one run, one group
		assertEquals(Arrays.asList("POS_ACCESS_REFUSED", "POS_ACCESS_REFUSED", "POS_ACCESS_REFUSED",
				"POS_ACCESS_REFUSED", "POS_ACCESS_BLOCKED", "POS_ACCESS_BLOCKED", "POS_ACCESS_BLOCKED",
				"POS_ACCESS_BLOCKED", "POS_VISIT_STARTED", "POS_VISIT_STARTED"), log.codes());
		EventLogEntry fifthEvent = log.rows.get(4);
		assertEquals(EventImportance.ALERT, fifthEvent.getImportance());
		assertEquals(PosAccessRefusal.BADGE_UNKNOWN, fifthEvent.getNewValue());
		assertEquals(Double.valueOf(5), fifthEvent.getAmount());
		assertTrue(fifthEvent.getDetails().endsWith(" 5e refus de suite depuis ce poste : accès bloqué 5 min."),
				fifthEvent.getDetails());
		for (int i = 5; i <= 7; i++) {
			EventLogEntry during = log.rows.get(i);
			assertEquals(EventImportance.ALERT, during.getImportance());
			assertEquals(PosAccessRefusal.BLOCKED, during.getNewValue());
			assertNull(during.getUserLogin(), "nothing was looked at: the right badge's owner is not named");
			assertTrue(during.getDetails().contains(" : accès bloqué encore 4 min après 5 refus de suite, depuis "),
					during.getDetails());
		}
		for (int i = 0; i <= 7; i++) {
			assertEquals(log.rows.get(0).getGroupKey(), log.rows.get(i).getGroupKey(), "row " + i);
		}
		assertEquals(POS_2, log.rows.get(8).getClientAddress());
		assertNull(log.rows.get(8).getGroupKey());
	}

	@Test
	@DisplayName("An access given ends the count: four refusals, a visit, four refusals never block")
	void aSuccessEndsTheCount() {
		for (int round = 0; round < 3; round++) {
			for (int n = 0; n < 4; n++) {
				assertNull(badgeRefused("BDG-NOBODY", POS_1).getParams().get("blocked"));
			}
			assertFalse(badge("BDG-RESP", POS_1).isSameUser());
		}
		// the host's own return ends it too
		setup.put(PosManagementSettings.FOR_CASHIERS, "false");
		logged = admin;
		for (int n = 0; n < 4; n++) {
			passwordRefused(null, "wrong", POS_1);
		}
		assertTrue(badge("BDG-ADMIN", POS_1).isSameUser());
		assertNull(passwordRefused(null, "wrong", POS_1).getParams().get("blocked"));
	}

	@Test
	@DisplayName("What is refused before a password or a badge is looked at is not counted: no block from a wrong body")
	void uncountedRefusals() {
		for (int n = 0; n < 8; n++) {
			assertEquals(PosAccessRefusal.BADGE_REQUIRED, badgeRefused(" ", POS_1).getCode());
			assertEquals(PosAccessRefusal.PASSWORD_REQUIRED, passwordRefused("resp", "", POS_1).getCode());
			assertEquals(PosAccessRefusal.MODE_INVALID, assertThrows(PosAccessRefusal.class,
					() -> service.open(new PosAccessRequest("CARD", null, null), ISSUER, POS_1)).getCode());
		}
		setup.put(PosManagementSettings.BADGE, "false");
		for (int n = 0; n < 8; n++) {
			assertEquals(PosAccessRefusal.BADGE_NOT_ACCEPTED, badgeRefused("BDG-NOBODY", POS_1).getCode());
		}
		setup.put(PosManagementSettings.BADGE, "true");
		assertFalse(badge("BDG-RESP", POS_1).isSameUser(), "still open");
	}
}
