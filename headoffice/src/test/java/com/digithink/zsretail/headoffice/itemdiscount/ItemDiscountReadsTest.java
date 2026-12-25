package com.digithink.zsretail.headoffice.itemdiscount;

import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.TODAY;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.add;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.line;
import static java.util.Arrays.asList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.hibernate.Session;
import org.hibernate.query.NativeQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.dto.ItemCatalogueLineDTO;
import com.digithink.zsretail.core.dto.ItemDiscountsDTO;
import com.digithink.zsretail.core.repository.ItemCatalogueQuery;
import com.digithink.zsretail.core.repository.ItemDiscountRepository;
import com.digithink.zsretail.core.service.ItemCatalogueService;
import com.digithink.zsretail.core.service.ItemDiscountReads;
import com.digithink.zsretail.core.service.ItemDiscounts;
import com.digithink.zsretail.headoffice.dto.ItemCatalogueCardDTO;

import com.digithink.zsretail.headoffice.service.HoItemCatalogueService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** 3.12.0 (ZEN): the discounts per item on the Items page of a head office: the list, its filter, the card. */
class ItemDiscountReadsTest {

	private final ApplicationModeService mode = mock(ApplicationModeService.class);
	private ItemDiscountBed bed;

	@BeforeEach
	void setUp() {
		when(mode.isHeadOffice()).thenReturn(true);
		when(mode.isItemDiscountEnabled()).thenReturn(true);
		bed = new ItemDiscountBed("itemdiscountreads");
		bed.item("A", null, "100");
		bed.item("B", null, "100");
		bed.item("C", null, "100");
		bed.item("N~S", "N", "100");
		bed.item("N~M", "N", "100");
		bed.item("N~OLD", "N", "100", 0, false);
		bed.item("V~1", "V", "100");
		bed.item("V~2", "V", "80");
		bed.imports(add(), line("A", 20), line("N", 10), line("N~S", 30), line("V", null, 50));
		bed.imports(add(0, 5), line("N~OLD", 1), line("V~2", 40));
		bed.imports(add(3, 9), line("B", 15));
		bed.imports(add(4, null), line("A", 25));
	}

	@AfterEach
	void tearDown() {
		bed.close();
	}

	private List<ItemCatalogueLineDTO> list(String discount, boolean activeOnly) {
		ItemCatalogueQuery.Criteria criteria = new ItemCatalogueQuery.Criteria();
		criteria.setActiveOnly(activeOnly);
		new ItemDiscountReads(null, null, mode).filter(criteria, discount, TODAY);
		ItemCatalogueQuery.Built built = ItemCatalogueQuery.build(criteria, true);
		try (Session session = bed.sessions.openSession()) {
			NativeQuery<?> query = session.createNativeQuery(built.getLines());
			NativeQuery<?> count = session.createNativeQuery(built.getCount());
			built.getParameters().forEach(query::setParameter);
			built.getParameters().forEach(count::setParameter);
			List<ItemCatalogueLineDTO> lines = query.getResultList().stream()
					.map(row -> ItemCatalogueService.line((Object[]) row, false)).collect(Collectors.toList());
			assertEquals(lines.size(), ((Number) count.getSingleResult()).intValue(), "the count has the filter too");
			new ItemDiscountReads(bed.jdbc,
					new ItemDiscounts(new JpaRepositoryFactory(session).getRepository(ItemDiscountRepository.class)), mode)
							.lines(lines, activeOnly);
			return lines;
		}
	}

	private static String text(ItemCatalogueLineDTO line) {
		ItemCatalogueLineDTO.Discount d = line.getDiscount();
		return line.getCode() + (d == null ? "" : " " + d.getPercentageMin() + ".." + d.getPercentageMax() + " on " + d.getItems()
				+ (Boolean.TRUE.equals(d.getSameDates()) ? " until " + (d.getEndDate() == null ? "-" : d.getEndDate().toEpochDay()
						- TODAY.toEpochDay()) : "") + (d.getPlanned() == null ? "" : " then " + d.getPlanned().getPercentage()));
	}

	@Test
	@DisplayName("The list: the percentage in force with its dates, the planned one, the lowest and highest of the variants of the status")
	void lines() {
		assertEquals(asList("A 20..20 on 1 until 3 then 25", "B null..null on 0 then 15", "C", "N 10..30 on 2 until -",
				"V 40..50 on 2"), list(null, true).stream().map(ItemDiscountReadsTest::text).collect(Collectors.toList()));
		bed.imports(add(), line("N", 0), line("N~S", 30));
		assertEquals("N 0..30 on 1 until -", text(list(null, true).get(3)), "a variant without one: from 0");
	}

	@Test
	@DisplayName("The filter: in force, planned, neither (for no variant of the line)")
	void filter() {
		assertEquals(asList("A", "N", "V"), codes("WITH"));
		assertEquals(asList("A", "B"), codes("planned"));
		assertEquals(asList("C"), codes("WITHOUT"));
		assertEquals(5, codes("").size());
		bed.imports(add(), line("N", 0));
		assertEquals(asList("C", "N"), codes("WITHOUT"));
	}

