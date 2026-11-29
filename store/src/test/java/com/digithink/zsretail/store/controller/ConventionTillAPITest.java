package com.digithink.zsretail.store.controller;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.store.service.ConventionResolver;

/**
 * 3.6.0, conventions step 3, part C1: GET /conventions/till-card. A card that gives its convention today (accepted, its
 * number trimmed and upper-cased, masked), each refusal as a 200 answer with its code, sentence and values (unknown,
 * blocked, suspended, not started, ended), no number (400), the server's date, one card query per call.
 */
class ConventionTillAPITest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);
	private static final String DOTS = new String(new char[] { (char) 0x2022, (char) 0x2022, (char) 0x2022 });

	private final Map<String, ConventionCard> cards = new HashMap<>();
	private final List<String> queries = new ArrayList<>();
	private LocalDate today = TODAY;
	private ConventionTillAPI api;

	@BeforeEach
	void setUp() {
		Convention ms = convention(3L, "MIN-SANTE", ConventionStatus.ACTIVE, TODAY.minusMonths(1), null);
		Convention suspended = convention(4L, "BANQUE", ConventionStatus.SUSPENDED, TODAY.minusMonths(1), null);
		Convention upcoming = convention(5L, "AVENIR", ConventionStatus.ACTIVE, TODAY.plusDays(3), null);
		Convention ended = convention(6L, "POSTE", ConventionStatus.ACTIVE, TODAY.minusYears(1), TODAY.minusDays(1));
		card(11L, "MIN-SANTE-00001", ms, ConventionCardStatus.ACTIVE);
		card(12L, "MIN-SANTE-00003", ms, ConventionCardStatus.BLOCKED);
		card(13L, "BANQUE-00001", suspended, ConventionCardStatus.ACTIVE);
		card(14L, "AVENIR-00001", upcoming, ConventionCardStatus.ACTIVE);
		card(15L, "PT-000001", ended, ConventionCardStatus.ACTIVE);
		ConventionCardRepository cardRepository = proxy(ConventionCardRepository.class, (m, a) -> {
			if (!"findWithConventionByCardNumber".equals(m)) {
				return UNHANDLED;
			}
			queries.add((String) a[0]);
			return Optional.ofNullable(cards.get(a[0]));
		});
		ConventionRepository conventionRepository = proxy(ConventionRepository.class, (m, a) -> UNHANDLED);
		api = new ConventionTillAPI(new ConventionResolver(cardRepository, conventionRepository, () -> true,
				() -> today));
	}

	private static Convention convention(long id, String code, ConventionStatus status, LocalDate start,
			LocalDate end) {
		Convention c = new Convention();
		c.setId(id);
		c.setCode(code);
		c.setName("Convention " + code);
		c.setStatus(status);
		c.setStartDate(start);
		c.setEndDate(end);
		return c;
	}

	private void card(long id, String number, Convention convention, ConventionCardStatus status) {
		ConventionCard card = new ConventionCard();
		card.setId(id);
		card.setCardNumber(number);
		card.setStatus(status);
		card.setConvention(convention);
		cards.put(number, card);
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> ask(String number, int status) {
		ResponseEntity<?> answer = api.tillCard(number);
		assertEquals(status, answer.getStatusCodeValue());
		return (Map<String, Object>) answer.getBody();
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> params(Map<String, Object> body) {
		return (Map<String, Object>) body.get("params");
	}

	@Test
	@DisplayName("Accepted: the card read trimmed and upper-cased (one query), its id, its number masked, its"
			+ " convention's id, code and name")
	void accepted() {
		Map<String, Object> body = ask("  min-sante-00001 ", 200);
		assertEquals(true, body.get("accepted"));
		assertEquals(11L, body.get("cardId"));
		assertEquals("MIN-SANTE-00001", body.get("cardNumber"));
		assertEquals(DOTS + "0001", body.get("maskedNumber"));
		assertEquals(3L, body.get("conventionId"));
		assertEquals("MIN-SANTE", body.get("conventionCode"));
		assertEquals("Convention MIN-SANTE", body.get("conventionName"));
		assertEquals(1, queries.size());
		assertEquals("MIN-SANTE-00001", queries.get(0));
	}

	@Test
	@DisplayName("Refused, a 200 answer: accepted false, the code of the price answers, its sentence, its values; the card"
			+ " partly hidden in the sentence and the values, never the whole number (C6b)")
	void refused() {
		Map<String, Object> unknown = ask("fid-001", 200);
		assertEquals(false, unknown.get("accepted"));
		assertEquals("CARD_UNKNOWN", unknown.get("code"));
		assertEquals("No convention card " + DOTS + "001.", unknown.get("error"));
		assertEquals(DOTS + "001", params(unknown).get("cardNumber"));
		assertFalse(params(unknown).containsKey("conventionCode"));

		Map<String, Object> blocked = ask("MIN-SANTE-00003", 200);
		assertEquals("CARD_BLOCKED", blocked.get("code"));
		assertEquals("The card " + DOTS + "0003 of the convention MIN-SANTE is blocked.", blocked.get("error"));
		assertEquals(DOTS + "0003", params(blocked).get("cardNumber"));
		assertEquals("MIN-SANTE", params(blocked).get("conventionCode"));
		assertEquals("Convention MIN-SANTE", params(blocked).get("conventionName"));

		Map<String, Object> suspended = ask("BANQUE-00001", 200);
		assertEquals("CONVENTION_SUSPENDED", suspended.get("code"));
		assertEquals("The convention BANQUE of the card " + DOTS + "0001 is suspended.", suspended.get("error"));

		Map<String, Object> upcoming = ask("AVENIR-00001", 200);
		assertEquals("CONVENTION_NOT_STARTED", upcoming.get("code"));
		assertEquals("2026-12-01", params(upcoming).get("startDate"));
		assertEquals("The convention AVENIR of the card " + DOTS + "0001 starts on 2026-12-01.", upcoming.get("error"));

		Map<String, Object> ended = ask("PT-000001", 200);
		assertEquals("CONVENTION_EXPIRED", ended.get("code"));
		assertEquals("2026-11-27", params(ended).get("endDate"));
		assertFalse(params(ended).containsKey("startDate"));
		for (Map<String, Object> body : Arrays.asList(unknown, blocked, suspended, upcoming, ended)) {
			assertFalse(String.valueOf(body).matches("(?s).*(FID-001|MIN-SANTE-00003|BANQUE-00001|AVENIR-00001|PT-000001).*"),
					String.valueOf(body));
		}
		assertEquals(5, queries.size(), "one card query per call");
	}

	@Test
	@DisplayName("The server's date decides: the upcoming convention's card accepted on its first day")
	void serversDate() {
		today = LocalDate.of(2026, 12, 1);
		assertEquals(true, ask("AVENIR-00001", 200).get("accepted"));
	}

	@Test
	@DisplayName("No number (missing, blank): 400 CONVENTION_CARD_NUMBER_REQUIRED, no query")
	void noNumber() {
		assertEquals("CONVENTION_CARD_NUMBER_REQUIRED", ask(null, 400).get("code"));
		assertEquals("CONVENTION_CARD_NUMBER_REQUIRED", ask("   ", 400).get("code"));
		assertEquals(0, queries.size());
	}
}
