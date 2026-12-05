package com.digithink.zsretail.store.posaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.EventImportance;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.support.InMemoryEventLog;

/**
 * 3.6.0, "Gestion" from a POS machine, B4: the events of POST /pos-access and POST /pos-access/end. A visit is the
 * visitor's, with the session of the POS machine's user; a refusal names a user only when the login or the badge is
 * his; a password, a login typed or a badge's code is in no column. Off: nothing, not even the session's lookup.
 */
class PosAccessEventsTest {

	private static final String POS = "192.168.1.20";

	final InMemoryEventLog log = new InMemoryEventLog();
	int lookups;
	CashierSession open = session(31L, "SESSION261204002");
	final PosAccessEvents events = new PosAccessEvents(log.eventLog(), user -> {
		lookups++;
		return user.getId() == 12L ? Optional.ofNullable(open) : Optional.empty();
	});
	final UserAccount cashier = user(12L, "caissier1", "Karim Caissier", "POS_USER", "Caissier");
	final UserAccount responsible = user(11L, "resp", "Rim Responsable", "RESPONSIBLE", "Responsable");
	final UserAccount admin = user(10L, "admin", "Amal Admin", "ADMIN", "Administrateur");

	Instant now = Instant.parse("2026-12-04T10:00:00Z");
	final PosAccessTries tries = new PosAccessTries(() -> now);

	private static UserAccount user(Long id, String login, String name, String role, String roleLabel) {
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername(login);
		user.setFullName(name);
		AppRole appRole = new AppRole();
		appRole.setName(role);
		appRole.setLabel(roleLabel);
		user.setAppRole(appRole);
		return user;
	}

	private static CashierSession session(Long id, String number) {
		CashierSession session = new CashierSession();
		session.setId(id);
		session.setSessionNumber(number);
		return session;
	}

	private static PosAccessRefusal refusal(String code) {
		return new PosAccessRefusal(HttpStatus.FORBIDDEN, code, "English text.");
	}

	@Test
	@DisplayName("ADMIN_RETURN_VERIFIED (Step), named \"Accès à la gestion\": the POS machine's own user, by password or by badge")
	void sameUser() {
		assertEquals("Accès à la gestion", EventCode.ADMIN_RETURN_VERIFIED.getLabel());
		events.sameUser(admin, "PASSWORD", POS);
		events.sameUser(admin, "BADGE", POS);
		EventLogEntry byPassword = log.rows.get(0);
		assertEquals("ADMIN_RETURN_VERIFIED", byPassword.getCode());
		assertEquals(EventImportance.STEP, byPassword.getImportance());
		assertEquals("LOGIN", byPassword.getSubjectType());
		assertEquals("10", byPassword.getSubjectId());
		assertEquals("admin", byPassword.getUserLogin());
		assertEquals(POS, byPassword.getClientAddress());
		assertNull(byPassword.getBadgeOwnerId());
		assertEquals("Accès à la gestion — mot de passe vérifié pour Amal Admin, depuis 192.168.1.20.",
				byPassword.getDetails());

		EventLogEntry byBadge = log.rows.get(1);
		assertEquals("Accès à la gestion — badge vérifié pour Amal Admin, depuis 192.168.1.20.", byBadge.getDetails());
		assertEquals(Long.valueOf(10), byBadge.getBadgeOwnerId(), "the badge used is his");
	}

	@Test
	@DisplayName("POS_VISIT_STARTED (Notable): the visitor, how he was recognised, the POS machine's user and his open session")
	void visitStarted() {
		events.visitStarted(responsible, cashier, "BADGE", POS);
		EventLogEntry row = log.only("POS_VISIT_STARTED");
		assertEquals(EventImportance.NOTABLE, row.getImportance());
		assertEquals("Visite de gestion commencée", EventCode.POS_VISIT_STARTED.getLabel());
		assertEquals("LOGIN", row.getSubjectType());
		assertEquals("11", row.getSubjectId());
		assertEquals("resp", row.getSubjectLabel());
		assertEquals(Long.valueOf(11), row.getUserId(), "what happens in a visit is the visitor's, the visit itself too");
		assertEquals("resp", row.getUserLogin());
		assertEquals("RESPONSIBLE", row.getUserRole());
		assertEquals("BADGE", row.getNewValue());
		assertEquals(Long.valueOf(11), row.getBadgeOwnerId());
		assertEquals(Long.valueOf(31), row.getSessionId(), "the cashier's session, not one of the visitor");
		assertEquals("SESSION261204002", row.getSessionNumber());
		assertEquals(POS, row.getClientAddress());
		assertEquals("Visite de gestion : Rim Responsable (Responsable) entre par badge sur le poste de Karim Caissier"
				+ " (session SESSION261204002), depuis 192.168.1.20.", row.getDetails());

		// by password, from the POS of a user in till mode who has no session open
		events.visitStarted(admin, responsible, "PASSWORD", POS);
		EventLogEntry second = log.all("POS_VISIT_STARTED").get(1);
		assertEquals("PASSWORD", second.getNewValue());
		assertNull(second.getBadgeOwnerId());
		assertNull(second.getSessionId());
		assertEquals("Visite de gestion : Amal Admin (Administrateur) entre par mot de passe sur le poste de"
				+ " Rim Responsable, depuis 192.168.1.20.", second.getDetails());
	}