	private List<String> codes(String discount) {
		return list(discount, true).stream().map(ItemCatalogueLineDTO::getCode).collect(Collectors.toList());
	}

	@Test
	@DisplayName("The card: the number's and each variant's, its own or from the number, planned, with who, when and the file")
	void card() {
		bed.imports(add(20, null), line("N~M", 50));
		ItemCatalogueCardDTO card = card("N", "N~S", "N~M");
		assertEquals("10", card.getHeader().getDiscounts().getCurrent().getPercentage().toPlainString());
		ItemDiscountsDTO own = card.getVariants().get(0).getDiscounts();
		assertFalse(own.isFromItemNumber());
		assertEquals("30", own.getCurrent().getPercentage().toPlainString());
		assertEquals("zen", own.getCurrent().getBy());
		assertEquals("remises.xlsx", own.getCurrent().getFileName());
		assertEquals(TODAY, own.getCurrent().getAt().toLocalDate());
		ItemDiscountsDTO fromNumber = card.getVariants().get(1).getDiscounts();
		assertTrue(fromNumber.isFromItemNumber());
		assertEquals("10", fromNumber.getCurrent().getPercentage().toPlainString());
		assertEquals(TODAY.plusDays(20), fromNumber.getPlanned().get(0).getStartDate(), "its own planned one");
	}

	private ItemCatalogueCardDTO card(String number, String... codes) {
		ItemCatalogueCardDTO card = new ItemCatalogueCardDTO();
		card.getHeader().setNavItemNo(number);
		for (String code : codes) {
			ItemCatalogueCardDTO.Variant variant = new ItemCatalogueCardDTO.Variant();
			variant.setItemCode(code);
			card.getVariants().add(variant);
		}
		try (Session session = bed.sessions.openSession()) {
			HoItemCatalogueService.discounts(card, new ItemDiscountReads(bed.jdbc,
					new ItemDiscounts(new JpaRepositoryFactory(session).getRepository(ItemDiscountRepository.class)), mode));
		}
		return card;
	}

	/** Of a variant: the current percentage, the planned ones, and "number" after each when the card says it is the number's. */
	private static String text(ItemCatalogueCardDTO.Variant variant) {
		JsonNode sent = new ObjectMapper().registerModule(new JavaTimeModule()).valueToTree(variant).get("discounts");
		if (sent == null) {
			return "none";
		}
		List<String> planned = new ArrayList<>();
		sent.get("planned").forEach(p -> planned.add(p.get("percentage").decimalValue().toPlainString()));
		return (sent.has("current") ? sent.get("current").get("percentage").decimalValue().toPlainString() : "-")
				+ (sent.get("fromItemNumber").booleanValue() ? " number" : "") + ", planned " + planned
				+ (sent.get("plannedFromItemNumber").booleanValue() ? " number" : "");
	}

	private static String text(ItemCatalogueCardDTO card) {
		return card.getVariants().stream().map(ItemDiscountReadsTest::text).collect(Collectors.joining(" | "));
	}

	@Test
	@DisplayName("The card says whose the planned ones of a variant are: its own even alike its number's, its number's, or none")
	void plannedFromItemNumber() {
		for (String number : asList("P", "Q", "R", "T")) {
			bed.item(number + "~1", number, "100");
			bed.item(number + "~2", number, "100");
		}
		bed.imports(add(5, 9), line("P", 30), line("P~1", 30)); // the number and one variant, the same
		bed.imports(add(5, 9), line("Q", 30)); // the number only
		bed.imports(add(5, 9), line("R~1", 30)); // one variant only
		bed.imports(add(), line("T~1", 20)); // its own today, its number's planned
		bed.imports(add(5, 9), line("T", 30));
		assertEquals("-, planned [30] | - number, planned [30] number", text(card("P", "P~1", "P~2")));
		assertEquals("- number, planned [30] number | - number, planned [30] number", text(card("Q", "Q~1", "Q~2")));
		assertEquals("-, planned [30] | none", text(card("R", "R~1", "R~2")));
		assertEquals("20, planned [] | - number, planned [30] number", text(card("T", "T~1", "T~2")));
		assertEquals("30, planned [] | 10 number, planned []", text(card("N", "N~S", "N~M")), "no planned one");
		assertFalse(card("Q", "Q~1").getHeader().getDiscounts().isPlannedFromItemNumber(), "the number's own line");
	}

	@Test
	@DisplayName("An empty table: nothing read for a page nor for a card, the list's statement as before")
	void emptyTable() {
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		ItemDiscountReads reads = new ItemDiscountReads(jdbc, new ItemDiscounts(mock(ItemDiscountRepository.class)) {
			@Override
			public boolean used() {
				return false;
			}
		}, mode);
		ItemCatalogueLineDTO line = new ItemCatalogueLineDTO();
		line.setCode("A");
		reads.lines(asList(line), true);
		HoItemCatalogueService.discounts(new ItemCatalogueCardDTO(), reads);
		assertNull(line.getDiscount());
		verifyNoInteractions(jdbc);
		ItemCatalogueQuery.Criteria criteria = new ItemCatalogueQuery.Criteria();
		reads.filter(criteria, null, TODAY);
		assertEquals(ItemCatalogueQuery.build(new ItemCatalogueQuery.Criteria()).getLines(),
				ItemCatalogueQuery.build(criteria).getLines());
	}

