package com.digithink.zsretail.store.controller;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.tickettemplate.TicketBlocks;
import com.digithink.zsretail.core.tickettemplate.TicketDocumentType;
import com.digithink.zsretail.store.service.ConventionResolver;
import com.digithink.zsretail.store.service.ReturnHeaderService;
import com.digithink.zsretail.store.service.SalesHeaderService;

/**
 * 3.6.0, conventions step 3, part C5: a sold ticket's convention in the answers its receipt and the history print
 * from (here GET /sales-header/{id}/details, the history's detail and its reprint; the sale, the held ticket paid and
 * the split part put the same fields): conventionName and conventionCardMasked, never the card's whole number; a
 * ticket without a card answers exactly as before, with no query; the module turned off since the sale does not hide
 * it. And the sale ticket's element INFO.CONVENTION, on by default. Step 5, B5: a return's detail carries its original
 * ticket's convention the same way, and the tickets history's "Convention" filter lists the store's conventions.
 */
class TicketConventionTest {

	private static final String BULLETS = new String(new char[] { (char) 0x2022, (char) 0x2022, (char) 0x2022 });

	private final List<Collection<Long>> cardQueries = new ArrayList<>();
	private SalesHeader ticket;
	private boolean enabled = true;
	private SalesHeaderAPI api;
	private ConventionResolver resolver;
	private final List<Convention> conventionTable = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		Convention ms = new Convention();
		ms.setId(1L);
		ms.setCode("MIN-SANTE");
		ms.setName("Personnel de santé publique");
		ConventionCard card = new ConventionCard();
		card.setId(2L);
		card.setCardNumber("MIN-SANTE-00001");
		card.setConvention(ms);
		ConventionCardRepository cards = proxy(ConventionCardRepository.class, (m, a) -> {
			if (!"findWithConventionByIdIn".equals(m)) {
				return UNHANDLED;
			}
			@SuppressWarnings("unchecked")
			Collection<Long> ids = (Collection<Long>) a[0];
			cardQueries.add(ids);
			return ids.contains(2L) ? Collections.singletonList(card) : Collections.emptyList();
		});
		conventionTable.add(ms);
		ConventionRepository conventions = proxy(ConventionRepository.class, (m, a) -> {
			if ("findAll".equals(m) && a.length == 1) {
				assertEquals(Sort.by("code"), a[0]);
				List<Convention> all = new ArrayList<>(conventionTable);
				all.sort(java.util.Comparator.comparing(Convention::getCode));
				return all;
			}
			return UNHANDLED;
		});
		resolver = new ConventionResolver(cards, conventions, () -> enabled, () -> LocalDate.of(2026, 11, 29));

