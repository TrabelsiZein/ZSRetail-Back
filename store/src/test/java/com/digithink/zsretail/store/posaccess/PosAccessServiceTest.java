package com.digithink.zsretail.store.posaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.digithink.zsretail.core.eventlog.service.AccessEvents;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.posaccess.PosManagementSettings;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.security.JwtTokens;
import com.digithink.zsretail.core.security.SecurityParams;
import com.digithink.zsretail.core.service.GeneralSetupService;

/**
 * 3.6.0, "Gestion" from a POS machine, B2: the rules of POST /pos-access in password mode. No Spring context: the
 * users, the settings and the encoder are in memory, the event writer is a mock.
 */
class PosAccessServiceTest {

	private static final String ISSUER = "/zsretail/api/pos-access";
	private static final String ADDRESS = "192.168.1.20";

	/** A stand-in for BCrypt: the stored form is "hash:" + the password; it counts its checks. */
	private static final class PlainEncoder implements PasswordEncoder {
		int checks;

		@Override
		public String encode(CharSequence raw) {
			return "hash:" + raw;
		}

		@Override
		public boolean matches(CharSequence raw, String encoded) {
			checks++;
			return encoded.equals("hash:" + raw);
		}
	}

	private final Map<String, String> setup = new HashMap<>();
	private final UserAccountRepository users = mock(UserAccountRepository.class);
	private final AccessEvents events = mock(AccessEvents.class);
	private final PlainEncoder encoder = new PlainEncoder();
	private UserAccount logged;
	/** The clock of the tries (PosAccessTries). */
	private Instant now = Instant.parse("2026-12-04T10:00:00Z");
	private PosAccessService service;

	private final AppRole adminRole = role(1L, "ADMIN", "Administrateur", false, "read:home", "write:admin-users");
	private final AppRole responsibleRole = role(2L, "RESPONSIBLE", "Responsable", false, "read:home",
			"read:admin-sales");
	private final AppRole cashierRole = role(3L, "POS_USER", "Caissier", true, "read:cashier-interface");

	private final UserAccount admin = user(10L, "admin", "Amal Admin", "admin-pw", adminRole);
	private final UserAccount responsible = user(11L, "resp", "Rim Responsable", "resp-pw", responsibleRole);
	private final UserAccount cashier = user(12L, "caissier1", "Karim Caissier", "caisse-pw", cashierRole);
	private final UserAccount otherCashier = user(13L, "caissier2", "Sami Caissier", "caisse2-pw", cashierRole);

	private static AppRole role(Long id, String name, String label, boolean pos, String... permissions) {
		AppRole role = new AppRole(name, label, pos);
		role.setId(id);
		role.setPermissions(new HashSet<>(Arrays.asList(permissions)));
		return role;
	}

	private UserAccount user(Long id, String login, String fullName, String password, AppRole role) {
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername(login);
		user.setFullName(fullName);
		user.setPassword("hash:" + password);
		user.setActive(true);
		user.setAppRole(role);
		when(users.findByUsername(login)).thenReturn(Optional.of(user));
		return user;
	}

