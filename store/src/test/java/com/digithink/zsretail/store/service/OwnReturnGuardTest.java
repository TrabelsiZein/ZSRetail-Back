package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.eventlog.EventImportance;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.link.dto.ForeignTicketDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyResultDTO;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.service.QuantityPolicy;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.store.controller.ReturnHeaderAPI;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.enumeration.SalesCopyType;
import com.digithink.zsretail.store.holink.service.ForeignReturns;
import com.digithink.zsretail.store.holink.service.SalesDocumentSource;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;

/**
 * 3.7.0, exchange step 2, part 2d: the selling store protects its own tickets ({@link OwnReturnGuard}). Call 2 at the end
 * of a return of an own ticket: accepted, refused over what is left (the refusal, its stores), every other outcome lenient
 * with one RETURN_NOT_CHECKED; call 1 at the lookup: the other stores' returns by line, the local figures without an
 * answer; the return screen's ticket details with them; process-return answers the refusal. Switch off: no call, nothing
 * read (a client and a copy source that fail when touched). The end to end of a return and an exchange (their rollback
 * through Spring's proxy): ExchangeServiceTest, "2d".
 */
class OwnReturnGuardTest {

	private static final String OWN = "S01";

	private final List<String> calls = new ArrayList<>();
	private LiveAnswer<SalesCopyResultDTO> returnAnswer;
	private LiveAnswer<ForeignTicketDTO> ticketAnswer;
	private InMemoryEventLog log;
	private boolean on;

	private final SalesHeader ticket = new SalesHeader();
	private final SalesLine lineA = new SalesLine();
	private final SalesLine lineB = new SalesLine();
	private final ReturnHeader returned = new ReturnHeader();

	@BeforeEach
	void setUp() {
		on = true;
		log = new InMemoryEventLog();
		ticket.setId(5L);
		ticket.setSalesNumber("S01-T-1");
		ticket.setStatus(TransactionStatus.COMPLETED);
		ticket.setSalesDate(LocalDateTime.now().minusDays(1));
		fill(lineA, 11L, "A", 2, 20.0);
		fill(lineB, 12L, "B", 1, 10.0);
		returned.setId(40L);
		returned.setReturnNumber("R-40");
		returned.setOriginalSalesHeader(ticket);
		returned.setTotalReturnAmount(10.0);
		CashierSession session = new CashierSession();
		session.setId(3L);
		session.setSessionNumber("SES-3");
		returned.setCashierSession(session);
		returnAnswer = LiveAnswer.ok(SalesCopyResultDTO.accepted("R-40"));
		ticketAnswer = LiveAnswer.ok(remoteTicket(OWN));
	}

	private static void fill(SalesLine line, long id, String itemCode, int quantity, double total) {
		Item item = new Item();
		item.setId(id * 10);
		item.setItemCode(itemCode);
		item.setName("Article " + itemCode);
		line.setId(id);
		line.setItem(item);
		line.setQuantity(BigDecimal.valueOf(quantity));
		line.setLineTotalIncludingVat(total);
		line.setUnitPriceIncludingVat(total / quantity);
	}

	private static ForeignTicketDTO.Returned by(String code, String name, int quantity) {
		ForeignTicketDTO.Returned by = new ForeignTicketDTO.Returned();
		by.setStoreCode(code);
		by.setStoreName(name);
		by.setQuantity(BigDecimal.valueOf(quantity));
		return by;
	}

	/** The head office's answer: line 1 A x2 (this store 1, S02 1), line 2 B x1 (S03 1). */
	private static ForeignTicketDTO remoteTicket(String storeCode) {
		ForeignTicketDTO dto = new ForeignTicketDTO();
		dto.setStoreCode(storeCode);
		dto.setSalesNumber("S01-T-1");
		ForeignTicketDTO.Line one = new ForeignTicketDTO.Line();
		one.setLineNo(1);
		one.setItemCode("A");
		one.getReturnedBy().add(by(OWN, "Boutique Centre", 1)); // this store's own return: not "elsewhere"
		one.getReturnedBy().add(by("S02", "Boutique Lac", 1));
		ForeignTicketDTO.Line two = new ForeignTicketDTO.Line();
		two.setLineNo(2);
		two.setItemCode("B");
		two.getReturnedBy().add(by("S03", "Boutique Nord", 1));
		dto.getLines().add(one);
		dto.getLines().add(two);
		return dto;
	}

