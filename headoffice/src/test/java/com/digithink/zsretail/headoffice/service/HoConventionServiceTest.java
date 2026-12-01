package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.ConventionTestBed;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.service.ConventionCards;
import com.digithink.zsretail.core.convention.service.ConventionService;
import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.headoffice.model.Store;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 3.6.0, conventions step 6, part D1: the conventions of a head office on the copies down (domain CONVENTIONS). The real
 * ConventionService, ConventionCards and ConventionCardImport over the real repositories (ConventionTestBed: Hibernate
 * over H2), their hooks given to the real HoConventionService, the real CopiesDownFeed over in-memory change tables
 * (InMemoryDownTables). What each change sends to the stores, by record code; the cards in one bulk record (one update
 * of the domain's sequence); never the holder's phone nor exported_at; the startup backfill; a head office whose
 * module is off still answers the domain.
 */
class HoConventionServiceTest {

	private ConventionTestBed bed;
	private InMemoryDownTables tables;
	private CopiesDownFeed feed;
	private HoConventionService service;

	private final Store a = store(1L, "RS01");
	private final Store b = store(2L, "RS02");

	@BeforeEach
	void setUp() {
		bed = new ConventionTestBed();
		tables = new InMemoryDownTables();
		service = new HoConventionService(bed.conventions, bed.cards, () -> feed);
		feed = tables.feed(Collections.singletonList(service));
		hooks(true);
	}

	@AfterEach
	void close() {
		bed.close();
	}

	private void hooks(boolean on) {
		bed.service.useHeadOfficeHooks(on ? service : null);
		bed.cardService.useHeadOfficeHooks(on ? service : null);
		bed.cardImport.useHeadOfficeHooks(on ? service : null);
	}

	// ─── What the stores pull ────────────────────────────────────

	/** Every page from the cursor: the records by record code, then the removed codes; the cursor at the end. */
	private static final class Pulled {
		final Map<String, JsonNode> records = new LinkedHashMap<>();
		final List<String> removed = new ArrayList<>();
		final List<String> order = new ArrayList<>();
		String cursor;
	}

	private Pulled pull(Store store, String cursor) {
		Pulled pulled = new Pulled();
		String at = cursor;
		boolean more = true;
		while (more) {
			CopiesDownAnswerDTO page = bed.tx(() -> feed.pull(store, "conventions", pulled.cursor == null ? at
					: pulled.cursor, 500));
			for (JsonNode record : page.getRecords()) {
				String code = record.has("code") ? "CONV:" + record.get("code").asText()
						: "CARD:" + record.get("cardNumber").asText();
				pulled.records.put(code, record);
				pulled.order.add(code);
			}
			pulled.removed.addAll(page.getRemoved());
			pulled.cursor = page.getCursor();
			more = page.isMore();
		}
		return pulled;
	}

	private long convention(String code) {
		return bed.create(ConventionTestBed.form(code));
	}

	private Map<String, Object> generate(long conventionId, int count) {
		return bed.tx(() -> bed.cardService.generate(conventionId, count, "admin"));
	}

	private List<ConventionCard> cardsOf(long conventionId) {
		return bed.tx(() -> bed.cards.findAll().stream().filter(c -> c.getConvention().getId() == conventionId)
				.sorted((x, y) -> x.getCardNumber().compareTo(y.getCardNumber())).collect(Collectors.toList()));
	}

	private long sequence() {
		Long value = tables.sequences.get(DataDomain.CONVENTIONS);
		return value == null ? 0 : value;
	}

	// ─── The tests ───────────────────────────────────────────────

	@Test
	@DisplayName("A convention created reaches every store as CONV:<code>, by code, its dates as ISO strings, no id")
	void conventionCreated() {
		ConventionService.Form form = ConventionTestBed.form("MIN");
		form.maxUsesPerDay = 2;
		form.maxAmountPerMonth = 300.0;
		form.cardPrefix = "MS";
		bed.create(form);

		Pulled first = pull(a, "");
		assertEquals(Collections.singletonList("CONV:MIN"), first.order);
		JsonNode copy = first.records.get("CONV:MIN");
		assertEquals("CONVENTION", copy.get("kind").asText());
		assertEquals("Convention MIN", copy.get("name").asText());
		assertEquals("Ministère de la Santé", copy.get("organisation").asText());
		assertEquals("2026-11-01", copy.get("startDate").asText());
		assertTrue(copy.get("endDate").isNull());
		assertEquals("ACTIVE", copy.get("status").asText());
		assertEquals("CARDS", copy.get("recognition").asText());
		assertEquals(2, copy.get("maxUsesPerDay").asInt());
		assertTrue(copy.get("maxUsesPerMonth").isNull());
		assertEquals(300.0, copy.get("maxAmountPerMonth").asDouble());
		assertEquals("MS", copy.get("cardPrefix").asText());
		assertEquals(5, copy.get("cardDigits").asInt());
		for (String hidden : new String[] { "id", "lastCardSeq", "origin", "createdBy", "active" }) {
			assertFalse(copy.has(hidden), hidden);
		}
		assertEquals(first.order, pull(b, "").order, "every store, also one never named");
	}

	@Test
	@DisplayName("A generation is one bulk record: one update of the sequence, every card CARD:<number> with its convention's code")
	void generationInOneRecord() {
		long id = convention("MIN");
		Pulled before = pull(a, "");
		int updates = tables.sequenceUpdates;

		generate(id, 3);
		assertEquals(updates + 1, tables.sequenceUpdates, "the three cards in one update of the sequence");

		Pulled cards = pull(a, before.cursor);
		assertEquals(Arrays.asList("CARD:MIN-00001", "CARD:MIN-00002", "CARD:MIN-00003"), cards.order);
		JsonNode card = cards.records.get("CARD:MIN-00002");
		assertEquals("CARD", card.get("kind").asText());
		assertEquals("MIN-00002", card.get("cardNumber").asText());
		assertEquals("MIN", card.get("conventionCode").asText());
		assertEquals("ACTIVE", card.get("status").asText());
		assertTrue(card.get("holderName").isNull());
		assertTrue(card.get("holderEmployeeNo").isNull());
		assertEquals(6, card.size(), "kind, number, convention, status, holder name, employee number: nothing else");
	}

	@Test
	@DisplayName("Never the holder's phone nor exported_at; a change of the phone alone sends nothing; the export sends nothing")
	void noPhoneNoExport() {
		long id = convention("MIN");
		generate(id, 1);
		long cardId = cardsOf(id).get(0).getId();
		String cursor = pull(a, "").cursor;

		ConventionCards.CardForm holder = new ConventionCards.CardForm();
		holder.holderName = "Sami Ben Salah";
		holder.holderPhone = "22333444";
		holder.holderEmployeeNo = "E-17";
		bed.tx(() -> bed.cardService.holder(id, cardId, holder, "admin"));
		Pulled named = pull(a, cursor);
		JsonNode card = named.records.get("CARD:MIN-00001");
		assertEquals("Sami Ben Salah", card.get("holderName").asText());
		assertEquals("E-17", card.get("holderEmployeeNo").asText());
		assertFalse(card.toString().contains("22333444"), "the phone never travels");
		assertFalse(card.has("holderPhone"));
		assertFalse(card.has("exportedAt"));

		long numberBefore = sequence();
		holder.holderPhone = "99888777";
		bed.tx(() -> bed.cardService.holder(id, cardId, holder, "admin"));
		assertEquals(numberBefore, sequence(), "the phone alone: nothing recorded");

		bed.tx(() -> bed.cardService.export(id, "ACTIVE", false, "admin"));
		assertEquals(numberBefore, sequence(), "the export stamps exported_at, which never travels");
		assertTrue(pull(a, named.cursor).order.isEmpty());
	}

	@Test
	@DisplayName("Block and unblock: the cards changed only, in one record; the cards already in that status send nothing")
	void blockUnblock() {
		long id = convention("MIN");
		generate(id, 4);
		List<ConventionCard> cards = cardsOf(id);
		String cursor = pull(a, "").cursor;
		int updates = tables.sequenceUpdates;

		ConventionCards.StatusForm block = new ConventionCards.StatusForm();
		block.status = "BLOCKED";
		block.ids = Arrays.asList(cards.get(1).getId(), cards.get(3).getId());
		bed.tx(() -> bed.cardService.setStatus(id, block, "admin"));
		assertEquals(updates + 1, tables.sequenceUpdates, "one bulk record");
		Pulled blocked = pull(a, cursor);
		assertEquals(Arrays.asList("CARD:MIN-00002", "CARD:MIN-00004"), blocked.order);
		assertEquals("BLOCKED", blocked.records.get("CARD:MIN-00004").get("status").asText());

		block.ids = Arrays.asList(cards.get(1).getId(), cards.get(2).getId()); // 2 already blocked, 3 not
		bed.tx(() -> bed.cardService.setStatus(id, block, "admin"));
		assertEquals(Collections.singletonList("CARD:MIN-00003"), pull(a, blocked.cursor).order);

		long numberBefore = sequence();
		bed.tx(() -> bed.cardService.setStatus(id, block, "admin")); // nothing changes
		assertEquals(numberBefore, sequence());

		ConventionCards.StatusForm unblock = new ConventionCards.StatusForm();
		unblock.status = "ACTIVE";
		unblock.ids = Collections.singletonList(cards.get(3).getId());
		bed.tx(() -> bed.cardService.setStatus(id, unblock, "admin"));
		Pulled after = pull(a, "");
		assertEquals("ACTIVE", after.records.get("CARD:MIN-00004").get("status").asText());
		assertEquals("BLOCKED", after.records.get("CARD:MIN-00002").get("status").asText());
	}

	@Test
	@DisplayName("One card by hand and an import: their cards in one record each; the refused lines send nothing")
	void addAndImport() {
		long id = convention("MIN");
		String cursor = pull(a, "").cursor;
		ConventionCards.CardForm one = new ConventionCards.CardForm();
		one.number = "min-77";
		bed.tx(() -> bed.cardService.add(id, one, "admin"));
		Pulled added = pull(a, cursor);
		assertEquals(Collections.singletonList("CARD:MIN-77"), added.order);

		int updates = tables.sequenceUpdates;
		byte[] file = xlsx(new String[] { "Card number", "Holder name" }, new String[] { "MIN-100", "Ali" },
				new String[] { "MIN-77", "" }, new String[] { "MIN-101", "" }, new String[] { "bad number!", "" });
		Map<String, Object> answer = bed.tx(() -> bed.cardImport.run(id, file, "cartes.xlsx", "admin"));
		assertEquals(2, ((Number) answer.get("accepted")).intValue());
		assertEquals(updates + 1, tables.sequenceUpdates, "the accepted cards in one update of the sequence");
		Pulled imported = pull(a, added.cursor);
		assertEquals(Arrays.asList("CARD:MIN-100", "CARD:MIN-101"), imported.order);
		assertEquals("Ali", imported.records.get("CARD:MIN-100").get("holderName").asText());
	}

	@Test
	@DisplayName("Edited: a change the stores see is recorded; a save that changes nothing records nothing")
	void edited() {
		long id = convention("MIN");
		String cursor = pull(a, "").cursor;
		long numberBefore = sequence();

		bed.tx(() -> bed.service.update(id, ConventionTestBed.form("MIN"), "admin"));
		assertEquals(numberBefore, sequence(), "the same form again");

		ConventionService.Form form = ConventionTestBed.form("MIN");
		form.maxUsesPerMonth = 10;
		bed.tx(() -> bed.service.update(id, form, "admin"));
		Pulled edited = pull(a, cursor);
		assertEquals(Collections.singletonList("CONV:MIN"), edited.order);
		assertEquals(10, edited.records.get("CONV:MIN").get("maxUsesPerMonth").asInt());
	}

	@Test
	@DisplayName("Suspended and reactivated: each recorded; the same status again records nothing")
	void suspendReactivate() {
		long id = convention("MIN");
		String cursor = pull(a, "").cursor;
		bed.tx(() -> bed.service.setStatus(id, "SUSPENDED", "admin"));
		Pulled suspended = pull(a, cursor);
		assertEquals("SUSPENDED", suspended.records.get("CONV:MIN").get("status").asText());

		long numberBefore = sequence();
		bed.tx(() -> bed.service.setStatus(id, "SUSPENDED", "admin"));
		assertEquals(numberBefore, sequence());

		bed.tx(() -> bed.service.setStatus(id, "ACTIVE", "admin"));
		assertEquals("ACTIVE", pull(a, suspended.cursor).records.get("CONV:MIN").get("status").asText());
	}

	@Test
	@DisplayName("Deleted (a convention without a card): every store gets its code as removed")
	void deleted() {
		long id = convention("OLD");
		String cursor = pull(a, "").cursor;
		bed.tx(() -> bed.service.delete(id));
		Pulled after = pull(a, cursor);
		assertTrue(after.records.isEmpty());
		assertEquals(Collections.singletonList("CONV:OLD"), after.removed);
		assertEquals(Collections.singletonList("CONV:OLD"), pull(b, "").removed, "also a store that never had it");
	}

	@Test
	@DisplayName("Startup backfill: the conventions first, then their cards, every store; the next start adds nothing")
	void backfill() {
		hooks(false); // made before step 6: no change row
		long min = convention("MIN");
		long poste = convention("POSTE");
		generate(min, 2);
		generate(poste, 1);
		assertTrue(tables.changes.isEmpty());

		feed.initialise();
		assertEquals(Arrays.asList("CONV:MIN", "CONV:POSTE", "CARD:MIN-00001", "CARD:MIN-00002", "CARD:POSTE-00001"),
				pull(a, "").order);
		assertEquals(5L, sequence());
		feed.initialise();
		assertEquals(5L, sequence(), "the next start adds nothing");
	}

	@Test
	@DisplayName("A head office without conventions (the module off: no service calls the hooks) still answers the domain, empty")
	void moduleOff() {
		hooks(false);
		feed.initialise();
		CopiesDownAnswerDTO page = bed.tx(() -> feed.pull(a, "CONVENTIONS", "", null));
		assertEquals("CONVENTIONS", page.getDomain());
		assertTrue(page.getRecords().isEmpty() && page.getRemoved().isEmpty());
		assertEquals("0", page.getCursor());
	}

	@Test
	@DisplayName("5,000 cards generated at once: one update of the sequence, 5,000 rows for every store, 10 pages of 500")
	void fiveThousandCards() {
		long id = convention("MIN");
		String cursor = pull(a, "").cursor;
		int updates = tables.sequenceUpdates;
		int rowsBefore = tables.changes.size();

		long started = System.nanoTime();
		generate(id, 5000);
		long generated = System.nanoTime();
		assertEquals(updates + 1, tables.sequenceUpdates);
		assertEquals(rowsBefore + 5000, tables.changes.size(), "one row per card, every store (store_id null)");
		assertTrue(tables.changes.stream().skip(rowsBefore).allMatch(c -> c.getStoreId() == null));

		List<String> pages = new ArrayList<>();
		String at = cursor;
		boolean more = true;
		int count = 0;
		while (more) {
			String from = at;
			CopiesDownAnswerDTO page = bed.tx(() -> feed.pull(b, "CONVENTIONS", from, 500));
			pages.add(page.getCursor());
			count += page.getRecords().size();
			at = page.getCursor();
			more = page.isMore();
		}
		long pulled = System.nanoTime();
		assertEquals(5000, count);
		assertEquals(10, pages.size());
		System.out.printf("5,000 cards: generated and recorded in %d ms, pulled in 10 pages in %d ms (H2, in-memory feed)%n",
				(generated - started) / 1_000_000, (pulled - generated) / 1_000_000);
	}

	// ─── Helpers ─────────────────────────────────────────────────

	private static Store store(Long id, String code) {
		Store store = new Store();
		store.setId(id);
		store.setCode(code);
		return store;
	}

	/** An .xlsx whose first sheet holds these rows of text cells. */
	private static byte[] xlsx(String[]... rows) {
		try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
			Sheet sheet = workbook.createSheet("Cartes");
			for (int r = 0; r < rows.length; r++) {
				Row row = sheet.createRow(r);
				for (int c = 0; c < rows[r].length; c++) {
					row.createCell(c).setCellValue(rows[r][c]);
				}
			}
			workbook.write(out);
			return out.toByteArray();
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}
}
