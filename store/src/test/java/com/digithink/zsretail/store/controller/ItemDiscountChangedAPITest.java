package com.digithink.zsretail.store.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.dto.ExchangeRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.exception.ItemDiscountChangedRefusal;
import com.digithink.zsretail.store.service.ExchangeService;
import com.digithink.zsretail.store.service.SalesHeaderService;

/**
 * 3.12.0 (ZEN): the four sale endpoints that price lines (sale, held ticket saved, updated, paid) and the exchange answer an
 * ItemDiscountChangedRefusal as 409 {error, code, params}: the till prices the ticket again.
 */
class ItemDiscountChangedAPITest {

	private static final ItemDiscountChangedRefusal REFUSAL = new ItemDiscountChangedRefusal(
			Collections.singletonList(Collections.singletonMap("lineIndex", 2)));

	private final com.digithink.zsretail.core.support.InMemoryEventLog log = new com.digithink.zsretail.core.support.InMemoryEventLog();
	private final com.digithink.zsretail.store.eventlog.TillEvents events = new com.digithink.zsretail.store.eventlog.TillEvents(
			log.eventLog());

	@Test
	@DisplayName("The event: the items with the percentage sent and the one of now, the user, the session, the machine, the held ticket;"
			+ " nothing when the log is off")
	void event() {
		UserAccount cashier = new UserAccount();
		cashier.setId(5L);
		cashier.setUsername("sami");
		log.logged(cashier);
		log.contexts.add(new com.digithink.zsretail.core.eventlog.service.EventLogContext() {
			@Override
			public void complete(com.digithink.zsretail.core.eventlog.model.EventLogEntry entry) {
				entry.setSessionNumber("S-7");
				entry.setPosMachineName("Caisse 1");
			}
		});
		java.util.List<Map<String, Object>> lines = new ArrayList<>();
		lines.add(line("A1", "Robe", 28.57142857, 15.0));
		lines.add(line("B2", "Sac", 20.0, 0.0));
		lines.add(line("C3", "Bas", null, 10.0));
		events.itemDiscountRefused(new ItemDiscountChangedRefusal(lines), "Vente", "cart-1");
		com.digithink.zsretail.core.eventlog.model.EventLogEntry event = log.only("ITEM_DISCOUNT_CHANGED");
		assertEquals("sami S-7 Caisse 1 cart-1 null 20", event.getUserLogin() + " " + event.getSessionNumber() + " "
				+ event.getPosMachineName() + " " + event.getCartId() + " " + event.getSubjectLabel() + " " + event.getImportance());
		assertEquals("A1 : 28,571 %, B2 : 20 %, C3 : 0 %", event.getOldValue());
		assertEquals("A1 : 15 %, B2 : 0 %, C3 : 10 %", event.getNewValue());
		assertEquals("Remise changée pendant la vente, ticket refusé (Vente) : A1 (Robe) 28,571 % → 15 %, B2 (Sac) 20 % → 0 %, C3 (Bas)"
				+ " un montant au-dessus de sa remise de 10 %.", event.getDetails());

		com.digithink.zsretail.core.model.SalesHeader held = new com.digithink.zsretail.core.model.SalesHeader();
		held.setId(40L);
		held.setSalesNumber("P40");
		log.rows.clear();
		events.itemDiscountRefused(new ItemDiscountChangedRefusal(lines, held), "Ticket en attente encaissé", null);
		event = log.only("ITEM_DISCOUNT_CHANGED");
		assertEquals("40 P40", event.getSubjectId() + " " + event.getSubjectLabel());
		assertEquals(0, event.getDetails().indexOf("Remise changée pendant la vente, ticket P40 refusé (Ticket en attente encaissé) :"));

		log.rows.clear();
		Map<String, Object> none = line("A1", "Robe", 0.0, 30.0);
		none.put("raised", true);
		Map<String, Object> amount = line("B2", "Sac", null, 20.0);
		amount.put("raised", true);
		events.itemDiscountRefused(new ItemDiscountChangedRefusal(java.util.Arrays.asList(none, amount)), "Vente", null);
		assertEquals("Remise changée pendant la vente, ticket refusé (Vente) : A1 (Robe) 0 % → 30 %, B2 (Sac) un montant au-dessous de sa"
				+ " remise de 20 %.", log.only("ITEM_DISCOUNT_CHANGED").getDetails(), "raised");

		log.rows.clear();
		log.on = false;
		events.itemDiscountRefused(new ItemDiscountChangedRefusal(lines), "Vente", null);
		assertEquals(0, log.rows.size());
	}