	@Test
	@DisplayName("itemdiscount.enabled off with discounts there: the list, the filter and the card as before 3.12.0, no query")
	void switchedOff() {
		when(mode.isItemDiscountEnabled()).thenReturn(false);
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		ItemDiscounts discounts = mock(ItemDiscounts.class);
		when(discounts.used()).thenReturn(true);
		ItemDiscountReads reads = new ItemDiscountReads(jdbc, discounts, mode);
		ItemCatalogueLineDTO line = new ItemCatalogueLineDTO();
		line.setCode("A");
		reads.lines(asList(line), true);
		HoItemCatalogueService.discounts(new ItemCatalogueCardDTO(), reads);
		assertNull(line.getDiscount());
		ItemCatalogueQuery.Criteria criteria = new ItemCatalogueQuery.Criteria();
		reads.filter(criteria, "WITH", TODAY);
		assertTrue(criteria.getItemConditions().isEmpty());
		assertTrue(criteria.getItemParameters().isEmpty());
		verifyNoInteractions(jdbc);
	}

	@Test
	@DisplayName("At a store: shown once its head office sent one, without the setting, and without who, when nor the file")
	void atAStore() {
		when(mode.isHeadOffice()).thenReturn(false);
		when(mode.isItemDiscountEnabled()).thenReturn(false);
		ItemDiscounts discounts = mock(ItemDiscounts.class);
		when(discounts.used()).thenReturn(true);
		ItemDiscountReads reads = new ItemDiscountReads(bed.jdbc, discounts, mode);
		assertTrue(reads.shown());
		ItemCatalogueLineDTO line = new ItemCatalogueLineDTO();
		line.setCode("A");
		line.setSingle(true);
		line.setVariants(1);
		reads.lines(asList(line), true);
		assertEquals("A 20..20 on 1 until 3 then 25", text(line));
		ItemDiscountsDTO own = reads.of(null, asList("A")).get("a");
		assertEquals(TODAY.plusDays(3), own.getCurrent().getEndDate(), "until the next one");
		assertEquals("25", own.getPlanned().get(0).getPercentage().toPlainString());
		assertNull(own.getCurrent().getBy());
		assertNull(own.getCurrent().getAt());
		assertNull(own.getCurrent().getFileName());
		ItemDiscountsDTO variant = reads.of("N", asList("N~M")).get("n~m");
		assertTrue(variant.isFromItemNumber());
		assertEquals("10", variant.getCurrent().getPercentage().toPlainString());
		assertTrue(reads.of(null, asList("C")).isEmpty(), "none for this one");
		ItemCatalogueQuery.Criteria criteria = new ItemCatalogueQuery.Criteria();
		reads.filter(criteria, "WITH", TODAY);
		assertEquals(1, criteria.getItemConditions().size());

		when(discounts.used()).thenReturn(false);
		criteria = new ItemCatalogueQuery.Criteria();
		reads.filter(criteria, "WITH", TODAY);
		assertTrue(criteria.getItemConditions().isEmpty(), "none received: the statement as before");
		assertFalse(reads.shown());
	}

	@Test
	@DisplayName("One WARN at the start: only with the switch off and a discount in force or planned, never for ended ones only")
	void warnedAtTheStart() {
		assertEquals(0, warnings(true));
		assertEquals(1, warnings(false));
		assertEquals("80.000", bed.pays("A"), "the price does not look at the switch");
		bed.jdbc.update("delete from item_discount where start_date > ?", java.sql.Date.valueOf(TODAY));
		bed.jdbc.update("update item_discount set start_date = ?, end_date = ?", java.sql.Date.valueOf(TODAY.minusDays(9)),
				java.sql.Date.valueOf(TODAY.minusDays(1)));
		assertEquals(0, warnings(false));
	}

	private int warnings(boolean on) {
		when(mode.isItemDiscountEnabled()).thenReturn(on);
		ItemDiscounts discounts = mock(ItemDiscounts.class);
		when(discounts.used()).thenReturn(true);
		ListAppender<ILoggingEvent> said = new ListAppender<>();
		said.start();
		Logger logger = (Logger) LoggerFactory.getLogger(ItemDiscountReads.class);
		logger.addAppender(said);
		try {
			new ItemDiscountReads(bed.jdbc, discounts, mode).warnWhenOff();
		} finally {
			logger.detachAppender(said);
		}
		said.list.forEach(e -> assertTrue(e.getLevel() == Level.WARN && e.getFormattedMessage()
				.startsWith("Discounts per item: itemdiscount.enabled is off but 6 item codes"), e.getFormattedMessage()));
		return said.list.size();
	}
}
