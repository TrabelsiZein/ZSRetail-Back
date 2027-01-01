package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.ItemSubFamilyRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.headoffice.controller.HoListExportAPI;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.HoTicketLine;
import com.digithink.zsretail.headoffice.model.HoTicketPayment;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoSessionRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ConsolidatedSalesService.HistoryQuery;
import com.digithink.zsretail.headoffice.service.HoTicketsExport.LineRow;
import com.digithink.zsretail.headoffice.service.HoTicketsExport.Row;
import com.digithink.zsretail.headoffice.service.HoTicketsExport.TicketsFile;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.14.0, the two Excel files of the head office's tickets (docs/modules/list-exports.md), on H2 with the real queries: the
 * tickets of the list's filters, their payments by method, their lines, the lines counted for the limit, the right.
 */
class HoTicketsExportTest {

	private static final String RIGHT = "read:admin-headoffice-tickets";
	/** More than two blocks of tickets, and of item codes. */
	private static final int MANY = 2100;

	private static AnnotationConfigApplicationContext context;
	private static HoTicketsExport export;
	private static ConsolidatedSalesService list;
	private static Store gremda;
	private static Store lafrane;
	private static Store many;

	@BeforeAll
	static void database() {
		context = JpaContext.start("ho-tickets-export", "headoffice", Collections.singletonMap("node.type", "HEAD_OFFICE"),
				HoTicketsExport.class);
		export = context.getBean(HoTicketsExport.class);
		HoTicketRepository tickets = context.getBean(HoTicketRepository.class);
		StoreRepository stores = context.getBean(StoreRepository.class);
		list = new ConsolidatedSalesService(tickets, context.getBean(HoSessionRepository.class),
				context.getBean(HoReturnRepository.class), stores, null);
		gremda = store("GREMDA", "Boutique Gremda");
		lafrane = store("LAFRANE", "Boutique Lafrane");
		many = store("MANY", "Boutique Many");
		Convention convention = new Convention();
		convention.setCode("SANTE");
		convention.setName("Convention Santé");
		convention.setOrganisation("Santé");
		convention.setStartDate(at(1).toLocalDate());
		context.getBean(ConventionRepository.class).save(convention);
		ItemFamily family = new ItemFamily();
		family.setCode("FEMME");
		family.setName("Femme");
		context.getBean(ItemFamilyRepository.class).save(family);
		ItemSubFamily subFamily = new ItemSubFamily();
		subFamily.setCode("ROBES");
		subFamily.setName("Robes");
		subFamily.setItemFamily(family);
		context.getBean(ItemSubFamilyRepository.class).save(subFamily);
		Item dress = item("DRESS");
		dress.setVariantDescription("38 / Noir");
		dress.setItemFamily(family);
		dress.setItemSubFamily(subFamily);
		context.getBean(ItemRepository.class).save(dress);

		HoTicket full = ticket(gremda, "T-1", at(10));
		full.setCashierLogin("cash1");
		full.setCashierName("Caissier Un");
		full.setSessionNumber("S-1");
		full.setCustomerCode("C-1");
		full.setCustomerName("Client Un");
		full.setLoyaltyCardNumber("FID-1");
		full.setConventionCode("SANTE");
		full.setSubtotal(100.0);
		full.setTaxAmount(19.0);
		full.setDiscountAmount(5.0);
		full.setLoyaltyDeductionAmount(2.0);
		full.setTotalAmount(119.1);
		full.setPaidAmount(120.0);
		full.setChangeAmount(0.9);
		full.setLoyaltyPointsEarned(11);
		full.setLoyaltyPointsRedeemed(20);
		full.setInvoiceNumber("F-1");
		full.setExchangeReturnNumber("R-9");
		full.setNotes("Livrer");
		payment(full, 1, "CASH", "Espèces", 0.1);
		payment(full, 2, "CARD", "Carte", 100.0);
		payment(full, 3, "CASH", "Espèces", 0.2);
		payment(full, 4, null, null, 19.8);
		// Saved out of order; every piece of the shirt is free: a paid line of quantity 0 beside the free one
		line(full, 4, "TAX_STAMP", 1, 0.1);
		HoTicketLine free = line(full, 3, "SHIRT", 1, 0.0);
		free.setDiscountPercentage(100.0);
		free.setDiscountAmount(49.9);
		free.setDiscountSource("PROMOTION");
		free.setPromotionCode("P-1");
		free.setPromotionName("Une chemise offerte");
		line(full, 2, "SHIRT", 0, 0.0);
		HoTicketLine sold = line(full, 1, "DRESS", 2, 126.0);
		sold.setSellerCode("VND-1");
		sold.setSellerName("Rim");
		sold.setVatPercent(19);
		sold.setVatAmount(20.118);
		sold.setLineTotal(105.882);
		sold.setUnitPrice(52.941);
		sold.setUnitPriceIncludingVat(63.0);
		HoTicket empty = ticket(lafrane, "T-1", at(11));
		empty.setCashierLogin("cash2");
		empty.setStatus("CANCELLED");
		empty.setConventionCode("GONE");
		HoTicket other = ticket(lafrane, "T-2", at(12));
		payment(other, 1, "CHQ", "Chèque", 10.0);
		line(other, 1, "UNKNOWN", 1, 10.0);
		tickets.saveAll(Arrays.asList(full, empty, other));

		List<HoTicket> lots = new ArrayList<>();
		for (int k = 0; k < MANY; k++) {
			HoTicket ticket = ticket(many, "M-" + k, at(20).plusMinutes(k));
			payment(ticket, 1, "CASH", "Espèces", k + 1.0);
			line(ticket, 1, "I-" + k, 1, 1.0);
			line(ticket, 2, "DRESS", 1, 1.0);
			lots.add(ticket);
		}
		tickets.saveAll(lots);
		context.getBean(ItemRepository.class).saveAll(IntStream.range(0, MANY).mapToObj(k -> {
			Item item = item("I-" + k);
			item.setVariantDescription("V" + k);
			return item;
		}).collect(Collectors.toList()));
	}