	@BeforeEach
	void service() {
		CurrentUserProvider current = new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				if (logged == null) {
					throw new UsernameNotFoundException("User not found");
				}
				return logged;
			}
		};
		GeneralSetupService generalSetup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return setup.get(code);
			}
		};
		service = new PosAccessService(current, users, encoder, generalSetup, new PosAccessTries(() -> now));
		service.setAccessEvents(events);
		encoder.checks = 0;
		logged = admin;
	}

	private PosAccessAnswer open(String username, String password) {
		return service.open(new PosAccessRequest("PASSWORD", username, password), ISSUER, ADDRESS);
	}

	private PosAccessRefusal refused(String username, String password) {
		return assertThrows(PosAccessRefusal.class, () -> open(username, password));
	}

	private static DecodedJWT verified(String token) {
		return JWT.require(Algorithm.HMAC256(SecurityParams.SECRET)).build().verify(token);
	}

	// ─── The POS machine's own user ─────────────────────────────────

	@Test
	@DisplayName("The POS machine's own user and his password: the return of before, a login's token, ADMIN_RETURN_VERIFIED")
	void sameUser() {
		for (String typed : Arrays.asList(null, "", "  ", "admin", " admin ")) {
			PosAccessAnswer answer = open(typed, "admin-pw");
			assertTrue(answer.isSameUser(), "typed '" + typed + "'");
			assertNull(answer.getVisit(), "no visit");
			assertEquals("admin", answer.getUsername());
			assertEquals("Amal Admin", answer.getFullName());
			assertEquals(adminRole.getPermissions(), answer.getPermissions());
			assertEquals(Long.valueOf(1L), answer.getAppRoleId());
			assertEquals("ADMIN", answer.getAppRoleName());
			assertEquals("Administrateur", answer.getAppRoleLabel());
			assertEquals(Boolean.FALSE, answer.getIsPosRole());

			DecodedJWT token = verified(answer.getToken());
			assertEquals("admin", token.getSubject());
			assertEquals(ISSUER, token.getIssuer());
			assertTrue(token.getClaim(JwtTokens.CLAIM_VISIT).isNull(), "a login's token, not a visit's");
			assertTrue(token.getExpiresAt().getTime() > System.currentTimeMillis() + SecurityParams.EXPIRATION - 60_000L,
					"the login's five months");
		}
		verify(events, org.mockito.Mockito.times(5)).loginOk(admin, ADDRESS, AccessEvents.TILL_ADMIN_RETURN);
		verifyNoMoreInteractions(events);
	}

	@Test
	@DisplayName("The POS machine's own user without a role (no page, as his login): still his own return")
	void sameUserWithoutARole() {
		UserAccount bare = user(20L, "bare", "Sans Rôle", "bare-pw", null);
		logged = bare;
		PosAccessAnswer answer = open(null, "bare-pw");
		assertTrue(answer.isSameUser());
		assertEquals(Collections.emptySet(), answer.getPermissions());
		assertNull(answer.getAppRoleName());
	}

	// ─── A visit ────────────────────────────────────────────────────

	@Test
	@DisplayName("Another user who is not a cashier, on a cashier's POS with the setting on: a visit token (visit, host, via; four hours)")
	void aVisitOnACashiersPos() {
		setup.put(PosManagementSettings.FOR_CASHIERS, "true");
		setup.put(PosManagementSettings.IDLE_MINUTES, "7");
		logged = cashier;
		long before = System.currentTimeMillis();
		PosAccessAnswer answer = open("resp", "resp-pw");
		long after = System.currentTimeMillis();

		assertFalse(answer.isSameUser());
		assertEquals("resp", answer.getUsername());
		assertEquals("Rim Responsable", answer.getFullName());
		assertEquals(responsibleRole.getPermissions(), answer.getPermissions(), "the visitor's rights, not the cashier's");
		assertEquals("RESPONSIBLE", answer.getAppRoleName());
		assertEquals("Responsable", answer.getAppRoleLabel());
		assertEquals(Boolean.FALSE, answer.getIsPosRole());

		assertEquals("caissier1", answer.getVisit().getHost());
		assertEquals("PASSWORD", answer.getVisit().getVia());
		assertEquals(7, answer.getVisit().getIdleMinutes());
		long life = JwtTokens.VISIT_MINUTES * 60_000L;
		assertTrue(answer.getVisit().getExpiresAt() >= before + life && answer.getVisit().getExpiresAt() <= after + life,
				"four hours from now");

		DecodedJWT token = verified(answer.getToken());
		assertEquals("resp", token.getSubject(), "what is done during the visit is the visitor's");
		assertEquals(Boolean.TRUE, token.getClaim(JwtTokens.CLAIM_VISIT).asBoolean());
		assertEquals("caissier1", token.getClaim(JwtTokens.CLAIM_HOST).asString());
		assertEquals("PASSWORD", token.getClaim(JwtTokens.CLAIM_VIA).asString());
		assertEquals(answer.getVisit().getExpiresAt() / 1000, token.getExpiresAt().getTime() / 1000);

		// step B4 writes the visit's own events: none yet, and never the "return verified" of the same user
		verifyNoInteractions(events);
	}

	@Test
	@DisplayName("Another user on the POS of a user in till mode (not a cashier): a visit too, whatever the cashiers' setting")
	void aVisitOnATillModePos() {
		for (String forCashiers : Arrays.asList(null, "false", "true")) {
			setup.put(PosManagementSettings.FOR_CASHIERS, forCashiers);
			logged = responsible;
			PosAccessAnswer answer = open("admin", "admin-pw");
			assertFalse(answer.isSameUser());
			assertEquals("admin", answer.getUsername());
			assertEquals("resp", answer.getVisit().getHost());
			assertEquals(5, answer.getVisit().getIdleMinutes(), "the row absent: 5 minutes");
		}
	}

	// ─── Refusals ───────────────────────────────────────────────────

	@Test
	@DisplayName("A cashier's POS while POS_MANAGEMENT_FOR_CASHIERS is not true: refused before any check, whoever enters")
	void offForCashiers() {
		logged = cashier;
		for (String off : Arrays.asList(null, "false", "", "yes")) {
			setup.put(PosManagementSettings.FOR_CASHIERS, off);
			for (String[] typed : new String[][] { { "resp", "resp-pw" }, { "admin", "wrong" }, { "nobody", "x" },
					{ null, "caisse-pw" }, { "resp", null } }) {
				PosAccessRefusal refusal = refused(typed[0], typed[1]);
				assertEquals(PosAccessRefusal.OFF_FOR_CASHIERS, refusal.getCode());
				assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
			}
		}
		assertEquals(0, encoder.checks, "no password is checked");
		verify(users, never()).findByUsername("nobody");
		verifyNoInteractions(events);
	}

	@Test
	@DisplayName("A wrong password and a login that is nobody's: one answer, one password check each, a LOGIN_REFUSED of the return")
	void wrongCredentials() {
		when(users.findByUsername("nobody")).thenReturn(Optional.empty());

		PosAccessRefusal wrongPassword = refused("resp", "not-it");
		int afterWrongPassword = encoder.checks;
		PosAccessRefusal nobody = refused("nobody", "resp-pw");
		int afterNobody = encoder.checks;
		PosAccessRefusal ownWrong = refused(null, "not-it");

		for (PosAccessRefusal refusal : Arrays.asList(wrongPassword, nobody, ownWrong)) {
			assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, refusal.getCode());
			assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
			assertEquals(wrongPassword.getMessage(), refusal.getMessage(), "the same text");
			assertTrue(refusal.getParams().isEmpty(), "nothing said of the login");
		}
		assertEquals(1, afterWrongPassword, "a wrong password: one check");
		assertEquals(2, afterNobody, "nobody's login: one check too (the same time to answer)");

		verify(events).loginRefused(eq("resp"), any(BadCredentialsException.class), eq(ADDRESS),
				eq(AccessEvents.TILL_ADMIN_RETURN));
		verify(events).loginRefused(eq("nobody"), any(BadCredentialsException.class), eq(ADDRESS),
				eq(AccessEvents.TILL_ADMIN_RETURN));
		verify(events).loginRefused(eq("admin"), any(BadCredentialsException.class), eq(ADDRESS),
				eq(AccessEvents.TILL_ADMIN_RETURN));
		verifyNoMoreInteractions(events);
	}

	@Test
	@DisplayName("A user without a stored password is never entered, whatever is typed")
	void noStoredPassword() {
		UserAccount noPassword = user(21L, "nopw", "Sans Mot de passe", "x", responsibleRole);
		noPassword.setPassword(null);
		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, refused("nopw", "x").getCode());
		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, refused("nopw", "null").getCode());
	}

	@Test
	@DisplayName("A deactivated account: said only after its right password (a wrong one is a wrong password)")
	void inactiveAccount() {
		responsible.setActive(false);
		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, refused("resp", "not-it").getCode());

		PosAccessRefusal refusal = refused("resp", "resp-pw");
		assertEquals(PosAccessRefusal.ACCOUNT_INACTIVE, refusal.getCode());
		assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
		verify(events).loginRefused(eq("resp"), any(DisabledException.class), eq(ADDRESS),
				eq(AccessEvents.TILL_ADMIN_RETURN));

		// active null (a row of an old import) is not active
		responsible.setActive(null);
		assertEquals(PosAccessRefusal.ACCOUNT_INACTIVE, refused("resp", "resp-pw").getCode());

		// the POS machine's own user deactivated since his login (his token still works): no return either
		admin.setActive(false);
		assertEquals(PosAccessRefusal.ACCOUNT_INACTIVE, refused(null, "admin-pw").getCode());
		verify(events, never()).loginOk(any(), anyString(), anyString());
	}

	@Test
	@DisplayName("A cashier is refused only after his right password: another cashier, and the POS machine's own cashier")
	void cashierRole() {
		setup.put(PosManagementSettings.FOR_CASHIERS, "true");
		logged = cashier;

		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, refused("caissier2", "not-it").getCode(),
				"a wrong password does not say the role");

		for (String[] typed : new String[][] { { "caissier2", "caisse2-pw" }, { null, "caisse-pw" },
				{ "caissier1", "caisse-pw" } }) {
			PosAccessRefusal refusal = refused(typed[0], typed[1]);
			assertEquals(PosAccessRefusal.CASHIER_ROLE, refusal.getCode());
			assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
			assertEquals("Caissier", refusal.getParams().get("role"));
		}

		// from the POS of a user in till mode too
		logged = admin;
		assertEquals(PosAccessRefusal.CASHIER_ROLE, refused("caissier1", "caisse-pw").getCode());
		verify(events, never()).loginOk(any(), anyString(), anyString());
	}

	@Test
	@DisplayName("A visitor without a role has no page to open: refused after his right password")
	void visitorWithoutARole() {
		user(22L, "bare", "Sans Rôle", "bare-pw", null);
		PosAccessRefusal refusal = refused("bare", "bare-pw");
		assertEquals(PosAccessRefusal.NO_ROLE, refusal.getCode());
		assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, refused("bare", "not-it").getCode());
	}

	@Test
	@DisplayName("The mode must be PASSWORD or BADGE (any case); no body is no mode")
	void mode() {
		for (String mode : Arrays.asList(null, "", "CARD", "password2")) {
			PosAccessRefusal refusal = assertThrows(PosAccessRefusal.class,
					() -> service.open(new PosAccessRequest(mode, "resp", "resp-pw"), ISSUER, ADDRESS));
			assertEquals(PosAccessRefusal.MODE_INVALID, refusal.getCode());
			assertEquals(HttpStatus.BAD_REQUEST, refusal.getStatus());
			assertEquals(mode == null ? "" : mode, refusal.getParams().get("mode"));
		}
		assertEquals(PosAccessRefusal.MODE_INVALID,
				assertThrows(PosAccessRefusal.class, () -> service.open(null, ISSUER, ADDRESS)).getCode());
		assertFalse(service.open(new PosAccessRequest(" password ", "resp", "resp-pw"), ISSUER, ADDRESS).isSameUser());
		assertEquals(1, encoder.checks, "a refused mode checks no password");
	}

	@Test
	@DisplayName("No password: 400, nothing checked, no event")
	void passwordRequired() {
		for (String password : Arrays.asList(null, "")) {
			PosAccessRefusal refusal = refused("resp", password);
			assertEquals(PosAccessRefusal.PASSWORD_REQUIRED, refusal.getCode());
			assertEquals(HttpStatus.BAD_REQUEST, refusal.getStatus());
		}
		assertEquals(0, encoder.checks);
		verifyNoInteractions(events);
	}

	@Test
	@DisplayName("The POS machine's user deleted since his login: a coded 403, not an authentication error")
	void hostUnknown() {
		logged = null;
		PosAccessRefusal refusal = refused("resp", "resp-pw");
		assertEquals(PosAccessRefusal.HOST_UNKNOWN, refusal.getCode());
		assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
	}

	// ─── Events never change the answer ─────────────────────────────

	@Test
	@DisplayName("Without the event writer, or when it fails, the answers are the same")
	void eventsNeverChangeTheAnswer() {
		doThrow(new IllegalStateException("log down")).when(events).loginOk(any(), anyString(), anyString());
		doThrow(new IllegalStateException("log down")).when(events).loginRefused(anyString(), any(), anyString(),
				anyString());
		assertTrue(open(null, "admin-pw").isSameUser());
		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, refused("resp", "not-it").getCode());

		service.setAccessEvents(null);
		assertTrue(open(null, "admin-pw").isSameUser());
		assertFalse(open("resp", "resp-pw").isSameUser());
		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, refused("resp", "not-it").getCode());
		responsible.setActive(false);
		assertEquals(PosAccessRefusal.ACCOUNT_INACTIVE, refused("resp", "resp-pw").getCode());
	}

	@Test
	@DisplayName("No refusal is a 401, and each has its own code")
	void neverA401() {
		assertNotEquals(HttpStatus.UNAUTHORIZED, refused("resp", "not-it").getStatus());
		java.util.Set<String> codes = new HashSet<>(Arrays.asList(PosAccessRefusal.HOST_UNKNOWN,
				PosAccessRefusal.OFF_FOR_CASHIERS, PosAccessRefusal.MODE_INVALID, PosAccessRefusal.PASSWORD_REQUIRED,
				PosAccessRefusal.WRONG_CREDENTIALS, PosAccessRefusal.ACCOUNT_INACTIVE, PosAccessRefusal.CASHIER_ROLE,
				PosAccessRefusal.NO_ROLE));
		assertEquals(8, codes.size());
	}
}
