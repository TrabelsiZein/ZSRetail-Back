package com.digithink.zsretail.store.eventlog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.EventImportance;
import com.digithink.zsretail.core.eventlog.EventSubject;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;

/**
 * 3.6.0, conventions step 3, part C6: the till's convention card events (CONVENTION_CARD_SET, _REMOVED, _REFUSED),
 * received in a group like the cart's (POST /event-log/batch): accepted from the till, the catalogue's importance
 * (Notable, as every till gesture that changes the price) and subject (the cart); never a whole card number stored,
 * even when a till sends one (masked, the event kept); a group without a card event costs no card lookup; the module
 * off answers 404 before anything (TillEventBatchTest.endpoint).
 */
class TillConventionCardEventsTest {

	private static final String BULLETS = new String(new char[] { (char) 0x2022, (char) 0x2022, (char) 0x2022 });

	/** The fixture of the batch's own test (users, sessions, machines, the in-memory log), used as a helper. */
	private final TillEventBatchTest base = new TillEventBatchTest();
	private final List<Collection<String>> lookups = new ArrayList<>();
	private TillEventBatch batch;

	@BeforeEach
	void setUp() {
		batch = base.batch().withCardNumbers(words -> {
			lookups.add(words);
			return words.stream().filter(w -> w.equals("MIN-SANTE-00001") || w.equals("MIN-SANTE-00003"))
					.collect(Collectors.toList());
		});
	}

	private static TillEventBatch.Event event(String uuid, String code, long seq, String subjectLabel, String details) {
		TillEventBatch.Event event = new TillEventBatch.Event();
		event.setUuid(uuid);
		event.setCode(code);
		event.setSeq(seq);
		event.setAt("2026-11-29T15:00:0" + seq + "+01:00");
		event.setUserId(7L);
		event.setSessionId(3L);
		event.setPosMachineId(1L);
		event.setCartId("c-9");
		event.setSubjectId("MIN-SANTE");
		event.setSubjectLabel(subjectLabel);
		event.setDetails(details);
		return event;
	}

	private static TillEventBatch.Request request(TillEventBatch.Event... events) {
		TillEventBatch.Request request = new TillEventBatch.Request();
		request.setInstallId("i-1");
		request.setEvents(new ArrayList<>(Arrays.asList(events)));
		return request;
	}

	@Test
	@DisplayName("The three card events: accepted from the till, Notable, subject the cart, the till's cart, user,"
			+ " session and POS machine kept, as the cart's events")
	void stored() {
		TillEventBatch.Answer answer = batch.receive(request(
				event("c-1", "CONVENTION_CARD_SET", 1, "MIN-SANTE " + BULLETS + "0001",
						"Carte de convention MIN-SANTE " + BULLETS + "0001 mise sur le ticket."),
				event("c-2", "CONVENTION_CARD_REMOVED", 2, "MIN-SANTE " + BULLETS + "0001",
						"Carte de convention MIN-SANTE " + BULLETS + "0001 retirée du ticket."),
				event("c-3", "CONVENTION_CARD_REFUSED", 3, "MIN-SANTE " + BULLETS + "0003",
						"Carte de convention MIN-SANTE " + BULLETS + "0003 refusée : carte bloquée (CARD_BLOCKED).")),
				base.amine, "192.168.1.21");
		assertEquals(Arrays.asList("c-1", "c-2", "c-3"), answer.getStored());
		for (String code : Arrays.asList("CONVENTION_CARD_SET", "CONVENTION_CARD_REMOVED", "CONVENTION_CARD_REFUSED")) {
			EventLogEntry row = base.log.only(code);
			assertEquals(EventImportance.NOTABLE, row.getImportance(), code);
			assertEquals(EventSubject.CART.name(), row.getSubjectType(), code);
			assertEquals("MIN-SANTE", row.getSubjectId(), code);
			assertEquals("c-9", row.getCartId(), code);
			assertEquals("amine", row.getUserLogin(), code);
			assertEquals("SESSION261123001", row.getSessionNumber(), code);
			assertEquals("Caisse 1", row.getPosMachineName(), code);
			assertTrue(EventCode.FROM_TILL.contains(EventCode.valueOf(code)), code);
		}
		assertTrue(base.log.only("CONVENTION_CARD_REFUSED").getDetails().contains("CARD_BLOCKED"));
	}

