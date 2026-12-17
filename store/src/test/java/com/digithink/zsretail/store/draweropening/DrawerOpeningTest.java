package com.digithink.zsretail.store.draweropening;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.core.support.TestModes;
import com.digithink.zsretail.store.controller.CashierSessionAPI;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;

/**
 * 3.9.0, the button "Ouvrir le tiroir": each click one event and one slip, the event first; nothing to print without its
 * event, with the button off, or for who may not be in the popup. "Caisse 1" is at 10.0.0.1, the session is its.
 */
class DrawerOpeningTest {

	private static final String TILL = "10.0.0.1";
	private static final String OFFICE = "10.0.0.50";

	private final InMemoryEventLog log = new InMemoryEventLog();
	private final UserAccount amira = user(1L, "Amira");
	private final UserAccount karim = user(2L, "Karim");
	private final CashierSession session = new CashierSession();
	private final PosMachine till = new PosMachine();
	private String setting = "true";
	private boolean sessionHasMachine = true;
	private boolean mayVerify = true;

	@BeforeEach
	void session() {
		till.setId(10L);
		till.setName("Caisse 1");
		session.setId(7L);
		session.setSessionNumber("SESSION7");
		session.setCashier(amira);
		session.setStatus(SessionStatus.OPENED);
	}

	private static UserAccount user(Long id, String name) {
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername(name.toLowerCase());
		user.setFullName(name);
		return user;
	}

	private DrawerOpenButton button(boolean eventLog) {
		return new DrawerOpenButton(proxy(GeneralSetupRepository.class, (m, a) -> {
			if (!"findByCode".equals(m)) {
				return UNHANDLED;
			}
			GeneralSetup row = new GeneralSetup();
			row.setValeur(setting);
			return AppConfigAPI.DRAWER_OPEN_BUTTON.equals(a[0]) && setting != null ? Optional.of(row) : Optional.empty();
		}), TestModes.of(new MockEnvironment().withProperty("eventlog.enabled", String.valueOf(eventLog))));
	}