	private HeadOfficeClient client() {
		HeadOfficeClient client = mock(HeadOfficeClient.class);
		when(client.ownReturn(any(ReturnCopyDTO.class))).thenAnswer(i -> {
			calls.add("return " + ((ReturnCopyDTO) i.getArgument(0)).getReturnNumber());
			return returnAnswer;
		});
		when(client.ownTicket(anyString())).thenAnswer(i -> {
			calls.add("ticket " + i.getArgument(0));
			return ticketAnswer;
		});
		when(client.readStoreCode()).thenReturn(OWN);
		return client;
	}

	private static <T> T refusing(Class<T> type) {
		return mock(type, invocation -> {
			throw new AssertionError("must not be called: " + invocation.getMethod().getName());
		});
	}

	private SalesDocumentSource copies() {
		SalesDocumentSource source = mock(SalesDocumentSource.class);
		when(source.loadCopy(eq(SalesCopyType.RETURN), anyLong())).thenAnswer(i -> {
			ReturnCopyDTO copy = new ReturnCopyDTO();
			copy.setReturnNumber("R-" + i.getArgument(1));
			return copy;
		});
		return source;
	}

	private OwnReturnGuard guard(HeadOfficeClient client, SalesDocumentSource source) {
		ForeignReturns takesPart = mock(ForeignReturns.class);
		when(takesPart.on()).thenAnswer(i -> on);
		OwnReturnGuard guard = new OwnReturnGuard();
		put(guard, "foreignReturns", takesPart);
		put(guard, "headOfficeClient", client);
		put(guard, "salesDocumentSource", source);
		put(guard, "tillEvents", new TillEvents(log.eventLog()));
		return guard;
	}

	/** A field set by plain reflection (ReflectionTestUtils logs the value: a strict mock refuses its toString). */
	private static void put(Object target, String name, Object value) {
		try {
			java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
			field.setAccessible(true);
			field.set(target, value);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private OwnReturnGuard guard() {
		return guard(client(), copies());
	}

	private static LiveAnswer<SalesCopyResultDTO> offline() {
		return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "Read timed out"));
	}

	// ─── Call 2 ──────────────────────────────────────────────────────

	@Test
	@DisplayName("Accepted: the return's copy sent once (the push's own copy), nothing written to the event log")
	void recordedLive() {
		guard().confirm(returned);
		assertEquals(Arrays.asList("return R-40"), calls);
		assertTrue(log.rows.isEmpty());
	}

	@Test
	@DisplayName("Over what is left (another store took it back): ExchangeRefusal 409 FOREIGN_RETURN_OVER with the head"
			+ " office's text and params, the stores named; no event (the return rolls back)")
	void refusedOver() {
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("lineNo", 1);
		params.put("itemCode", "A");
		params.put("requested", 1);
		params.put("remaining", 0);
		params.put("stores", "Boutique Lac (S02)");
		returnAnswer = LiveAnswer.refused(409, "Line 1 (A): 1 asked, 0 left", OwnReturnGuard.RETURN_OVER, params);
		ExchangeRefusal refusal = assertThrows(ExchangeRefusal.class, () -> guard().confirm(returned));
		assertEquals(409, refusal.getStatus());
		assertEquals("FOREIGN_RETURN_OVER", refusal.getCode());
		assertEquals("Line 1 (A): 1 asked, 0 left", refusal.getMessage());
		Map<?, ?> body = refusal.body();
		assertEquals("FOREIGN_RETURN_OVER", body.get("code"));
		assertEquals("Boutique Lac (S02)", ((Map<?, ?>) body.get("params")).get("stores"));
		assertTrue(log.rows.isEmpty());
	}