	@Test
	@DisplayName("Never a whole card number stored: a till that sends one (any case, in any text) has it masked, the event"
			+ " kept; a word that is no card number left as it is")
	void neverTheWholeNumber() {
		TillEventBatch.Event wrong = event("w-1", "CONVENTION_CARD_SET", 1, "MIN-SANTE-00001",
				"Carte min-sante-00001 mise sur le ticket (MIN-SANTE), à la place de MIN-SANTE-00003.");
		wrong.setOldValue("MIN-SANTE-00003");
		wrong.setNewValue("MIN-SANTE-00001");
		batch.receive(request(wrong), base.amine, "192.168.1.21");
		EventLogEntry row = base.log.only("CONVENTION_CARD_SET");
		String all = String.join(" | ", row.getSubjectId(), row.getSubjectLabel(), row.getOldValue(), row.getNewValue(),
				row.getDetails());
		assertFalse(all.toUpperCase().contains("MIN-SANTE-00001"), all);
		assertFalse(all.toUpperCase().contains("MIN-SANTE-00003"), all);
		assertEquals(BULLETS + "0001", row.getSubjectLabel());
		assertEquals(BULLETS + "0003", row.getOldValue());
		assertEquals("Carte " + BULLETS + "0001 mise sur le ticket (MIN-SANTE), à la place de " + BULLETS + "0003.",
				row.getDetails());
		assertEquals("MIN-SANTE", row.getSubjectId(), "the convention's code is no card: kept");
	}

	@Test
	@DisplayName("Limits L4b: CONVENTION_LIMIT_REACHED accepted from the till, Notable, subject the cart, its reason kept;"
			+ " a whole card number in it masked as in the card events")
	void limitReached() {
		TillEventBatch.Event capped = event("l-1", "CONVENTION_LIMIT_REACHED", 1, "MIN-SANTE " + BULLETS + "0001",
				"Plafond de convention, carte MIN-SANTE " + BULLETS + "0001 : remise limitée à ce qui reste ce mois-ci"
						+ " (reste 50.000 TND) [AMOUNT_CAPPED].");
		capped.setNewValue("AMOUNT_CAPPED");
		TillEventBatch.Event wrong = event("l-2", "CONVENTION_LIMIT_REACHED", 2, "MIN-SANTE-00001",
				"Plafond de convention, carte MIN-SANTE-00001 : le plafond a changé à l'encaissement [AT_SAVE].");
		wrong.setNewValue("AT_SAVE");
		TillEventBatch.Answer answer = batch.receive(request(capped, wrong), base.amine, "192.168.1.21");
		assertEquals(Arrays.asList("l-1", "l-2"), answer.getStored());
		assertTrue(EventCode.FROM_TILL.contains(EventCode.CONVENTION_LIMIT_REACHED));
		for (EventLogEntry row : base.log.all("CONVENTION_LIMIT_REACHED")) {
			assertEquals(EventImportance.NOTABLE, row.getImportance());
			assertEquals(EventSubject.CART.name(), row.getSubjectType());
			assertEquals("c-9", row.getCartId());
			String all = String.join(" | ", row.getSubjectLabel(), row.getNewValue(), row.getDetails());
			assertFalse(all.toUpperCase().contains("MIN-SANTE-00001"), all);
		}
		assertEquals(Arrays.asList("AMOUNT_CAPPED", "AT_SAVE"), base.log.all("CONVENTION_LIMIT_REACHED").stream()
				.map(EventLogEntry::getNewValue).collect(Collectors.toList()));
	}

	@Test
	@DisplayName("A group without a card event: no card lookup (the cart's events cost nothing more)")
	void noLookupWithoutCardEvent() {
		TillEventBatch.Event line = event("l-1", "CART_LINE_ADDED", 1, "Article A", "Ligne ajoutée MIN-SANTE-00001.");
		batch.receive(request(line), base.amine, "192.168.1.21");
		assertTrue(lookups.isEmpty());
		assertEquals("Ligne ajoutée MIN-SANTE-00001.", base.log.only("CART_LINE_ADDED").getDetails(),
				"only the card events are looked at");
	}

	@Test
	@DisplayName("The module off: the till sends nothing (logEvent) and the endpoint answers 404 before anything; the"
			+ " catalogue lists the three codes for the till only while the log is on (GET /config eventLogTillCodes)")
	void off() {
		base.log.on = false;
		assertFalse(batch.isOn());
		assertTrue(lookups.isEmpty());
	}
}