	@Test
	@DisplayName("POS_VISIT_ENDED (Step): why the POS went back to its user and after how long")
	void visitEnded() {
		events.visitEnded(responsible, cashier, "caissier1", "BADGE", "MANUAL", 12L, POS);
		events.visitEnded(responsible, cashier, "caissier1", "PASSWORD", " idle ", 5L, POS);
		events.visitEnded(responsible, cashier, "caissier1", "PASSWORD", "EXPIRED", 240L, POS);
		events.visitEnded(responsible, cashier, "caissier1", "PASSWORD", "REOPENED", null, POS);
		events.visitEnded(responsible, null, "caissier1", "PASSWORD", "anything else", 1L, null);

		EventLogEntry manual = log.rows.get(0);
		assertEquals("POS_VISIT_ENDED", manual.getCode());
		assertEquals(EventImportance.STEP, manual.getImportance());
		assertEquals("11", manual.getSubjectId());
		assertEquals("resp", manual.getUserLogin());
		assertEquals("MANUAL", manual.getNewValue());
		assertEquals(Long.valueOf(31), manual.getSessionId());
		assertEquals("Fin de la visite de gestion de Rim Responsable sur le poste de Karim Caissier : retour à la caisse"
				+ " par le visiteur, après 12 min, depuis 192.168.1.20.", manual.getDetails());

		assertEquals("IDLE", log.rows.get(1).getNewValue());
		assertTrue(log.rows.get(1).getDetails().contains(": retour automatique après inactivité, après 5 min"),
				log.rows.get(1).getDetails());
		assertTrue(log.rows.get(2).getDetails().contains(": fin de validité de la visite, après 240 min"),
				log.rows.get(2).getDetails());
		assertEquals("Fin de la visite de gestion de Rim Responsable sur le poste de Karim Caissier : fin constatée à la"
				+ " réouverture de la page, depuis 192.168.1.20.", log.rows.get(3).getDetails());

		EventLogEntry unknown = log.rows.get(4);
		assertEquals("UNKNOWN", unknown.getNewValue(), "a reason the catalogue does not know is not kept as typed");
		assertNull(unknown.getSessionId(), "the POS machine's user is gone: no session");
		assertEquals("Fin de la visite de gestion de Rim Responsable sur le poste de caissier1 : motif non précisé,"
				+ " après 1 min.", unknown.getDetails());
	}

	@Test
	@DisplayName("POS_ACCESS_REFUSED (Notable) names who was tried when the login or the badge is his, with the reason")
	void refusedKnownUser() {
		events.refused(cashier, "PASSWORD", responsible, refusal(PosAccessRefusal.WRONG_CREDENTIALS),
				tries.refused(POS), 0, POS);
		EventLogEntry wrong = log.only("POS_ACCESS_REFUSED");
		assertEquals(EventImportance.NOTABLE, wrong.getImportance());
		assertEquals("Accès à la gestion refusé", EventCode.POS_ACCESS_REFUSED.getLabel());
		assertEquals("LOGIN", wrong.getSubjectType());
		assertEquals("11", wrong.getSubjectId());
		assertEquals("resp", wrong.getSubjectLabel());
		assertEquals(Long.valueOf(11), wrong.getUserId());
		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, wrong.getNewValue());
		assertEquals(Long.valueOf(31), wrong.getSessionId(), "where it happened: the cashier's session");
		assertNull(wrong.getBadgeOwnerId());
		assertNull(wrong.getAmount());
		assertEquals("Accès à la gestion refusé sur le poste de Karim Caissier (par mot de passe) : mot de passe incorrect"
				+ " pour Rim Responsable, depuis 192.168.1.20.", wrong.getDetails());