	@AfterAll
	static void close() {
		context.close();
	}

	private static LocalDateTime at(int day) {
		return LocalDateTime.of(2026, 6, day, 9, 30);
	}

	private static Store store(String code, String name) {
		Store store = new Store();
		store.setCode(code);
		store.setName(name);
		store.setApiKeyHash(code);
		return context.getBean(StoreRepository.class).save(store);
	}

	private static Item item(String code) {
		Item item = new Item();
		item.setItemCode(code);
		item.setName(code);
		return item;
	}

	private static HoTicket ticket(Store store, String number, LocalDateTime date) {
		HoTicket ticket = new HoTicket();
		ticket.setStore(store);
		ticket.setSalesNumber(number);
		ticket.setSalesDate(date);
		ticket.setStatus("COMPLETED");
		return ticket;
	}

	private static HoTicketLine line(HoTicket ticket, int lineNo, String code, int quantity, double total) {
		HoTicketLine line = new HoTicketLine();
		line.setTicket(ticket);
		line.setLineNo(lineNo);
		line.setItemCode(code);
		line.setItemName("Name of " + code);
		line.setQuantity(BigDecimal.valueOf(quantity));
		line.setLineTotalIncludingVat(total);
		ticket.getLines().add(line);
		return line;
	}

	private static void payment(HoTicket ticket, int lineNo, String code, String name, double amount) {
		HoTicketPayment payment = new HoTicketPayment();
		payment.setTicket(ticket);
		payment.setLineNo(lineNo);
		payment.setPaymentMethodCode(code);
		payment.setPaymentMethodName(name);
		payment.setAmount(amount);
		ticket.getPayments().add(payment);
	}

	private static HistoryQuery query(Store store, String from, String to, String number, String status, String session) {
		return HistoryQuery.of(0, 200, store == null ? null : store.getId(), from, to, number, status, session);
	}

	/** The three tickets written by hand. */
	private static HistoryQuery few() {
		return query(null, null, "2026-06-15", null, null, null);
	}