	private static Map<String, Object> line(String code, String name, Double sent, Double now) {
		Map<String, Object> line = new java.util.LinkedHashMap<>();
		line.put("itemCode", code);
		line.put("itemName", name);
		line.put("sent", sent);
		line.put("now", now);
		return line;
	}

	@Test
	@DisplayName("Sale, held saved / updated / paid, exchange: 409 with the code and the lines, one event each")
	void everyEndpoint() throws Exception {
		everyEndpoint(events);
		assertEquals("[Vente, Mise en attente, Ticket en attente mis à jour, Ticket en attente encaissé, Échange]", log
				.all("ITEM_DISCOUNT_CHANGED").stream().map(e -> e.getDetails().replaceAll(".*refusé \\((.*?)\\).*", "$1"))
				.collect(java.util.stream.Collectors.toList()).toString());
	}

	@Test
	@DisplayName("The refusal is the same with the log off, without it, and when the event fails")
	void theRefusalNeverDependsOnTheEvent() throws Exception {
		everyEndpoint(null);
		log.on = false;
		everyEndpoint(events);
		log.on = true;
		everyEndpoint(new com.digithink.zsretail.store.eventlog.TillEvents(new com.digithink.zsretail.core.eventlog.service.EventLog(
				() -> true, null, () -> null, login -> null, () -> null, new ArrayList<>(), java.time.LocalDateTime::now, () -> 10)));
		assertEquals(0, log.rows.size());
	}

	private void everyEndpoint(com.digithink.zsretail.store.eventlog.TillEvents events) throws Exception {
		SalesHeaderAPI api = new SalesHeaderAPI();
		inject(api, _BaseController.class, "service", new SalesHeaderService() {
			@Override
			public SalesHeader processCompleteSale(ProcessSaleRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}

			@Override
			public SalesHeader savePendingSale(ProcessSaleRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}

			@Override
			public SalesHeader updatePendingSale(Long id, ProcessSaleRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}

			@Override
			public SalesHeader completePendingSale(Long id, ProcessSaleRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}
		});
		inject(api, SalesHeaderAPI.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return new UserAccount();
			}
		});
		inject(api, SalesHeaderAPI.class, "tillEvents", events);
		assertRefused(api.processSale(request()));
		assertRefused(api.savePendingSale(request()));
		assertRefused(api.updatePendingSale(1L, request()));
		assertRefused(api.completePendingSale(1L, request()));

		ExchangeAPI exchange = new ExchangeAPI();
		inject(exchange, ExchangeAPI.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return new UserAccount();
			}
		});
		inject(exchange, ExchangeAPI.class, "exchangeService", new ExchangeService() {
			@Override
			public Result exchange(ExchangeRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}
		});
		inject(exchange, ExchangeAPI.class, "tillEvents", events);
		assertRefused(exchange.exchange(new ExchangeRequestDTO()));
	}

	private static void assertRefused(ResponseEntity<?> answer) {
		assertEquals(409, answer.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals("ITEM_DISCOUNT_CHANGED", body.get("code"));
		assertEquals("{lines=[{lineIndex=2}]}", body.get("params").toString());
		assertEquals(REFUSAL.getMessage(), body.get("error"));
	}

	private static ProcessSaleRequestDTO request() {
		ProcessSaleRequestDTO.SaleLineDTO line = new ProcessSaleRequestDTO.SaleLineDTO();
		line.setItemId(1L);
		line.setQuantity(BigDecimal.ONE);
		ProcessSaleRequestDTO.PaymentDTO payment = new ProcessSaleRequestDTO.PaymentDTO();
		payment.setPaymentMethodId(1L);
		payment.setAmount(10.0);
		ProcessSaleRequestDTO r = new ProcessSaleRequestDTO();
		r.setLines(new ArrayList<>(Collections.singletonList(line)));
		r.setPayments(new ArrayList<>(Collections.singletonList(payment)));
		return r;
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