		String[][] byBadge = { { PosAccessRefusal.BADGE_REVOKED, "badge de Rim Responsable révoqué" },
				{ PosAccessRefusal.BADGE_EXPIRED, "badge de Rim Responsable expiré" },
				{ PosAccessRefusal.ACCOUNT_INACTIVE, "compte de Rim Responsable désactivé" } };
		int count = 1;
		for (String[] refused : byBadge) {
			events.refused(cashier, "BADGE", responsible, refusal(refused[0]), tries.refused(POS), 0, POS);
			EventLogEntry row = log.rows.get(log.rows.size() - 1);
			count++;
			assertEquals("POS_ACCESS_REFUSED", row.getCode());
			assertEquals(refused[0], row.getNewValue());
			assertEquals(Long.valueOf(11), row.getBadgeOwnerId(), "a known badge's owner");
			assertEquals("Accès à la gestion refusé sur le poste de Karim Caissier (par badge) : " + refused[1]
					+ ", depuis 192.168.1.20. " + count + "e refus de suite depuis ce poste.", row.getDetails());
			assertEquals(wrong.getGroupKey(), row.getGroupKey(), "one run, one group: one line on the Journal page");
		}

		tries.succeeded(POS);
		now = now.plusSeconds(30); // a run is named by its address and its first refusal's time
		events.refused(admin, "BADGE", cashier, refusal(PosAccessRefusal.CASHIER_ROLE), tries.refused(POS), 0, POS);
		EventLogEntry role = log.rows.get(log.rows.size() - 1);
		assertEquals("Accès à la gestion refusé sur le poste de Amal Admin (par badge) : Karim Caissier a un rôle de"
				+ " caissier (Caissier), depuis 192.168.1.20.", role.getDetails());
		assertNotEquals(wrong.getGroupKey(), role.getGroupKey(), "another run");
		assertNull(role.getSessionId(), "the POS machine's user has no session open");