	@Test
	@DisplayName("Tickets: every value, the payments added by method, the methods by name")
	void tickets() {
		TicketsFile file = export.tickets(few(), 3);
		assertEquals(Arrays.asList("LAFRANE T-2", "LAFRANE T-1", "GREMDA T-1"), file.getRows().stream()
				.map(r -> r.getStoreCode() + " " + r.getSalesNumber()).collect(Collectors.toList()));
		assertEquals("[-=-, CARD=Carte, CHQ=Chèque, CASH=Espèces]", file.getPaymentMethods().stream()
				.map(m -> m.getCode() + "=" + m.getName()).collect(Collectors.toList()).toString());
		Row row = file.getRows().get(2);
		assertEquals("Boutique Gremda", row.getStoreName());
		assertEquals(at(10), row.getSalesDate());
		assertEquals("COMPLETED", row.getStatus());
		assertEquals("Caissier Un", row.getCashier());
		assertEquals("S-1", row.getSessionNumber());
		assertEquals("C-1", row.getCustomerCode());
		assertEquals("Client Un", row.getCustomerName());
		assertEquals("FID-1", row.getLoyaltyCardNumber());
		assertEquals("SANTE", row.getConventionCode());
		assertEquals("Convention Santé", row.getConventionName());
		assertEquals(100.0, row.getSubtotal());
		assertEquals(19.0, row.getTaxAmount());
		assertEquals(5.0, row.getDiscountAmount());
		assertEquals(2.0, row.getLoyaltyDeductionAmount());
		assertEquals(119.1, row.getTotalAmount());
		assertEquals(3, row.getPayments().size());
		assertEquals(0.3, row.getPayments().get("CASH"));
		assertEquals(100.0, row.getPayments().get("CARD"));
		assertEquals(19.8, row.getPayments().get("-"));
		assertEquals(120.0, row.getPaidAmount());
		assertEquals(0.9, row.getChangeAmount());
		assertEquals(11, row.getLoyaltyPointsEarned());
		assertEquals(20, row.getLoyaltyPointsRedeemed());
		assertEquals("F-1", row.getInvoiceNumber());
		assertEquals("R-9", row.getExchangeReturnNumber());
		assertEquals("Livrer", row.getNotes());
		Row empty = file.getRows().get(1);
		assertEquals("cash2", empty.getCashier(), "the login without a name");
		assertEquals("GONE", empty.getConventionCode());
		assertNull(empty.getConventionName(), "a store's own convention");
		assertTrue(empty.getPayments().isEmpty());
	}

	@Test
	@DisplayName("With the lines: each line in the ticket's order, quantity 0 and stamp included; a ticket without lines has one row")
	void lines() {
		List<LineRow> rows = export.lines(few(), 6);
		assertEquals(Arrays.asList("LAFRANE T-2 UNKNOWN 1", "LAFRANE T-1 null null", "GREMDA T-1 DRESS 2", "GREMDA T-1 SHIRT 0",
				"GREMDA T-1 SHIRT 1", "GREMDA T-1 TAX_STAMP 1"),
				rows.stream().map(r -> r.getStoreCode() + " " + r.getSalesNumber() + " " + r.getItemCode() + " " + r.getQuantity())
						.collect(Collectors.toList()));
		LineRow dress = rows.get(2);
		assertEquals("Boutique Gremda", dress.getStoreName());
		assertEquals(at(10), dress.getSalesDate());
		assertEquals("COMPLETED", dress.getStatus());
		assertEquals("Caissier Un", dress.getCashier());
		assertEquals("S-1", dress.getSessionNumber());
		assertEquals("C-1", dress.getCustomerCode());
		assertEquals("Client Un", dress.getCustomerName());
		assertEquals("Name of DRESS", dress.getItemName(), "the line's name, as the store sent it");
		assertEquals("38 / Noir", dress.getVariantDescription());
		assertEquals("Femme", dress.getFamilyName());
		assertEquals("Robes", dress.getSubFamilyName());
		assertEquals("VND-1", dress.getSellerCode());
		assertEquals("Rim", dress.getSellerName());
		assertEquals(52.941, dress.getUnitPrice());
		assertEquals(63.0, dress.getUnitPriceIncludingVat());
		assertEquals(19, dress.getVatPercent());
		assertEquals(20.118, dress.getVatAmount());
		assertEquals(105.882, dress.getLineTotal());
		assertEquals(126.0, dress.getLineTotalIncludingVat());
		assertNull(dress.getDiscountPercentage());
		LineRow free = rows.get(4);
		assertEquals(100.0, free.getDiscountPercentage());
		assertEquals(49.9, free.getDiscountAmount());
		assertEquals("PROMOTION", free.getDiscountSource());
		assertEquals("P-1", free.getPromotionCode());
		assertEquals("Une chemise offerte", free.getPromotionName());
		assertNull(rows.get(0).getFamilyName(), "a code the head office does not know");
	}

	@Test
	@DisplayName("No total, payment or stamp of the ticket on a line; an empty value is not sent")
	void linesHoldNoTotal() throws Exception {
		String json = new ObjectMapper().registerModule(new JavaTimeModule()).writeValueAsString(export.lines(few(), 6));
		for (String field : Arrays.asList("totalAmount", "paidAmount", "payments", "subtotal", "taxAmount", "null")) {
			assertFalse(json.contains(field), field);
		}
	}