		ticket = new SalesHeader();
		ticket.setId(50L);
		ticket.setSalesNumber("STORE-B261129050");
		api = new SalesHeaderAPI();
		inject(api, _BaseController.class, "service", new SalesHeaderService() {
			@Override
			public Optional<SalesHeader> findById(Long id) {
				return Optional.of(ticket);
			}
		});
		inject(api, SalesHeaderAPI.class, "salesLineRepository", proxy(SalesLineRepository.class,
				(m, a) -> "findBySalesHeader".equals(m) ? Collections.emptyList() : UNHANDLED));
		inject(api, SalesHeaderAPI.class, "paymentRepository", proxy(PaymentRepository.class,
				(m, a) -> "findBySalesHeader".equals(m) ? Collections.emptyList() : UNHANDLED));
		inject(api, SalesHeaderAPI.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public boolean currentUserHasPermission(String permission) {
				return false;
			}
		});
		inject(api, SalesHeaderAPI.class, "conventionResolver", resolver);
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> details() {
		ResponseEntity<?> answer = api.getTicketDetails(50L);
		assertEquals(200, answer.getStatusCodeValue());
		return (Map<String, Object>) answer.getBody();
	}

	@Test
	@DisplayName("A ticket sold with a card: its convention's name and the card partly hidden, never the whole number")
	void withCard() {
		ticket.setConventionId(1L);
		ticket.setConventionCardId(2L);
		Map<String, Object> answer = details();
		assertEquals("Personnel de santé publique", answer.get("conventionName"));
		assertEquals(BULLETS + "0001", answer.get("conventionCardMasked"));
		assertFalse(answer.values().stream().anyMatch(v -> v != null && String.valueOf(v).contains("MIN-SANTE-00001")),
				"the whole card number is never answered");
		assertEquals(1, cardQueries.size());
	}

	@Test
	@DisplayName("A ticket without a card: no convention field, no query (its answer as before)")
	void withoutCard() {
		Map<String, Object> answer = details();
		assertFalse(answer.containsKey("conventionName"));
		assertFalse(answer.containsKey("conventionCardMasked"));
		assertTrue(cardQueries.isEmpty());
	}

	@Test
	@DisplayName("The module turned off since the sale: the ticket still shows the convention it was sold with")
	void moduleOffSince() {
		enabled = false;
		ticket.setConventionCardId(2L);
		assertEquals("Personnel de santé publique", details().get("conventionName"));
	}

	@Test
	@DisplayName("A card gone (never deleted, but whatever): no convention field")
	void cardGone() {
		ticket.setConventionCardId(99L);
		assertNull(details().get("conventionName"));
	}

	@Test
	@DisplayName("The sale ticket's element INFO.CONVENTION: in the catalogue, after the customer code, on by default")
	void templateElement() {
		TicketBlocks.Section info = TicketBlocks.section(TicketDocumentType.SALE, "INFO");
		TicketBlocks.Element convention = info.element("CONVENTION");
		assertNotNull(convention);
		assertTrue(convention.isDefaultOn());
		List<String> codes = new ArrayList<>();
		info.getElements().forEach(e -> codes.add(e.getCode()));
		assertEquals(codes.indexOf("CUSTOMER_CODE") + 1, codes.indexOf("CONVENTION"));
	}

	// ─── Step 5, B5 ──────────────────────────────────────────────────

	@SuppressWarnings("unchecked")
	private Map<String, Object> returnDetails(SalesHeader original) throws Exception {
		ReturnHeader header = new ReturnHeader();
		header.setId(70L);
		header.setReturnNumber("RET-STORE-B-0070");
		header.setOriginalSalesHeader(original);
		ReturnHeaderAPI returns = new ReturnHeaderAPI();
		inject(returns, _BaseController.class, "service", new ReturnHeaderService() {
			@Override
			public ReturnHeader getReturnDetails(Long returnId) {
				return header;
			}
		});
		inject(returns, ReturnHeaderAPI.class, "returnLineRepository", proxy(ReturnLineRepository.class,
				(m, a) -> "findByReturnHeader".equals(m) ? Collections.emptyList() : UNHANDLED));
		inject(returns, ReturnHeaderAPI.class, "conventionResolver", resolver);
		ResponseEntity<?> answer = returns.getReturnDetails(70L);
		assertEquals(200, answer.getStatusCodeValue());
		return (Map<String, Object>) ((Map<String, Object>) answer.getBody()).get("returnHeader");
	}

	@Test
	@DisplayName("B5: a return's detail carries its original ticket's convention and card masked (never the whole number),"
			+ " the module off since too; nothing and no query without a card")
	void returnDetail() throws Exception {
		ticket.setConventionId(1L);
		ticket.setConventionCardId(2L);
		Map<String, Object> header = returnDetails(ticket);
		assertEquals("Personnel de santé publique", header.get("conventionName"));
		assertEquals(BULLETS + "0001", header.get("conventionCardMasked"));
		assertFalse(header.toString().contains("MIN-SANTE-00001"), "never the whole number");
		enabled = false;
		assertEquals("Personnel de santé publique", returnDetails(ticket).get("conventionName"), "as the ticket's (C5)");

		cardQueries.clear();
		SalesHeader plain = new SalesHeader();
		plain.setId(51L);
		Map<String, Object> without = returnDetails(plain);
		assertFalse(without.containsKey("conventionName") || without.containsKey("conventionCardMasked"));
		assertTrue(cardQueries.isEmpty(), "no query without a card");
	}

	@Test
	@DisplayName("B5: the tickets history's filter lists the store's conventions (id, code, name) by code; none with the"
			+ " module off")
	void historyConventions() throws Exception {
		Convention bank = new Convention();
		bank.setId(3L);
		bank.setCode("BANQUE-BT");
		bank.setName("Employés BT");
		conventionTable.add(bank);
		List<Map<String, Object>> options = api.historyConventions();
		assertEquals(2, options.size());
		assertEquals(Arrays.asList("BANQUE-BT", "MIN-SANTE"), Arrays.asList(options.get(0).get("code"),
				options.get(1).get("code")));
		assertEquals(Arrays.asList("id", "code", "name"), new ArrayList<>(options.get(0).keySet()));
		assertEquals(3L, options.get(0).get("id"));
		enabled = false;
		assertTrue(api.historyConventions().isEmpty(), "the module off: the page hides the filter");
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