	private ResponseEntity<?> click(Long sessionId, Object from, UserAccount user, String address, boolean eventLog) {
		SessionPosMachineService machines = new SessionPosMachineService(null, null, null, null) {
			@Override
			public Optional<PosMachine> machineAt(String remoteAddress) {
				return TILL.equals(remoteAddress) ? Optional.of(till) : Optional.empty();
			}

			@Override
			public Optional<PosMachine> machineOf(Long id) {
				return sessionHasMachine ? Optional.of(till) : Optional.empty();
			}
		};
		DrawerOpening opening = new DrawerOpening(button(eventLog), proxy(CashierSessionRepository.class,
				(m, a) -> "findById".equals(m) ? (a[0].equals(7L) ? Optional.of(session) : Optional.empty()) : UNHANDLED),
				machines, log.eventLog());
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr(address);
		return new DrawerOpeningAPI(opening, new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return user;
			}

			@Override
			public boolean currentUserHasPermission(String key) {
				return mayVerify && CashierSessionAPI.SESSIONS_PERMISSION.equals(key);
			}
		}).open(sessionId, Collections.singletonMap("from", from), request);
	}

	private void refused(int status, String code, ResponseEntity<?> answer) {
		assertEquals(status, answer.getStatusCodeValue());
		assertEquals(code, ((Map<?, ?>) answer.getBody()).get("code"));
		assertTrue(log.rows.isEmpty(), "nothing recorded, nothing to print: " + log.codes());
	}

	@Test
	@DisplayName("Closing: the holder's click is one event (who, when, the POS machine, the session, from where) and one slip;"
			+ " a second click a second of each; no right needed")
	void closing() {
		mayVerify = false;
		ResponseEntity<?> answer = click(7L, "CLOSING", amira, TILL, true);
		assertEquals(200, answer.getStatusCodeValue());
		DrawerOpeningSlip slip = (DrawerOpeningSlip) answer.getBody();
		assertEquals("Amira", slip.getUserName());
		assertEquals("SESSION7", slip.getSessionNumber());
		assertEquals("Caisse 1", slip.getPosMachineName());
		EventLogEntry event = log.only("CASH_DRAWER_OPENED");
		assertEquals(1L, event.getUserId());
		assertEquals(7L, event.getSessionId());
		assertEquals("SESSION7", event.getSessionNumber());
		assertEquals("Caisse 1", event.getPosMachineName());
		assertEquals("fermeture de la session", event.getNewValue());
		assertEquals(TILL, event.getClientAddress());
		assertEquals(200, click(7L, "CLOSING", amira, TILL, true).getStatusCodeValue());
		assertEquals(2, log.all("CASH_DRAWER_OPENED").size());
		assertEquals(SessionStatus.OPENED, session.getStatus(), "the session is not touched");
	}

	@Test
	@DisplayName("The count of a change of cashier: the holder only, as the closing; the event says \"passation de caisse\"")
	void cashierChange() {
		mayVerify = false;
		refused(409, "DRAWER_BUTTON_NOT_YOUR_SESSION", click(7L, "CASHIER_CHANGE", karim, TILL, true));
		session.setStatus(SessionStatus.CLOSED);
		refused(409, "DRAWER_BUTTON_NOT_YOUR_SESSION", click(7L, "CASHIER_CHANGE", amira, TILL, true));
		session.setStatus(SessionStatus.OPENED);
		session.setCashier(null);
		refused(409, "DRAWER_BUTTON_NOT_YOUR_SESSION", click(7L, "CASHIER_CHANGE", amira, TILL, true));
		session.setCashier(amira);
		assertEquals(200, click(7L, "CASHIER_CHANGE", amira, TILL, true).getStatusCodeValue());
		EventLogEntry event = log.only("CASH_DRAWER_OPENED");
		assertEquals("passation de caisse", event.getNewValue());
		assertTrue(event.getDetails().contains("(passation de caisse) sur le poste « Caisse 1 »"), event.getDetails());
	}

	@Test
	@DisplayName("Clôture from an office PC: the session's POS machine, and the details say the PC is not one")
	void finalClosing() {
		session.setStatus(SessionStatus.CLOSED);
		DrawerOpeningSlip slip = (DrawerOpeningSlip) click(7L, "FINAL_CLOSING", karim, OFFICE, true).getBody();
		assertEquals("Karim", slip.getUserName());
		assertEquals("Caisse 1", slip.getPosMachineName());
		EventLogEntry event = log.only("CASH_DRAWER_OPENED");
		assertEquals("clôture de la session", event.getNewValue());
		assertTrue(event.getDetails().contains("n'est pas un poste de caisse (" + OFFICE + ")"), event.getDetails());

		sessionHasMachine = false;
		assertNull(((DrawerOpeningSlip) click(7L, "FINAL_CLOSING", karim, OFFICE, true).getBody()).getPosMachineName());
	}

	@Test
	@DisplayName("Who is not in the popup: not the holder, an open session at the clôture, a finished one, without the"
			+ " Sessions' right; an unknown session or place")
	void refusedCases() {
		refused(409, "DRAWER_BUTTON_NOT_YOUR_SESSION", click(7L, "CLOSING", karim, TILL, true));
		refused(409, "DRAWER_BUTTON_NOT_WAITING", click(7L, "FINAL_CLOSING", karim, TILL, true));
		session.setCashier(null);
		refused(409, "DRAWER_BUTTON_NOT_YOUR_SESSION", click(7L, "CLOSING", amira, TILL, true));
		session.setCashier(amira);
		session.setStatus(SessionStatus.CLOSED);
		refused(409, "DRAWER_BUTTON_NOT_YOUR_SESSION", click(7L, "CLOSING", amira, TILL, true));
		mayVerify = false;
		refused(403, null, click(7L, "FINAL_CLOSING", amira, TILL, true));
		mayVerify = true;
		session.setStatus(SessionStatus.TERMINATED);
		refused(409, "DRAWER_BUTTON_NOT_WAITING", click(7L, "FINAL_CLOSING", karim, TILL, true));
		refused(404, null, click(8L, "CLOSING", amira, TILL, true));
		refused(400, null, click(7L, "POS", amira, TILL, true));
		refused(400, null, click(7L, null, amira, TILL, true));
	}

	@Test
	@DisplayName("Off (the default, no row, the event log off): refused, nothing recorded")
	void off() {
		setting = "false";
		refused(409, "DRAWER_BUTTON_OFF", click(7L, "CLOSING", amira, TILL, true));
		setting = null;
		refused(409, "DRAWER_BUTTON_OFF", click(7L, "CLOSING", amira, TILL, true));
		setting = "true";
		refused(409, "DRAWER_BUTTON_OFF", click(7L, "CLOSING", amira, TILL, false));
	}

	@Test
	@DisplayName("The event cannot be recorded: no slip, so nothing is printed")
	void notRecorded() {
		log.on = false;
		refused(409, "DRAWER_OPENING_NOT_RECORDED", click(7L, "CLOSING", amira, TILL, true));
	}

	@Test
	@DisplayName("General setup: turned on only where the event log is written; off, and any other setting, always accepted")
	void settingCheck() {
		DrawerRuleException refusal = assertThrows(DrawerRuleException.class,
				() -> button(false).check(AppConfigAPI.DRAWER_OPEN_BUTTON, "true"));
		assertEquals("DRAWER_BUTTON_NEEDS_EVENT_LOG", refusal.body().get("code"));
		assertDoesNotThrow(() -> button(false).check(AppConfigAPI.DRAWER_OPEN_BUTTON, "false"));
		assertDoesNotThrow(() -> button(false).check("OTHER", "true"));
		assertDoesNotThrow(() -> button(true).check(AppConfigAPI.DRAWER_OPEN_BUTTON, "true"));
		assertTrue(button(true).on());
		assertFalse(button(false).on());
	}
}