	@Test
	@DisplayName("Each filter, the convention too, gives the list's tickets in the list's order, in both files")
	@SuppressWarnings("unchecked")
	void sameAsTheList() {
		for (HistoryQuery page : Arrays.asList(query(null, null, null, null, null, null), query(gremda, null, null, null, null, null),
				query(null, "2026-06-11", "2026-06-12", null, null, null), query(null, null, null, "t-1", null, null),
				query(null, null, null, null, "CANCELLED", null), query(null, null, null, null, "refunded", null),
				query(null, null, null, null, null, "S-1"), query(lafrane, "2026-06-12T09:30", null, "T", "all", ""),
				few().withConvention("SANTE"), query(lafrane, null, null, null, null, null).withConvention("SANTE"),
				query(null, null, null, null, null, null).withConvention("GONE"))) {
			Map<String, Object> answer = list.tickets(page);
			List<String> shown = ((List<Map<String, Object>>) answer.get("content")).stream()
					.map(row -> row.get("storeCode") + " " + row.get("salesNumber")).collect(Collectors.toList());
			List<String> file = export.tickets(page, ExportLimit.MAX_ROWS).getRows().stream()
					.map(row -> row.getStoreCode() + " " + row.getSalesNumber()).collect(Collectors.toList());
			assertEquals(((Long) answer.get("totalElements")).intValue(), file.size());
			assertEquals(shown, file.subList(0, shown.size()));
			assertEquals(file, export.lines(page, ExportLimit.MAX_ROWS).stream()
					.map(row -> row.getStoreCode() + " " + row.getSalesNumber()).distinct().collect(Collectors.toList()));
		}
	}

	@Test
	@DisplayName("More than a block of tickets and of items: each with its own payment, each line with its own item")
	void blocks() {
		HistoryQuery query = query(many, null, null, null, null, null);
		List<Row> rows = export.tickets(query, ExportLimit.MAX_ROWS).getRows();
		List<LineRow> lines = export.lines(query, ExportLimit.MAX_ROWS);
		assertEquals(MANY, rows.size());
		assertEquals(2 * MANY, lines.size());
		for (int k = 0; k < MANY; k++) {
			int number = MANY - 1 - k;
			assertEquals("M-" + number, rows.get(k).getSalesNumber());
			assertEquals(number + 1.0, rows.get(k).getPayments().get("CASH"));
			assertEquals("I-" + number, lines.get(2 * k).getItemCode());
			assertEquals("V" + number, lines.get(2 * k).getVariantDescription());
			assertEquals("Robes", lines.get(2 * k + 1).getSubFamilyName());
		}
	}

	@Test
	@DisplayName("The limit counts the tickets in one file, the lines in the other")
	void limit() {
		HistoryQuery query = query(many, null, null, null, null, null);
		assertEquals(MANY, export.tickets(query, MANY).getRows().size());
		assertEquals("{total=2100, max=2099}", assertThrows(ExportLimit.TooManyRows.class, () -> export.tickets(query, MANY - 1))
				.body().get("params").toString());
		assertEquals(2 * MANY, export.lines(query, 2 * MANY).size());
		assertEquals("{total=4200, max=4199}", assertThrows(ExportLimit.TooManyRows.class, () -> export.lines(query, 2 * MANY - 1))
				.body().get("params").toString());
	}

	@Test
	@DisplayName("The addresses: 403 without the page's right, 400 for a date it cannot read, else the rows, the convention kept")
	void address() {
		CurrentUserProvider users = mock(CurrentUserProvider.class);
		HoListExportAPI api = new HoListExportAPI(export, null, null, null, users);
		assertEquals(403, api.tickets(null, null, null, null, null, null, null).getStatusCodeValue());
		assertEquals(403, api.ticketLines(null, null, null, null, null, null, null).getStatusCodeValue());

		when(users.currentUserHasPermission(RIGHT)).thenReturn(true);
		assertEquals(400, api.tickets(null, "yesterday", null, null, null, null, null).getStatusCodeValue());
		assertEquals(400, api.ticketLines(null, "yesterday", null, null, null, null, null).getStatusCodeValue());
		ResponseEntity<?> tickets = api.tickets(null, null, null, null, null, null, "SANTE");
		assertEquals(1, ((TicketsFile) tickets.getBody()).getRows().size());
		ResponseEntity<?> lines = api.ticketLines(null, null, null, null, null, null, "SANTE");
		assertEquals(4, ((List<?>) ((Map<?, ?>) lines.getBody()).get("rows")).size());
	}
}
