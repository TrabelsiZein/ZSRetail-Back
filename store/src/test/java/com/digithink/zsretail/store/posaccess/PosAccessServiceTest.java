package com.digithink.zsretail.store.posaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.digithink.zsretail.core.eventlog.EventImportance;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.eventlog.service.EventLog;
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
 * 3.6.0, "Gestion" from a POS machine, B2: the rules of POST /pos-access in password mode; B4: its events and POST
 * /pos-access/end. No Spring context: the users, the settings, the encoder and the event log are in memory.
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
	private final InMemoryEventLog log = new InMemoryEventLog();
	private final PosAccessEvents events = new PosAccessEvents(log.eventLog(), user -> Optional.empty());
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

	private final JwtTokens tokens = com.digithink.zsretail.core.support.Tokens.of(users::findByUsername);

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
		service = new PosAccessService(current, users, encoder, generalSetup, new PosAccessTries(() -> now), events, tokens);
		encoder.checks = 0;
		logged = admin;
	}

	private PosAccessAnswer open(String username, String password) {
		return service.open(new PosAccessRequest("PASSWORD", username, password), ISSUER, ADDRESS);
	}

	private PosAccessRefusal refused(String username, String password) {
		return assertThrows(PosAccessRefusal.class, () -> open(username, password));
	}

	/** Accepted by the filter's check, then read. */
	private DecodedJWT verified(String token) {
		assertNull(tokens.check(token).getRefusal());
		return JWT.decode(token);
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
			assertTrue(token.getExpiresAt().getTime() > System.currentTimeMillis() + JwtTokens.DEFAULT_HOURS * 3600_000L - 60_000L,
					"a sign-in's whole life");
		}
		assertEquals(Collections.nCopies(5, "ADMIN_RETURN_VERIFIED"), log.codes());
		EventLogEntry event = log.rows.get(0);
		assertEquals("admin", event.getUserLogin());
		assertEquals(ADDRESS, event.getClientAddress());
		assertEquals("Accès à la gestion — mot de passe vérifié pour Amal Admin, depuis 192.168.1.20.",
				event.getDetails());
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

		assertTrue(token.getClaim(JwtTokens.CLAIM_SINCE).asLong() >= before
				&& token.getClaim(JwtTokens.CLAIM_SINCE).asLong() <= after, "when the visit started");

		// B4: the visit's start, the visitor's; never the "return verified" of the same user
		assertEquals(Arrays.asList("POS_VISIT_STARTED"), log.codes());
		EventLogEntry event = log.rows.get(0);
		assertEquals("resp", event.getUserLogin());
		assertEquals("PASSWORD", event.getNewValue());
		assertEquals(ADDRESS, event.getClientAddress());
		assertEquals("Visite de gestion : Rim Responsable (Responsable) entre par mot de passe sur le poste de"
				+ " Karim Caissier, depuis 192.168.1.20.", event.getDetails());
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

		// B4: each is a refusal of the journal, nobody named but the POS machine's user; not counted, so no run
		assertEquals(Collections.nCopies(20, "POS_ACCESS_REFUSED"), log.codes());
		for (EventLogEntry event : log.rows) {
			assertEquals(PosAccessRefusal.OFF_FOR_CASHIERS, event.getNewValue());
			assertEquals("caissier1", event.getSubjectLabel());
			assertNull(event.getUserLogin());
			assertNull(event.getGroupKey());
			assertEquals("Accès à la gestion refusé sur le poste de Karim Caissier (par mot de passe) : l'accès n'est pas"
					+ " ouvert sur les postes des caissiers, depuis 192.168.1.20.", event.getDetails());
		}
		// not counted: the setting turned on, the first try is not blocked
		setup.put(PosManagementSettings.FOR_CASHIERS, "true");
		assertFalse(open("resp", "resp-pw").isSameUser());
	}

	@Test
	@DisplayName("A wrong password and a login that is nobody's: one answer, one password check each, a POS_ACCESS_REFUSED each")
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

		// B4: one event each, of the access (no more a LOGIN_REFUSED); the journal says more than the answer does
		assertEquals(Collections.nCopies(3, "POS_ACCESS_REFUSED"), log.codes());
		EventLogEntry ofResp = log.rows.get(0);
		assertEquals(EventImportance.NOTABLE, ofResp.getImportance());
		assertEquals("resp", ofResp.getUserLogin());
		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, ofResp.getNewValue());
		assertEquals("Accès à la gestion refusé sur le poste de Amal Admin (par mot de passe) : mot de passe incorrect"
				+ " pour Rim Responsable, depuis 192.168.1.20.", ofResp.getDetails());

		EventLogEntry ofNobody = log.rows.get(1);
		assertEquals("Identifiant inconnu", ofNobody.getSubjectLabel());
		assertNull(ofNobody.getUserLogin());
		for (String column : Arrays.asList(ofNobody.getDetails(), ofNobody.getSubjectLabel(), ofNobody.getNewValue(),
				String.valueOf(ofNobody.getSubjectId()), String.valueOf(ofNobody.getOldValue()))) {
			assertFalse(column.contains("nobody"), "the login typed is in no column: " + column);
			assertFalse(column.contains("resp-pw"), "nor the password: " + column);
		}

		assertEquals("admin", log.rows.get(2).getUserLogin(), "the POS machine's own user, his own wrong password");
		assertEquals(ofResp.getGroupKey(), ofNobody.getGroupKey(), "one run from one address");
		assertEquals(ofResp.getGroupKey(), log.rows.get(2).getGroupKey());
		assertTrue(log.rows.get(2).getDetails().endsWith(" 3e refus de suite depuis ce poste."),
				log.rows.get(2).getDetails());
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
		EventLogEntry event = log.rows.get(1);
		assertEquals("POS_ACCESS_REFUSED", event.getCode());
		assertEquals(PosAccessRefusal.ACCOUNT_INACTIVE, event.getNewValue());
		assertEquals("resp", event.getUserLogin());
		assertTrue(event.getDetails().contains(" : compte de Rim Responsable désactivé, depuis "), event.getDetails());

		// active null (a row of an old import) is not active
		responsible.setActive(null);
		assertEquals(PosAccessRefusal.ACCOUNT_INACTIVE, refused("resp", "resp-pw").getCode());

		// the POS machine's own user deactivated since his login (his token still works): no return either
		admin.setActive(false);
		assertEquals(PosAccessRefusal.ACCOUNT_INACTIVE, refused(null, "admin-pw").getCode());
		assertTrue(log.all("ADMIN_RETURN_VERIFIED").isEmpty());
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
		assertTrue(log.all("ADMIN_RETURN_VERIFIED").isEmpty());
		EventLogEntry event = log.rows.get(1);
		assertEquals("POS_ACCESS_REFUSED", event.getCode());
		assertEquals(PosAccessRefusal.CASHIER_ROLE, event.getNewValue());
		assertEquals("caissier2", event.getUserLogin());
		assertTrue(event.getDetails().contains(" : Sami Caissier a un rôle de caissier (Caissier), depuis "),
				event.getDetails());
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
		assertTrue(log.rows.isEmpty(), "a body that is not well made is no event");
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
	@DisplayName("The event log off, or failing: the answers are the same")
	void eventsNeverChangeTheAnswer() {
		log.on = false;
		answersAreTheSame(service);
		assertTrue(log.rows.isEmpty(), "off: nothing is written");

		EventLog broken = mock(EventLog.class);
		when(broken.isOn()).thenThrow(new IllegalStateException("log down"));
		responsible.setActive(true);
		answersAreTheSame(new PosAccessService(new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return logged;
			}
		}, users, encoder, new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return setup.get(code);
			}
		}, new PosAccessTries(() -> now), new PosAccessEvents(broken, user -> Optional.empty()), tokens));
	}

	private void answersAreTheSame(PosAccessService tested) {
		assertTrue(tested.open(new PosAccessRequest("PASSWORD", null, "admin-pw"), ISSUER, ADDRESS).isSameUser());
		PosAccessAnswer visit = tested.open(new PosAccessRequest("PASSWORD", "resp", "resp-pw"), ISSUER, ADDRESS);
		assertFalse(visit.isSameUser());
		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, assertThrows(PosAccessRefusal.class,
				() -> tested.open(new PosAccessRequest("PASSWORD", "resp", "not-it"), ISSUER, ADDRESS)).getCode());
		responsible.setActive(false);
		assertEquals(PosAccessRefusal.ACCOUNT_INACTIVE, assertThrows(PosAccessRefusal.class,
				() -> tested.open(new PosAccessRequest("PASSWORD", "resp", "resp-pw"), ISSUER, ADDRESS)).getCode());
		tested.end(SecurityParams.HEADER_PREFIX + visit.getToken(), "MANUAL", ADDRESS);
	}

	// ─── B4: the end of a visit ─────────────────────────────────────

	@Test
	@DisplayName("POST /pos-access/end with the visit's token: POS_VISIT_ENDED, the visitor, the host and the minutes read"
			+ " from the token, the reason from the body")
	void endOfAVisit() {
		setup.put(PosManagementSettings.FOR_CASHIERS, "true");
		logged = cashier;
		String token = open("resp", "resp-pw").getToken();
		logged = responsible; // the call is made with the visit's token: the visitor's
		now = Instant.now().plusSeconds(12 * 60 + 5);

		service.end(SecurityParams.HEADER_PREFIX + token, "IDLE", ADDRESS);
		assertEquals(Arrays.asList("POS_VISIT_STARTED", "POS_VISIT_ENDED"), log.codes());
		EventLogEntry event = log.only("POS_VISIT_ENDED");
		assertEquals(EventImportance.STEP, event.getImportance());
		assertEquals("resp", event.getUserLogin());
		assertEquals("IDLE", event.getNewValue());
		assertEquals(ADDRESS, event.getClientAddress());
		assertEquals("Fin de la visite de gestion de Rim Responsable sur le poste de Karim Caissier : retour automatique"
				+ " après inactivité, après 12 min, depuis 192.168.1.20.", event.getDetails());

		// a reason that is not one of the four is never kept as typed; a clock behind gives 0, never a negative time
		now = Instant.now().minusSeconds(3600);
		service.end(SecurityParams.HEADER_PREFIX + token, "<script>", ADDRESS);
		EventLogEntry second = log.all("POS_VISIT_ENDED").get(1);
		assertEquals("UNKNOWN", second.getNewValue());
		assertTrue(second.getDetails().contains(" : motif non précisé, après 0 min, depuis "), second.getDetails());
		assertFalse(second.getDetails().contains("script"));
	}

	@Test
	@DisplayName("POST /pos-access/end without a visit's token (the host's own, none, a forged one): 400"
			+ " POS_ACCESS_NOT_A_VISIT, no event, nobody looked up")
	void endWithoutAVisit() {
		String ownToken = open(null, "admin-pw").getToken();
		log.rows.clear();
		org.mockito.Mockito.clearInvocations(users);
		String forged = JWT.create().withSubject("resp").withClaim(JwtTokens.CLAIM_VISIT, Boolean.TRUE)
				.withClaim(JwtTokens.CLAIM_HOST, "admin").sign(Algorithm.HMAC256("another secret"));
		for (String header : Arrays.asList(SecurityParams.HEADER_PREFIX + ownToken, null, "", "Bearer x",
				SecurityParams.HEADER_PREFIX + forged)) {
			PosAccessRefusal refusal = assertThrows(PosAccessRefusal.class, () -> service.end(header, "MANUAL", ADDRESS));
			assertEquals(PosAccessRefusal.NOT_A_VISIT, refusal.getCode());
			assertEquals(HttpStatus.BAD_REQUEST, refusal.getStatus());
		}
		assertTrue(log.rows.isEmpty());
		org.mockito.Mockito.verifyNoInteractions(users);
	}

	@Test
	@DisplayName("The end of a visit whose visitor or host is gone: no failure; the host named by the token's login")
	void endWhenSomeoneIsGone() {
		logged = responsible;
		String token = open("admin", "admin-pw").getToken();
		when(users.findByUsername("resp")).thenReturn(Optional.empty()); // the host's account deleted during the visit
		service.end(SecurityParams.HEADER_PREFIX + token, "MANUAL", ADDRESS);
		assertTrue(log.only("POS_VISIT_ENDED").getDetails().startsWith(
				"Fin de la visite de gestion de Amal Admin sur le poste de resp : retour à la caisse par le visiteur"),
				log.only("POS_VISIT_ENDED").getDetails());

		when(users.findByUsername("admin")).thenReturn(Optional.empty()); // the visitor's too
		service.end(SecurityParams.HEADER_PREFIX + token, "MANUAL", ADDRESS);
		assertEquals(1, log.all("POS_VISIT_ENDED").size(), "nobody to name: a server log line only");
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
