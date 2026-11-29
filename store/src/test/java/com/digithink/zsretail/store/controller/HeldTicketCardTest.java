package com.digithink.zsretail.store.controller;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.service.ConventionResolver;
import com.digithink.zsretail.store.service.SalesHeaderService;

/**
 * 3.6.0, conventions step 3, part C1: the held tickets listed for the till (GET /sales-header/pending-sales, and the
 * table tickets GET /sales-header/table-tickets, recalled the same way) carry their card for the till to put back:
 * conventionCardNumber, conventionCode, conventionName. One card query for the whole list; none when no ticket has a
 * card or with the module off (the card ignored, as by the price calls); the other fields unchanged.
 */
class HeldTicketCardTest {

	private final Map<Long, ConventionCard> cards = new HashMap<>();
	private final List<Collection<Long>> cardQueries = new ArrayList<>();
	private final List<SalesHeader> held = new ArrayList<>();
	private boolean enabled = true;
	private final List<String> splitCounts = new ArrayList<>();
	private SalesHeaderAPI api;

	@BeforeEach
	void setUp() throws Exception {
		Convention ms = new Convention();
		ms.setId(3L);
		ms.setCode("MIN-SANTE");
		ms.setName("Ministère de la Santé");
		ConventionCard card = new ConventionCard();
		card.setId(11L);
		card.setCardNumber("MIN-SANTE-00001");
		card.setConvention(ms);
		cards.put(11L, card);

		ConventionCardRepository cardRepository = proxy(ConventionCardRepository.class, (m, a) -> {
			if (!"findWithConventionByIdIn".equals(m)) {
				return UNHANDLED;
			}
			@SuppressWarnings("unchecked")
			Collection<Long> ids = (Collection<Long>) a[0];
			cardQueries.add(ids);
			List<ConventionCard> found = new ArrayList<>();
			for (Long id : ids) {
				if (cards.containsKey(id)) {
					found.add(cards.get(id));
				}
			}
			return found;
		});
		ConventionRepository conventionRepository = proxy(ConventionRepository.class, (m, a) -> UNHANDLED);
		ConventionResolver resolver = new ConventionResolver(cardRepository, conventionRepository, () -> enabled,
				() -> LocalDate.of(2026, 11, 28));

		api = new SalesHeaderAPI();
		inject(api, _BaseController.class, "service", new SalesHeaderService() {
			@Override
			public Optional<CashierSession> getCurrentCashierSession(UserAccount user) {
				return Optional.of(new CashierSession());
			}

			@Override
			public List<SalesHeader> getPendingSalesForSession(CashierSession session) {
				return new ArrayList<>(held);
			}

			@Override
			public List<SalesHeader> getTableTicketsForSession(CashierSession session) {
				return new ArrayList<>(held);
			}

			@Override
			public long splitPartsPaid(SalesHeader tableTicket) {
				splitCounts.add(tableTicket.getSalesNumber());
				return "V-003".equals(tableTicket.getSalesNumber()) ? 2 : 0;
			}
		});
		inject(api, SalesHeaderAPI.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return new UserAccount();
			}
		});
		inject(api, SalesHeaderAPI.class, "salesLineRepository", proxy(SalesLineRepository.class,
				(m, a) -> "findBySalesHeader".equals(m) ? Collections.emptyList() : UNHANDLED));
		inject(api, SalesHeaderAPI.class, "conventionResolver", resolver);
	}

	private SalesHeader ticket(long id, String number, Long cardId) {
		SalesHeader h = new SalesHeader();
		h.setId(id);
		h.setSalesNumber(number);
		h.setConventionCardId(cardId);
		h.setConventionId(cardId == null ? null : 3L);
		held.add(h);
		return h;
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> rows(ResponseEntity<?> answer) {
		assertEquals(200, answer.getStatusCodeValue());
		return (List<Map<String, Object>>) answer.getBody();
	}

	@Test
	@DisplayName("Held tickets: the one with a card carries its number, convention code and name; the other nothing;"
			+ " one card query for the list, the same for the table tickets")
	void heldWithACard() {
		ticket(1L, "V-001", 11L);
		ticket(2L, "V-002", null);
		ticket(3L, "V-003", 11L);
		for (ResponseEntity<?> answer : Arrays.asList(api.getPendingSales(), api.getTableTickets())) {
			List<Map<String, Object>> rows = rows(answer);
			assertEquals(3, rows.size());
			Map<String, Object> withCard = rows.stream().filter(r -> "V-001".equals(r.get("salesNumber"))).findFirst()
					.get();
			assertEquals("MIN-SANTE-00001", withCard.get("conventionCardNumber"));
			assertEquals("MIN-SANTE", withCard.get("conventionCode"));
			assertEquals("Ministère de la Santé", withCard.get("conventionName"));
			Map<String, Object> without = rows.stream().filter(r -> "V-002".equals(r.get("salesNumber"))).findFirst()
					.get();
			assertFalse(without.containsKey("conventionCardNumber"));
			assertFalse(without.containsKey("conventionCode"));
			assertFalse(without.containsKey("conventionName"));
		}
		assertEquals(2, cardQueries.size(), "one query per list");
		assertEquals(1, cardQueries.get(0).size(), "the card asked once");
	}

	@Test
	@DisplayName("No held ticket with a card, or the module off: no card query, no card field")
	void noQuery() {
		ticket(2L, "V-002", null);
		assertFalse(rows(api.getPendingSales()).get(0).containsKey("conventionCardNumber"));
		assertEquals(0, cardQueries.size());

		enabled = false;
		ticket(1L, "V-001", 11L);
		for (Map<String, Object> row : rows(api.getPendingSales())) {
			assertFalse(row.containsKey("conventionCardNumber"));
		}
		assertEquals(0, cardQueries.size());
	}

	@Test
	@DisplayName("A held card no longer found (never deleted, but whatever): the ticket without the card fields")
	void cardGone() {
		ticket(1L, "V-001", 99L);
		assertFalse(rows(api.getPendingSales()).get(0).containsKey("conventionCardNumber"));
		assertEquals(1, cardQueries.size());
	}

	@Test
	@DisplayName("C4: a table ticket with a card tells its parts paid apart (splitPartsPaid), counted only for those;"
			+ " a ticket without a card, and the held tickets list, carry no such field and cost no count")
	void splitPartsPaid() {
		ticket(1L, "V-001", 11L);
		ticket(2L, "V-002", null);
		ticket(3L, "V-003", 11L);
		List<Map<String, Object>> tables = rows(api.getTableTickets());
		assertEquals(0L, tables.get(0).get("splitPartsPaid"));
		assertFalse(tables.get(1).containsKey("splitPartsPaid"));
		assertEquals(2L, tables.get(2).get("splitPartsPaid"));
		assertEquals(Arrays.asList("V-001", "V-003"), splitCounts);
		splitCounts.clear();
		for (Map<String, Object> row : rows(api.getPendingSales())) {
			assertFalse(row.containsKey("splitPartsPaid"));
		}
		assertEquals(0, splitCounts.size());
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