	@Test
	@DisplayName("Lenient: offline or too slow, another refusal, a refusal without a code, a copy not accepted, the call"
			+ " failing: the return goes on, one RETURN_NOT_CHECKED (Alert) each, with the reason")
	void lenient() {
		List<LiveAnswer<SalesCopyResultDTO>> answers = Arrays.asList(offline(),
				LiveAnswer.refused(409, "line", "FOREIGN_RETURN_LINE_UNKNOWN", null),
				LiveAnswer.refused(403, "off", "FOREIGN_RETURNS_OFF", null), LiveAnswer.refused(500, "boom"),
				LiveAnswer.ok(SalesCopyResultDTO.rejected("R-40", "bad copy")));
		String[] reasons = { "le headoffice ne répond pas", "refus du headoffice FOREIGN_RETURN_LINE_UNKNOWN",
				"refus du headoffice FOREIGN_RETURNS_OFF", "refus du headoffice 500", "copie non acceptée par le headoffice (bad copy)" };
		OwnReturnGuard guard = guard();
		for (int i = 0; i < answers.size(); i++) {
			returnAnswer = answers.get(i);
			guard.confirm(returned);
			EventLogEntry row = log.rows.get(i);
			assertEquals("RETURN_NOT_CHECKED", row.getCode());
			assertEquals(EventImportance.ALERT, row.getImportance());
			assertTrue(row.getDetails().contains("(" + reasons[i] + ")"), row.getDetails());
		}
		EventLogEntry first = log.rows.get(0);
		assertEquals("Retour R-40 du ticket S01-T-1 enregistré sans la vérification du headoffice (le headoffice ne répond pas). Les"
				+ " retours des autres magasins n'ont pas été comptés ; sa copie part avec l'envoi programmé.",
				first.getDetails());
		assertEquals("40", first.getSubjectId());
		assertEquals("SES-3", first.getSessionNumber());

		SalesDocumentSource failing = mock(SalesDocumentSource.class);
		when(failing.loadCopy(any(), any())).thenThrow(new IllegalStateException("db"));
		guard(client(), failing).confirm(returned);
		assertTrue(log.rows.get(5).getDetails().contains("(appel au headoffice impossible)"));

		returned.setExchangeSalesHeaderId(77L);
		returnAnswer = offline();
		guard.confirm(returned);
		assertTrue(log.rows.get(6).getDetails().startsWith("Échange, retour R-40 du ticket S01-T-1"));
	}

	@Test
	@DisplayName("Switch off: no call, no copy read, no event; a return of another store's ticket (part 2c's) is left alone")
	void switchOff() {
		on = false;
		OwnReturnGuard guard = guard(refusing(HeadOfficeClient.class), refusing(SalesDocumentSource.class));
		guard.confirm(returned);
		assertNull(guard.elsewhere(ticket, Arrays.asList(lineA, lineB)));
		on = true;
		ReturnHeader foreign = new ReturnHeader();
		foreign.setOriginalSalesNumber("S02-T-9");
		foreign.setOriginalStoreCode("S02");
		guard.confirm(foreign);
		assertTrue(log.rows.isEmpty());
	}

	// ─── Call 1: the lookup ──────────────────────────────────────────

	@Test
	@DisplayName("The other stores' returns by line id (this store's own left out); one call per lookup")
	void elsewhere() {
		Map<Long, List<ForeignTicketDTO.Returned>> found = guard().elsewhere(ticket, Arrays.asList(lineB, lineA));
		assertEquals(Arrays.asList("ticket S01-T-1"), calls);
		assertEquals(2, found.size());
		assertEquals(1, found.get(11L).size());
		assertEquals("S02", found.get(11L).get(0).getStoreCode());
		assertEquals("S03", found.get(12L).get(0).getStoreCode());
		assertEquals(new BigDecimal("1"), OwnReturnGuard.total(found.get(11L)));
		assertEquals(BigDecimal.ZERO, OwnReturnGuard.total(null));
	}

