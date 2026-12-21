package com.digithink.zsretail.store.cashcount;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.store.cashcount.controller.CashDenominationAPI;
import com.digithink.zsretail.store.cashcount.model.CashCountDetail;
import com.digithink.zsretail.store.cashcount.model.CashDenomination;
import com.digithink.zsretail.store.cashcount.repository.CashCountDetailRepository;
import com.digithink.zsretail.store.cashcount.repository.CashDenominationRepository;
import com.digithink.zsretail.store.cashcount.service.CashCountDetails;
import com.digithink.zsretail.store.cashcount.service.CashDenominations;
import com.digithink.zsretail.store.cashcount.service.CashDenominations.Line;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;
import com.digithink.zsretail.store.cashierchange.model.DrawerCount;
import com.digithink.zsretail.store.controller.CashierSessionAPI;
import com.digithink.zsretail.store.dto.SessionCloseTicketDTO;
import com.digithink.zsretail.store.erp.repository.PaymentHeaderRepository;
import com.digithink.zsretail.store.model.SessionCashCount;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;
import com.digithink.zsretail.store.repository.SessionCashCountRepository;
import com.digithink.zsretail.store.service.CashierSessionService;
import com.digithink.zsretail.store.service.SessionAmounts;
import com.digithink.zsretail.store.service.SessionCashCountService;
import com.digithink.zsretail.store.support.InMemoryCashierChanges;
import com.digithink.zsretail.store.support.InMemoryExpectedCash;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.11.0, cash counted by notes and coins (docs/modules/cash-count.md): the default list, the setting, the list's changes
 * and its event, then the detail of the cashier's closing and of the final closing, through the real POST
 * /cashier-session/close and /verify and the real service over in-memory tables, and what the session's details tell of them.
 */
class CashCountTest {

	private static final String BY_NOTES = "NOTES_AND_COINS";

	private final List<CashDenomination> list = new ArrayList<>();
	private final List<CashCountDetail> details = new ArrayList<>();
	private final List<SessionCashCount> counts = new ArrayList<>();
	private final Map<String, String> settings = new HashMap<>();
	private final InMemoryEventLog events = new InMemoryEventLog();
	private final CashierSession session = new CashierSession();
	private final PaymentMethod cash = new PaymentMethod();
	private final PaymentMethod card = new PaymentMethod();
	private final UserAccount amira = new UserAccount();
	private final ObjectMapper json = new ObjectMapper();
	private final Set<String> rights = new HashSet<>();
	private final InMemoryCashierChanges changes = new InMemoryCashierChanges();
	private boolean allowed = true;
	private int sessionSaves;
	private CashDenominations denominations;
	private CashCountDetails cashCountDetails;
	private MockMvc mvc;

	@BeforeEach
	void setUp() throws Exception {
		amira.setId(1L);
		amira.setUsername("amira");
		cash.setId(1L);
		cash.setCode("ESP");
		cash.setType(PaymentMethodType.CLIENT_ESPECES);
		card.setId(2L);
		card.setCode("CB");
		session.setId(7L);
		session.setSessionNumber("S7");
		session.setCashier(amira);
		session.setOpeningCash(100.0);
		session.setStatus(SessionStatus.OPENED);
		settings.put("ENABLE_CASH_DISCREPANCY_CHECK", "false");

		CashDenominationRepository lines = proxy(CashDenominationRepository.class, (m, a) -> {
			switch (m) {
				case "count":
					return (long) list.size();
				case "findAllByOrderByDisplayOrderAscIdAsc":
					return list.stream().sorted(Comparator.comparingInt(CashDenomination::getDisplayOrder))
							.collect(Collectors.toList());
				case "save":
					if (list.stream().noneMatch(l -> l == a[0])) {
						list.add((CashDenomination) a[0]);
					}
					return a[0];
				default:
					return UNHANDLED;
			}
		});
		GeneralSetupRepository setups = proxy(GeneralSetupRepository.class, (m, a) -> {
			if (!"findByCode".equals(m)) return UNHANDLED;
			if (!settings.containsKey(a[0])) return Optional.empty();
			GeneralSetup row = new GeneralSetup();
			row.setCode((String) a[0]);
			row.setValeur(settings.get(a[0]));
			return Optional.of(row);
		});
		denominations = new CashDenominations(lines, setups);
		set(denominations, CashDenominations.class, "eventLog", events.eventLog());
		CashCountDetails cashCountDetails = new CashCountDetails(proxy(CashCountDetailRepository.class, (m, a) -> {
			if ("findBySessionIdOrderByIdAsc".equals(m)) return new ArrayList<>(details);
			if (!"save".equals(m)) return UNHANDLED;
			details.add((CashCountDetail) a[0]);
			return a[0];
		}), denominations);

		CurrentUserProvider users = new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return amira;
			}