		events.refused(admin, "PASSWORD", responsible, refusal(PosAccessRefusal.NO_ROLE), tries.refused(POS), 0, POS);
		assertEquals("Accès à la gestion refusé sur le poste de Amal Admin (par mot de passe) : Rim Responsable n'a aucun"
				+ " rôle, depuis 192.168.1.20. 2e refus de suite depuis ce poste.",
				log.rows.get(log.rows.size() - 1).getDetails());
	}

	@Test
	@DisplayName("A login or a badge that is nobody's: \"Identifiant inconnu\" / \"Badge inconnu\", no user, and what was"
			+ " typed or scanned in no column")
	void refusedNobody() throws Exception {
		events.refused(cashier, "PASSWORD", null, refusal(PosAccessRefusal.WRONG_CREDENTIALS), tries.refused(POS), 0, POS);
		events.refused(cashier, "BADGE", null, refusal(PosAccessRefusal.BADGE_UNKNOWN), tries.refused(POS), 0, POS);
		EventLogEntry login = log.rows.get(0);
		assertEquals("Identifiant inconnu", login.getSubjectLabel());
		assertNull(login.getSubjectId());
		assertNull(login.getUserId());
		assertNull(login.getUserLogin(), "nobody: not the POS machine's user either");
		assertNull(login.getUserName());
		assertEquals("Accès à la gestion refusé sur le poste de Karim Caissier (par mot de passe) : identifiant inconnu,"
				+ " depuis 192.168.1.20.", login.getDetails());

		EventLogEntry badge = log.rows.get(1);
		assertEquals("Badge inconnu", badge.getSubjectLabel());
		assertNull(badge.getUserLogin());
		assertNull(badge.getBadgeOwnerId());
		assertEquals("Accès à la gestion refusé sur le poste de Karim Caissier (par badge) : badge inconnu, depuis"
				+ " 192.168.1.20. 2e refus de suite depuis ce poste.", badge.getDetails());

		// the events class is never given the password, the login typed or the badge's code: nothing to leak
		for (Method method : PosAccessEvents.class.getDeclaredMethods()) {
			for (java.lang.reflect.Parameter parameter : method.getParameters()) {
				assertTrue(parameter.getType() != PosAccessRequest.class, method.getName());
			}
		}
	}

	@Test
	@DisplayName("The refusal that blocks the address is POS_ACCESS_BLOCKED (Alert), the run's count in the amount; each"
			+ " call refused during the block too, nobody named")
	void blocked() {
		PosAccessTries.Run run = null;
		for (int n = 1; n <= 4; n++) {
			run = tries.refused(POS);
			events.refused(cashier, "BADGE", null, refusal(PosAccessRefusal.BADGE_UNKNOWN), run, 0, POS);
		}
		run = tries.refused(POS);
		events.refused(cashier, "PASSWORD", responsible, refusal(PosAccessRefusal.WRONG_CREDENTIALS), run, 5, POS);

		assertEquals(4, log.all("POS_ACCESS_REFUSED").size());
		EventLogEntry fifth = log.only("POS_ACCESS_BLOCKED");
		assertEquals(EventImportance.ALERT, fifth.getImportance());
		assertEquals("Accès à la gestion bloqué", EventCode.POS_ACCESS_BLOCKED.getLabel());
		assertEquals(PosAccessRefusal.WRONG_CREDENTIALS, fifth.getNewValue(), "its own reason");
		assertEquals("resp", fifth.getUserLogin());
		assertEquals(Double.valueOf(5), fifth.getAmount());
		assertTrue(EventCode.amountIsCount("POS_ACCESS_BLOCKED"), "a count, never shown as money");
		assertEquals(log.rows.get(0).getGroupKey(), fifth.getGroupKey());
		assertEquals("Accès à la gestion refusé sur le poste de Karim Caissier (par mot de passe) : mot de passe incorrect"
				+ " pour Rim Responsable, depuis 192.168.1.20. 5e refus de suite depuis ce poste : accès bloqué 5 min.",
				fifth.getDetails());

		events.refusedWhileBlocked(cashier, "BADGE", tries.blocked(POS), 4, POS);
		EventLogEntry during = log.all("POS_ACCESS_BLOCKED").get(1);
		assertEquals(EventImportance.ALERT, during.getImportance());
		assertEquals(PosAccessRefusal.BLOCKED, during.getNewValue());
		assertEquals("Accès bloqué", during.getSubjectLabel());
		assertNull(during.getUserLogin(), "nothing was looked at: nobody is named");
		assertEquals(Double.valueOf(5), during.getAmount());
		assertEquals(fifth.getGroupKey(), during.getGroupKey());
		assertEquals(Long.valueOf(31), during.getSessionId());
		assertEquals("Accès à la gestion refusé sur le poste de Karim Caissier (par badge) : accès bloqué encore 4 min"
				+ " après 5 refus de suite, depuis 192.168.1.20.", during.getDetails());
	}

	@Test
	@DisplayName("The two refusals that are not counted: no group, the POS machine's user as the subject, nobody as the user")
	void uncounted() {
		events.refused(cashier, "PASSWORD", null, refusal(PosAccessRefusal.OFF_FOR_CASHIERS), null, 0, POS);
		events.refused(cashier, "BADGE", null, refusal(PosAccessRefusal.BADGE_NOT_ACCEPTED), null, 0, POS);
		EventLogEntry off = log.rows.get(0);
		assertEquals("POS_ACCESS_REFUSED", off.getCode());
		assertNull(off.getGroupKey());
		assertEquals("caissier1", off.getSubjectLabel());
		assertNull(off.getUserLogin());
		assertEquals("Accès à la gestion refusé sur le poste de Karim Caissier (par mot de passe) : l'accès n'est pas"
				+ " ouvert sur les postes des caissiers, depuis 192.168.1.20.", off.getDetails());
		assertEquals("Accès à la gestion refusé sur le poste de Karim Caissier (par badge) : le badge n'est pas accepté"
				+ " (mot de passe seulement), depuis 192.168.1.20.", log.rows.get(1).getDetails());
	}

	@Test
	@DisplayName("The module off: no event, and the session is not even looked up; a failing lookup never stops an event")
	void offAndFailures() {
		log.on = false;
		events.sameUser(admin, "PASSWORD", POS);
		events.visitStarted(responsible, cashier, "BADGE", POS);
		events.visitEnded(responsible, cashier, "caissier1", "BADGE", "MANUAL", 3L, POS);
		events.refused(cashier, "BADGE", null, refusal(PosAccessRefusal.BADGE_UNKNOWN), tries.refused(POS), 0, POS);
		events.refusedWhileBlocked(cashier, "BADGE", tries.refused(POS), 5, POS);
		assertTrue(log.rows.isEmpty());
		assertEquals(0, lookups);

		log.on = true;
		PosAccessEvents failing = new PosAccessEvents(log.eventLog(), user -> {
			throw new IllegalStateException("database down");
		});
		failing.visitStarted(responsible, cashier, "PASSWORD", POS);
		assertEquals("Visite de gestion : Rim Responsable (Responsable) entre par mot de passe sur le poste de"
				+ " Karim Caissier, depuis 192.168.1.20.", log.only("POS_VISIT_STARTED").getDetails());

		// a value missing (no user at all) is one WARN, never an exception for the caller
		events.visitStarted(null, cashier, "PASSWORD", POS);
		assertEquals(1, log.rows.size());
	}
}