	@Test
	@DisplayName("The local figures only: no answer, a refusal (not at the head office yet: 404), another store's ticket"
			+ " answered; a line whose item differs at its position is left out")
	void elsewhereNotKnown() {
		OwnReturnGuard guard = guard();
		ticketAnswer = LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "timeout"));
		assertNull(guard.elsewhere(ticket, Arrays.asList(lineA, lineB)));
		ticketAnswer = LiveAnswer.refused(404, "unknown", "FOREIGN_TICKET_UNKNOWN", null);
		assertNull(guard.elsewhere(ticket, Arrays.asList(lineA, lineB)));
		ticketAnswer = LiveAnswer.ok(remoteTicket("S02"));
		assertNull(guard.elsewhere(ticket, Arrays.asList(lineA, lineB)));
		ticketAnswer = LiveAnswer.ok(remoteTicket(OWN));
		lineB.getItem().setItemCode("Z");
		assertEquals(Arrays.asList(11L), new ArrayList<>(guard.elsewhere(ticket, Arrays.asList(lineA, lineB)).keySet()));
	}

	// ─── The return screen's ticket details and process-return ──────

	private final Map<String, String> settings = new HashMap<>();

	private ReturnHeaderAPI api(OwnReturnGuard guard, ReturnHeaderService service) {
		SalesHeaderRepository salesHeaders = mock(SalesHeaderRepository.class);
		when(salesHeaders.findBySalesNumber(ticket.getSalesNumber())).thenReturn(Optional.of(ticket));
		SalesLineRepository salesLines = mock(SalesLineRepository.class);
		when(salesLines.findBySalesHeader(ticket)).thenReturn(Arrays.asList(lineA, lineB));
		GeneralSetupRepository setup = mock(GeneralSetupRepository.class);
		when(setup.findByCode(anyString())).thenAnswer(call -> {
			String code = call.getArgument(0);
			if (!settings.containsKey(code)) return Optional.empty();
			GeneralSetup row = new GeneralSetup();
			row.setCode(code);
			row.setValeur(settings.get(code));
			return Optional.of(row);
		});
		ReflectionTestUtils.setField(service, "generalSetupRepository", setup);
		ReflectionTestUtils.setField(service, "salesHeaderRepository", salesHeaders);
		ReflectionTestUtils.setField(service, "scannedTicketPaymentRepository", mock(ScannedTicketPaymentRepository.class));
		ReturnHeaderAPI api = new ReturnHeaderAPI();
		ReflectionTestUtils.setField(api, "service", service);
		ReflectionTestUtils.setField(api, "salesHeaderRepository", salesHeaders);
		ReflectionTestUtils.setField(api, "salesLineRepository", salesLines);
		ReflectionTestUtils.setField(api, "returnHeaderRepository", mock(ReturnHeaderRepository.class));
		ReflectionTestUtils.setField(api, "returnLineRepository", mock(ReturnLineRepository.class));
		ReflectionTestUtils.setField(api, "quantityPolicy", mock(QuantityPolicy.class));
		ReflectionTestUtils.setField(api, "ownReturnGuard", guard);
		return api;
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> lines(ResponseEntity<?> answer) {
		assertEquals(200, answer.getStatusCode().value(), String.valueOf(answer.getBody()));
		return (List<Map<String, Object>>) ((Map<String, Object>) answer.getBody()).get("salesLines");
	}

	private static Map<String, Object> line(List<Map<String, Object>> lines, long id) {
		return lines.stream().filter(l -> Long.valueOf(id).equals(l.get("id"))).findFirst().get();
	}

	@Test
	@DisplayName("Ticket details: S02 took 1 of A x2 (1 left, 10 of its 20 TTC, \"returnedElsewhere\"); S03 took B: listed,"
			+ " not returnable, \"Déjà repris par le magasin Boutique Nord (S03)\"")
	void ticketDetails() {
		List<Map<String, Object>> lines = lines(api(guard(), new ReturnHeaderService()).getTicketDetails("S01-T-1"));
		assertEquals(Arrays.asList("ticket S01-T-1"), calls);
		Map<String, Object> a = line(lines, 11L);
		assertEquals(new BigDecimal("1"), a.get("remainingQuantity"));
		assertEquals(10.0, (Double) a.get("remainingLineTotalIncludingVat"), 1e-9);
		List<Map<String, Object>> by = (List<Map<String, Object>>) a.get("returnedElsewhere");
		assertEquals(1, by.size());
		assertEquals("S02", by.get(0).get("storeCode"));
		assertEquals("Boutique Lac", by.get(0).get("storeName"));
		assertEquals(new BigDecimal("1"), by.get(0).get("quantity"));
		assertFalse(a.containsKey("returnable"), "returnable (no flag) as before");

		Map<String, Object> b = line(lines, 12L);
		assertEquals(false, b.get("returnable"));
		assertEquals(0, b.get("remainingQuantity"));
		assertEquals("Déjà repris par le magasin Boutique Nord (S03)", b.get("notReturnableReason"));
	}

	@Test
	@DisplayName("Ticket details with the head office offline: the local figures (A 2 left, B 1 left), nothing more")
	void ticketDetailsOffline() {
		ticketAnswer = LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "timeout"));
		List<Map<String, Object>> lines = lines(api(guard(), new ReturnHeaderService()).getTicketDetails("S01-T-1"));
		assertEquals(new BigDecimal("2"), line(lines, 11L).get("remainingQuantity"));
		assertEquals(new BigDecimal("1"), line(lines, 12L).get("remainingQuantity"));
		assertFalse(line(lines, 11L).containsKey("returnedElsewhere"));
	}

	@Test
	@SuppressWarnings("unchecked")
	@DisplayName("Ticket details, switch off or no guard (a store without a sales push): no call, the figures as before")
	void ticketDetailsOff() {
		on = false;
		OwnReturnGuard off = guard(refusing(HeadOfficeClient.class), refusing(SalesDocumentSource.class));
		List<Map<String, Object>> lines = lines(api(off, new ReturnHeaderService()).getTicketDetails("S01-T-1"));
		assertEquals(new BigDecimal("2"), line(lines, 11L).get("remainingQuantity"));
		lines = lines(api(null, new ReturnHeaderService()).getTicketDetails("S01-T-1"));
		assertEquals(new BigDecimal("1"), line(lines, 12L).get("remainingQuantity"));
		assertTrue(calls.isEmpty());
	}

	@Test
	@DisplayName("process-return refused by the head office: 409 {error, code, params}, not the 500 of before")
	void processReturnRefused() {
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("stores", "Boutique Lac (S02)");
		ReturnHeaderService refusing = new ReturnHeaderService() {
			@Override
			public ReturnHeader processReturn(ProcessReturnRequestDTO request, UserAccount currentUser) {
				throw new ExchangeRefusal(409, OwnReturnGuard.RETURN_OVER, "Line 1 (A): 1 asked, 0 left", params);
			}
		};
		ReturnHeaderAPI api = api(guard(), refusing);
		ReflectionTestUtils.setField(api, "currentUserProvider",
				new com.digithink.zsretail.core.security.CurrentUserProvider() {
					@Override
					public UserAccount getCurrentUser() {
						UserAccount cashier = new UserAccount();
						cashier.setUsername("cashier");
						return cashier;
					}
				});
		ProcessReturnRequestDTO request = new ProcessReturnRequestDTO();
		request.setTicketNumber("S01-T-1");
		request.setReturnType(ReturnType.RETURN_VOUCHER);
		ProcessReturnRequestDTO.ReturnLineDTO line = new ProcessReturnRequestDTO.ReturnLineDTO();
		line.setSalesLineId(11L);
		line.setQuantity(BigDecimal.ONE);
		request.setReturnLines(new ArrayList<>(Arrays.asList(line)));
		ResponseEntity<?> answer = api.processReturn(request);
		assertEquals(409, answer.getStatusCode().value());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals("FOREIGN_RETURN_OVER", body.get("code"));
		assertEquals("Line 1 (A): 1 asked, 0 left", body.get("error"));
		assertEquals("Boutique Lac (S02)", ((Map<?, ?>) body.get("params")).get("stores"));
	}
}