			@Override
			public String getCurrentUserName() {
				return "amira";
			}

			@Override
			public boolean currentUserHasPermission(String key) {
				return allowed && "read:admin-general-setup".equals(key) || rights.contains(key);
			}
		};
		SalesHeaderRepository sales = proxy(SalesHeaderRepository.class,
				(m, a) -> m.startsWith("findByCashierSession") ? new ArrayList<>() : UNHANDLED);
		PaymentRepository payments = proxy(PaymentRepository.class,
				(m, a) -> m.startsWith("findByCashierSession") ? new ArrayList<>() : UNHANDLED);
		ReturnHeaderRepository returns = proxy(ReturnHeaderRepository.class,
				(m, a) -> m.startsWith("findByCashierSession") ? new ArrayList<>() : UNHANDLED);
		CashierSessionService service = new CashierSessionService() {
			@Override
			public Optional<CashierSession> getCurrentOpenSession(UserAccount user) {
				return session.getStatus() == SessionStatus.OPENED ? Optional.of(session) : Optional.empty();
			}

			@Override
			public SessionCloseTicketDTO getSessionCloseTicketData(Long sessionId) {
				return new SessionCloseTicketDTO();
			}
		};
		set(service, CashierSessionService.class, "cashierSessionRepository", proxy(CashierSessionRepository.class, (m, a) -> {
			if (m.startsWith("findById")) return Optional.of(session);
			if (!"save".equals(m)) return UNHANDLED;
			sessionSaves++;
			return a[0];
		}));
		set(service, CashierSessionService.class, "salesHeaderRepository", sales);
		set(service, CashierSessionService.class, "paymentRepository", payments);
		set(service, CashierSessionService.class, "returnHeaderRepository", returns);
		set(service, CashierSessionService.class, "expectedCashSums", InMemoryExpectedCash.over(sales, payments, returns));
		set(service, CashierSessionService.class, "generalSetupRepository", setups);
		set(service, CashierSessionService.class, "paymentMethodRepository", proxy(PaymentMethodRepository.class, (m, a) -> {
			List<PaymentMethod> all = Arrays.asList(cash, card);
			if ("findByType".equals(m)) return a[0] == PaymentMethodType.CLIENT_ESPECES ? Optional.of(cash) : Optional.empty();
			if ("findById".equals(m)) return all.stream().filter(p -> p.getId().equals(a[0])).findFirst();
			if ("findByCode".equals(m)) return all.stream().filter(p -> p.getCode().equals(a[0])).findFirst();
			return UNHANDLED;
		}));
		set(service, CashierSessionService.class, "sessionCashCountRepository", proxy(SessionCashCountRepository.class,
				(m, a) -> {
					if ("findByCashierSession".equals(m)) return new ArrayList<>(counts);
					if (!"save".equals(m)) return UNHANDLED;
					counts.add((SessionCashCount) a[0]);
					return a[0];
				}));
		set(service, CashierSessionService.class, "sessionCashCountService", new SessionCashCountService() {
			@Override
			public SessionCashCount save(SessionCashCount count) {
				counts.add(count);
				return count;
			}
		});
		set(service, CashierSessionService.class, "cashCountDetails", cashCountDetails);
		this.cashCountDetails = cashCountDetails;
		// what the session's details read besides
		set(service, CashierSessionService.class, "paymentHeaderRepository", proxy(PaymentHeaderRepository.class,
				(m, a) -> "findByCashierSession".equals(m) ? new ArrayList<>() : UNHANDLED));
		set(service, CashierSessionService.class, "scannedTicketPaymentRepository", proxy(ScannedTicketPaymentRepository.class,
				(m, a) -> "findByCashierSession".equals(m) ? new ArrayList<>() : UNHANDLED));
		set(service, CashierSessionService.class, "sessionPosMachineService", new SessionPosMachineService(null, null, null, null) {
			@Override
			public String nameOf(Long sessionId) {
				return "Caisse 1";
			}
		});
		set(service, CashierSessionService.class, "sessionCashiers", changes.cashiers);
		set(service, _BaseService.class, "currentUserProvider", users);
		CashierSessionAPI api = new CashierSessionAPI();
		set(api, _BaseController.class, "service", service);
		set(api, CashierSessionAPI.class, "currentUserProvider", users);
		mvc = MockMvcBuilders.standaloneSetup(api, new CashDenominationAPI(denominations, users)).build();
		denominations.fillWhenEmpty();
	}

	private static void set(Object target, Class<?> owner, String field, Object value) throws Exception {
		Field f = owner.getDeclaredField(field);
		f.setAccessible(true);
		f.set(target, value);
	}

	private static Map<String, Object> map(Object... values) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < values.length; i += 2) {
			map.put((String) values[i], values[i + 1]);
		}
		return map;
	}

	private static Map<String, Object> line(String type, Object value, Object quantity) {
		return map("type", type, "value", value, "quantity", quantity);
	}

	private MockHttpServletResponse send(MockHttpServletRequestBuilder request, Object body) throws Exception {
		return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(body))).andReturn().getResponse();
	}

	/** The cashier closes: this cash, 40.500 on the card, this detail (null: the field is not sent). */
	private MockHttpServletResponse close(double cashCounted, Object detail) throws Exception {
		Map<String, Object> body = map("cashCountLines", Arrays.asList(
				map("denominationValue", cashCounted, "quantity", 1, "paymentMethodId", 1),
				map("denominationValue", 40.5, "quantity", 1, "paymentMethodId", 2)));
		if (detail != null) {
			body.put("cashCountDetail", detail);
		}
		return send(MockMvcRequestBuilders.post("/cashier-session/close"), body);
	}

	/** The responsible's final closing: this cash, 40.500 on the card, everything taken from the drawer. */
	private MockHttpServletResponse verify(double cashCounted, Object detail) throws Exception {
		session.setStatus(SessionStatus.CLOSED);
		Map<String, Object> body = map("sessionId", 7, "responsibleClosureCash", cashCounted + 40.5, "paymentDetails",
				Arrays.asList(map("code", "ESP", "amount", cashCounted), map("code", "CB", "amount", 40.5)),
				"drawerWithdrawal", map("choice", "ALL"));
		if (detail != null) {
			body.put("cashCountDetail", detail);
		}
		return send(MockMvcRequestBuilders.post("/cashier-session/verify"), body);
	}

	private List<String> kept() {
		return details.stream().map(d -> d.getStep() + " " + d.getType() + " " + d.getFaceValue() + " x" + d.getQuantity())
				.collect(Collectors.toList());
	}

	private List<String> rows() {
		return counts.stream().map(c -> c.getCounterType() + " "
				+ (c.getPaymentMethod() == null ? "-" : c.getPaymentMethod().getCode()) + " " + c.getLineTotal())
				.collect(Collectors.toList());
	}

	private String shown() {
		return denominations.list().stream().map(l -> l.type.charAt(0) + l.value.stripTrailingZeros().toPlainString()
				+ (l.active ? "" : "-")).collect(Collectors.joining(" "));
	}

	private static Line wanted(String type, String value, Boolean active) {
		return new Line(type, new BigDecimal(value), active);
	}

	// ─── The list and the setting (B1) ───────────────────────────────

	@Test
	@DisplayName("The default list: four notes, nine coins, 0.020 and 0.010 off; a second start changes nothing")
	void defaults() {
		assertEquals("N50 N20 N10 N5 C5 C2 C1 C0.5 C0.2 C0.1 C0.05 C0.02- C0.01-", shown());
		assertEquals(11, denominations.activeDenominations().size());
		list.get(0).setActive(false);
		denominations.fillWhenEmpty();
		assertEquals(13, list.size());
		assertTrue(shown().startsWith("N50- "));
		assertTrue(events.rows.isEmpty());
	}

	@Test
	@DisplayName("General setup: one of the two choices; NOTES_AND_COINS refused without an active line; another setting ignored")
	void setting() {
		denominations.check(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		denominations.check(AppConfigAPI.CASH_COUNT_INPUT, "TOTAL");
		denominations.check("POS_SHOW_STOCK", "whatever");
		for (String wrong : new String[] { null, "", "COINS" }) {
			assertEquals("CASH_COUNT_INPUT_INVALID", assertThrows(CashCountRefusal.class,
					() -> denominations.check(AppConfigAPI.CASH_COUNT_INPUT, wrong)).getCode());
		}
		list.forEach(l -> l.setActive(false));
		assertEquals("CASH_COUNT_NO_ACTIVE_DENOMINATION", assertThrows(CashCountRefusal.class,
				() -> denominations.check(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES)).getCode());
		denominations.check(AppConfigAPI.CASH_COUNT_INPUT, "TOTAL");
	}

	@Test
	@DisplayName("PUT: a line off, another on, one added, in one event; the lines not sent stay, after the others; the same list"
			+ " again: no event")
	void change() throws Exception {
		MockHttpServletResponse answer = send(MockMvcRequestBuilders.put("/cash-denominations"), Arrays.asList(
				map("type", "NOTE", "value", 50, "active", true), map("type", "NOTE", "value", 20),
				map("type", "NOTE", "value", 10), map("type", "NOTE", "value", 5, "active", false),
				map("type", "COIN", "value", 0.02, "active", true), map("type", "COIN", "value", 0.25)));
		assertEquals(200, answer.getStatus(), answer.getContentAsString());
		assertEquals("N50 N20 N10 N5- C0.02 C0.25 C5 C2 C1 C0.5 C0.2 C0.1 C0.05 C0.01-", shown());
		EventLogEntry event = events.only("CASH_DENOMINATIONS_CHANGED");
		assertEquals("Billets et pièces : Billet 5 désactivé ; Pièce 0,020 activée ; Pièce 0,250 ajoutée ; ordre changé.",
				event.getDetails());
		assertTrue(event.getOldValue().startsWith("Billets 50, 20, 10, 5 ; pièces 5, 2, 1, 0,500"), event.getOldValue());
		assertTrue(event.getNewValue().startsWith("Billets 50, 20, 10 ; pièces 0,020, 0,250, 5"), event.getNewValue());

		denominations.change(denominations.list(), "amira");
		assertEquals(1, events.rows.size());
	}

	@Test
	@DisplayName("PUT refused: without the right 403; a wrong line, one twice, the last active one while the mode is on: 400")
	void changeRefused() throws Exception {
		allowed = false;
		MockHttpServletResponse forbidden = send(MockMvcRequestBuilders.put("/cash-denominations"), Collections.emptyList());
		assertEquals(403, forbidden.getStatus());
		assertTrue(forbidden.getContentAsString().contains("CASH_DENOMINATIONS_FORBIDDEN"));
		assertEquals(200, mvc.perform(MockMvcRequestBuilders.get("/cash-denominations")).andReturn().getResponse().getStatus());
		allowed = true;

		for (Line wrong : new Line[] { wanted("PAPER", "5", true), wanted("COIN", "0", true), wanted("COIN", "-1", true),
				wanted("COIN", "0.0005", true), wanted("NOTE", "10000000", true), new Line("COIN", null, true), null }) {
			assertEquals("CASH_DENOMINATION_INVALID", assertThrows(CashCountRefusal.class,
					() -> denominations.change(Collections.singletonList(wrong), "amira")).getCode());
		}
		assertEquals("CASH_DENOMINATION_TWICE", assertThrows(CashCountRefusal.class, () -> denominations.change(
				Arrays.asList(wanted("COIN", "0.1", true), wanted("COIN", "0.100", true)), "amira")).getCode());
		assertEquals(13, list.size());

		List<Line> allOff = denominations.list();
		allOff.forEach(l -> l.active = false);
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		MockHttpServletResponse last = send(MockMvcRequestBuilders.put("/cash-denominations"), allOff);
		assertEquals(400, last.getStatus());
		assertTrue(last.getContentAsString().contains("CASH_COUNT_NO_ACTIVE_DENOMINATION"));
		assertEquals(11, denominations.activeDenominations().size());
		assertTrue(events.rows.isEmpty());

		settings.put(AppConfigAPI.CASH_COUNT_INPUT, "TOTAL");
		denominations.change(allOff, "amira");
		assertTrue(denominations.activeDenominations().isEmpty());
	}

	// ─── The session's details (B4) ──────────────────────────────────

	/** Amira counts 60 and gives the drawer to Sami, who gives it back with a count of 50 typed as a total. */
	private void twoPassations() throws Exception {
		UserAccount sami = new UserAccount();
		sami.setId(2L);
		sami.setUsername("sami");
		LocalDateTime at = LocalDateTime.of(2026, 12, 21, 10, 0);
		changes.lines.add(CashierChange.take(session, amira, amira, at, null));
		changes.lines.add(CashierChange.change(session, amira, sami, sami, at.plusHours(1),
				DrawerCount.counted(60, 100, amira, amira)));
		changes.lines.add(CashierChange.change(session, sami, amira, amira, at.plusHours(2),
				DrawerCount.counted(50, 60, sami, sami)));
		for (int i = 0; i < 3; i++) {
			set(changes.lines.get(i), CashierChange.class, "id", 20L + i);
		}
		cashCountDetails.saveChange(changes.lines.get(1), cashCountDetails.check(Arrays.asList(line("NOTE", 50, 1),
				line("COIN", 5, 2)), 60));
	}

	/** The details as sent to a user of the Sessions page, with "Voir montants session" or not. */
	private JsonNode sessionDetails(boolean amounts) throws Exception {
		rights.clear();
		rights.add("read:admin-sessions-history");
		if (amounts) {
			rights.add(SessionAmounts.PERMISSION);
		}
		MockHttpServletResponse answer = mvc.perform(MockMvcRequestBuilders.get("/cashier-session/7/details")
				.accept(MediaType.APPLICATION_JSON)).andReturn().getResponse();
		assertEquals(200, answer.getStatus(), answer.getContentAsString());
		return json.readTree(answer.getContentAsString());
	}

	private static String shown(JsonNode detail) {
		List<String> lines = new ArrayList<>();
		detail.forEach(l -> lines.add(l.get("type").asText() + " " + l.get("value").asDouble() + " x" + l.get("quantity").asInt()));
		return String.join(", ", lines);
	}

	@Test
	@DisplayName("The session's details: the detail of the closing, of the final closing and of each passation counted so, each on"
			+ " its own; nothing beside a total")
	void shownInTheDetails() throws Exception {
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		twoPassations();
		JsonNode open = sessionDetails(true);
		assertFalse(open.has("cashCountDetail"), "no closing yet");
		assertEquals(200, close(70, Arrays.asList(line("NOTE", 20, 3), line("NOTE", 10, 1))).getStatus());
		assertEquals(1, sessionDetails(true).get("cashCountDetail").size(), "the closing alone");
		assertEquals(200, verify(70.1, Arrays.asList(line("NOTE", 50, 1), line("NOTE", 20, 1), line("COIN", 0.1, 1))).getStatus());

		JsonNode all = sessionDetails(true);
		assertEquals("NOTE 20.0 x3, NOTE 10.0 x1", shown(all.get("cashCountDetail").get("closing")));
		assertEquals("NOTE 50.0 x1, NOTE 20.0 x1, COIN 0.1 x1", shown(all.get("cashCountDetail").get("finalClosing")));
		JsonNode lines = all.get("sessionCashiers").get("changes");
		assertFalse(lines.get(0).has("cashCountDetail"));
		assertEquals("NOTE 50.0 x1, COIN 5.0 x2", shown(lines.get(1).get("cashCountDetail")));
		assertEquals(60.0, lines.get(1).get("countedCash").asDouble());
		assertFalse(lines.get(2).has("cashCountDetail"), "a total typed");
		assertFalse(lines.get(1).has("id"));
	}

	@Test
	@DisplayName("Without \"Voir montants session\": no detail of any count until the clôture, so the cashier's tells nothing to"
			+ " who will count after them; all of it once finally closed")
	void hiddenInTheDetails() throws Exception {
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		twoPassations();
		for (SessionStatus status : new SessionStatus[] { SessionStatus.OPENED, SessionStatus.CLOSED }) {
			if (status == SessionStatus.CLOSED) {
				assertEquals(200, close(70, Arrays.asList(line("NOTE", 20, 3), line("NOTE", 10, 1))).getStatus());
			}
			assertEquals(status, session.getStatus());
			JsonNode blind = sessionDetails(false);
			assertTrue(blind.get("amountsHidden").asBoolean());
			assertFalse(blind.toString().contains("cashCountDetail"), blind.toString());
			assertFalse(blind.toString().contains("\"quantity\""), blind.toString());
			assertEquals("COUNTED", blind.get("sessionCashiers").get("changes").get(1).get("countState").asText());
			assertTrue(sessionDetails(true).toString().contains("cashCountDetail"));
		}
		assertEquals(200, verify(70, Collections.singletonList(line("NOTE", 10, 7))).getStatus());
		assertEquals(sessionDetails(true), sessionDetails(false));
		assertEquals(2, sessionDetails(false).get("cashCountDetail").size());
	}

	@Test
	@DisplayName("Totals typed: the details have nothing more than before; a detail kept stays shown after the store goes back to"
			+ " totals")
	void detailsOfATotal() throws Exception {
		assertEquals(200, close(70, null).getStatus());
		assertEquals(200, verify(70, null).getStatus());
		assertFalse(sessionDetails(true).toString().contains("cashCountDetail"));
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		counts.clear(); // another session's clôture
		assertEquals(200, verify(50, Collections.singletonList(line("NOTE", 50, 1))).getStatus());
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, "TOTAL");
		assertEquals("NOTE 50.0 x1", shown(sessionDetails(true).get("cashCountDetail").get("finalClosing")));
	}

	// ─── The closing and the final closing (B2) ──────────────────────

	@Test
	@DisplayName("Closing by notes and coins: the detail kept beside the amount, whose rows are those of before; a line of 0 is"
			+ " not kept; 3 x 0.100 is 0.300")
	void closing() throws Exception {
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		MockHttpServletResponse answer = close(155.3, Arrays.asList(line("NOTE", 50, 3), line("NOTE", 20, 0),
				line("COIN", 5, 1), line("COIN", 0.1, 3)));
		assertEquals(200, answer.getStatus(), answer.getContentAsString());
		assertEquals(Arrays.asList("CLOSING NOTE 50.000 x3", "CLOSING COIN 5.000 x1", "CLOSING COIN 0.100 x3"), kept());
		assertEquals(Arrays.asList("POS_USER ESP 155.3", "POS_USER CB 40.5"), rows());
		assertEquals(195.8, session.getPosUserClosureCash(), 1e-9);
		assertEquals(SessionStatus.CLOSED, session.getStatus());
	}

	@Test
	@DisplayName("Final closing by notes and coins: checked against the cash alone, the detail kept beside the rows of before")
	void finalClosing() throws Exception {
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		MockHttpServletResponse answer = verify(60.05, Arrays.asList(line("NOTE", 20, 3), line("COIN", "0.050", 1)));
		assertEquals(200, answer.getStatus(), answer.getContentAsString());
		assertEquals(Arrays.asList("FINAL_CLOSING NOTE 20.000 x3", "FINAL_CLOSING COIN 0.050 x1"), kept());
		assertEquals(Arrays.asList("RESPONSIBLE - 60.05", "RESPONSIBLE CB 40.5"), rows());
		assertEquals(100.55, session.getResponsibleClosureCash(), 1e-9);
		assertEquals(SessionStatus.TERMINATED, session.getStatus());
	}

	@Test
	@DisplayName("A detail that does not add up to the cash is refused at both, one millime being enough, and nothing is saved")
	void totalDiffers() throws Exception {
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		MockHttpServletResponse closing = close(100.001, Collections.singletonList(line("NOTE", 50, 2)));
		assertEquals(400, closing.getStatus());
		assertEquals("CASH_COUNT_DETAIL_TOTAL_DIFFERS", json.readTree(closing.getContentAsString()).get("code").asText());
		assertEquals("100.000", json.readTree(closing.getContentAsString()).get("params").get("detail").asText());
		assertEquals("100.001", json.readTree(closing.getContentAsString()).get("params").get("counted").asText());
		assertEquals(SessionStatus.OPENED, session.getStatus());

		// the card's 40.500 is not cash
		MockHttpServletResponse last = verify(60.0, Arrays.asList(line("NOTE", 50, 2), line("COIN", 0.5, 1)));
		assertEquals(400, last.getStatus());
		assertTrue(last.getContentAsString().contains("CASH_COUNT_DETAIL_TOTAL_DIFFERS"));
		assertEquals(SessionStatus.CLOSED, session.getStatus());
		assertEquals(0, sessionSaves);
		assertTrue(counts.isEmpty() && details.isEmpty());
	}

	@Test
	@DisplayName("A detail that cannot be read is refused: not a list, an unknown note, one twice, a quantity not whole or"
			+ " negative")
	void invalidDetail() throws Exception {
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		for (Object wrong : new Object[] { "50", Arrays.asList("50"), Arrays.asList(line("NOTE", 3, 1)),
				Arrays.asList(line("PAPER", 50, 1)), Arrays.asList(line("NOTE", 50, 1), line("NOTE", "50.000", 1)),
				Arrays.asList(line("NOTE", 50, 1.5)), Arrays.asList(line("NOTE", 50, -1)), Arrays.asList(line("NOTE", 50, null)),
				Arrays.asList(line("NOTE", 50, 1e30)) }) {
			MockHttpServletResponse answer = close(50, wrong);
			assertEquals(400, answer.getStatus(), String.valueOf(wrong));
			assertTrue(answer.getContentAsString().contains("CASH_COUNT_DETAIL_INVALID"), answer.getContentAsString());
		}
		assertEquals(0, sessionSaves);
	}

	@Test
	@DisplayName("A coin switched off since the till was loaded is still accepted")
	void lineSwitchedOff() throws Exception {
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		assertEquals(200, close(0.02, Arrays.asList(line("COIN", 0.02, 1))).getStatus());
		assertEquals(Collections.singletonList("CLOSING COIN 0.020 x1"), kept());
	}

	@Test
	@DisplayName("No detail (a till not reloaded), or an empty one: both closings as before, nothing kept")
	void noDetail() throws Exception {
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		assertEquals(200, close(155.3, null).getStatus());
		assertEquals(200, verify(155.3, Collections.emptyList()).getStatus());
		assertEquals(4, counts.size());
		assertTrue(details.isEmpty());
	}

	@Test
	@DisplayName("The store counts a total (the default): a detail sent is not read, even wrong; both closings as before")
	void totalMode() throws Exception {
		assertEquals(200, close(155.3, Arrays.asList(line("NOTE", 50, 1))).getStatus());
		assertEquals(200, verify(155.3, "anything").getStatus());
		assertEquals(Arrays.asList("POS_USER ESP 155.3", "POS_USER CB 40.5", "RESPONSIBLE - 155.3", "RESPONSIBLE CB 40.5"),
				rows());
		assertTrue(details.isEmpty());
	}

	@Test
	@DisplayName("An empty drawer: the server closes and finally closes a cash of 0, with every line at 0 and with no detail")
	void emptyDrawer() throws Exception {
		settings.put(AppConfigAPI.CASH_COUNT_INPUT, BY_NOTES);
		assertEquals(200, close(0, Arrays.asList(line("NOTE", 50, 0))).getStatus());
		MockHttpServletResponse answer = verify(0, Arrays.asList(line("NOTE", 50, 0)));
		assertEquals(200, answer.getStatus(), answer.getContentAsString());
		assertTrue(details.isEmpty());

		session.setStatus(SessionStatus.CLOSED);
		answer = send(MockMvcRequestBuilders.post("/cashier-session/verify"), map("sessionId", 7, "responsibleClosureCash", 0,
				"paymentDetails", Collections.emptyList(), "drawerWithdrawal", map("choice", "NONE")));
		assertEquals(200, answer.getStatus(), answer.getContentAsString());
		assertEquals(0.0, session.getResponsibleClosureCash());
		assertEquals(SessionStatus.TERMINATED, session.getStatus());
	}
}
