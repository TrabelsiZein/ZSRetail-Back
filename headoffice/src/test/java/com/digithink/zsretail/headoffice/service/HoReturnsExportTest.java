package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.headoffice.controller.HoListExportAPI;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.HoReturnLine;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoSessionRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ConsolidatedSalesService.HistoryQuery;
import com.digithink.zsretail.headoffice.service.HoReturnsExport.LineRow;
import com.digithink.zsretail.headoffice.service.HoReturnsExport.Row;

/**
 * 3.14.0, the Excel file of the head office's returns (docs/modules/list-exports.md), on H2 with the real queries: the
 * returns of the list's filters, all of them, in its order; the original ticket of the store that sold it; the limit; the right.
 */
class HoReturnsExportTest {

	private static final String RIGHT = "read:admin-headoffice-returns";
	/** More than two blocks of original tickets. */
	private static final int MANY = 2100;

	private static AnnotationConfigApplicationContext context;
	private static HoReturnsExport export;
	private static ConsolidatedSalesService list;
	private static Store gremda;
	private static Store lafrane;
	private static Store many;

	@BeforeAll
	static void database() {
		context = JpaContext.start("ho-returns-export", "headoffice", Collections.emptyMap());
		HoReturnRepository returns = context.getBean(HoReturnRepository.class);
		HoTicketRepository tickets = context.getBean(HoTicketRepository.class);
		StoreRepository stores = context.getBean(StoreRepository.class);
		export = new HoReturnsExport(returns, tickets, stores, context.getBean(ItemRepository.class));
		list = new ConsolidatedSalesService(tickets, context.getBean(HoSessionRepository.class), returns, stores, null);
		gremda = store("GREMDA", "Boutique Gremda");
		lafrane = store("LAFRANE", "Boutique Lafrane");
		many = store("MANY", "Boutique Many");
		// The same ticket number in two stores
		tickets.save(ticket(gremda, "T-1", at(1)));
		tickets.save(ticket(lafrane, "T-1", at(2)));

		HoReturn voucher = returned(gremda, "R-1", at(10), "RETURN_VOUCHER", 45.5, "T-1");
		voucher.setVoucherNumber("BR-1");
		voucher.setVoucherAmount(45.5);
		voucher.setVoucherExpiryDate(LocalDate.of(2027, 6, 10));
		voucher.setCashierLogin("cash1");
		voucher.setCashierName("Caissier Un");
		voucher.setSessionNumber("S-1");
		voucher.setNotes("Taille");
		HoReturn exchange = returned(gremda, "R-2", at(11), "RETURN_VOUCHER", 30.0, "T-1");
		exchange.setOriginalStoreCode("LAFRANE");
		exchange.setExchangeSalesNumber("T-9");
		exchange.setVoucherForfeitedAmount(2.5);
		exchange.setCashierLogin("cash2");
		HoReturn waiting = returned(lafrane, "R-3", at(12), "SIMPLE_RETURN", 10.0, "T-404");
		HoReturn gone = returned(lafrane, "R-4", at(12), "SIMPLE_RETURN", 5.0, "T-1");
		gone.setOriginalStoreCode("CLOSED-STORE");
		// Saved out of order; R-3 and R-4 have no line
		line(voucher, 2, "SHIRT", 1).setNotes("Tache");
		line(voucher, 1, "DRESS", 2).setSellerCode("VND-1");
		line(exchange, 1, "UNKNOWN", 1);
		returns.saveAll(Arrays.asList(voucher, exchange, waiting, gone));
		Item dress = new Item();
		dress.setItemCode("DRESS");
		dress.setName("Robe");
		dress.setVariantDescription("38 / Noir");
		context.getBean(ItemRepository.class).save(dress);

		tickets.saveAll(java.util.stream.IntStream.range(0, MANY)
				.mapToObj(k -> ticket(many, "M-" + k, at(1).plusMinutes(k))).collect(Collectors.toList()));
		returns.saveAll(java.util.stream.IntStream.range(0, MANY)
				.mapToObj(k -> returned(many, "RM-" + k, at(20).plusMinutes(k), "SIMPLE_RETURN", 1.0, "M-" + k))
				.collect(Collectors.toList()));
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

	private static HoTicket ticket(Store store, String number, LocalDateTime date) {
		HoTicket ticket = new HoTicket();
		ticket.setStore(store);
		ticket.setSalesNumber(number);
		ticket.setSalesDate(date);
		ticket.setStatus("COMPLETED");
		return ticket;
	}

	private static HoReturn returned(Store store, String number, LocalDateTime date, String type, double total,
			String original) {
		HoReturn row = new HoReturn();
		row.setStore(store);
		row.setReturnNumber(number);
		row.setReturnDate(date);
		row.setReturnType(type);
		row.setStatus("COMPLETED");
		row.setTotalReturnAmount(total);
		row.setOriginalSalesNumber(original);
		return row;
	}

	private static HoReturnLine line(HoReturn row, int lineNo, String code, int quantity) {
		HoReturnLine line = new HoReturnLine();
		line.setReturnCopy(row);
		line.setLineNo(lineNo);
		line.setItemCode(code);
		line.setItemName("Name of " + code);
		line.setQuantity(BigDecimal.valueOf(quantity));
		line.setUnitPrice(10.0);
		line.setUnitPriceIncludingVat(11.9);
		line.setLineTotal(10.0 * quantity);
		line.setLineTotalIncludingVat(11.9 * quantity);
		row.getLines().add(line);
		return line;
	}

	private static HistoryQuery query(Store store, String from, String to, String number, String status, String session) {
		return HistoryQuery.of(null, null, store == null ? null : store.getId(), from, to, number, status, session);
	}

	private static List<String> numbers(HistoryQuery query) {
		return export.rows(query, ExportLimit.MAX_ROWS).stream().map(Row::getReturnNumber).collect(Collectors.toList());
	}

	@Test
	@DisplayName("Every value of a return, the store first")
	void values() {
		Row row = export.rows(query(null, null, null, "R-1", null, null), 10).get(0);
		assertEquals("GREMDA", row.getStoreCode());
		assertEquals("Boutique Gremda", row.getStoreName());
		assertEquals("R-1", row.getReturnNumber());
		assertEquals(at(10), row.getReturnDate());
		assertEquals("RETURN_VOUCHER", row.getReturnType());
		assertEquals("COMPLETED", row.getStatus());
		assertEquals(45.5, row.getTotalReturnAmount());
		assertEquals("T-1", row.getOriginalSalesNumber());
		assertNull(row.getOriginalStoreCode());
		assertEquals(at(1), row.getOriginalSalesDate());
		assertEquals("BR-1", row.getVoucherNumber());
		assertEquals(45.5, row.getVoucherAmount());
		assertEquals(LocalDate.of(2027, 6, 10), row.getVoucherExpiryDate());
		assertEquals("Caissier Un", row.getCashier());
		assertEquals("S-1", row.getSessionNumber());
		assertNull(row.getExchangeSalesNumber());
		assertNull(row.getForfeitedAmount());
		assertEquals("Taille", row.getNotes());
	}

	@Test
	@DisplayName("The original ticket is the one of the store that sold it; none when not received or its store is unknown")
	void original() {
		List<Row> rows = export.rows(query(null, null, "2026-06-15", null, null, null), 10);
		assertEquals(Arrays.asList("R-4", "R-3", "R-2", "R-1"),
				rows.stream().map(Row::getReturnNumber).collect(Collectors.toList()));
		Row exchange = rows.get(2);
		assertEquals("LAFRANE", exchange.getOriginalStoreCode());
		assertEquals(at(2), exchange.getOriginalSalesDate(), "T-1 of Lafrane, not T-1 of Gremda");
		assertEquals("T-9", exchange.getExchangeSalesNumber());
		assertEquals(2.5, exchange.getForfeitedAmount());
		assertEquals("cash2", exchange.getCashier(), "the login without a name");
		assertNull(rows.get(1).getOriginalSalesDate());
		assertNull(rows.get(0).getOriginalSalesDate());
	}

	@Test
	@DisplayName("With the lines: one row per item line in the return's order, one row for a return without lines")
	void lines() {
		HistoryQuery query = query(null, null, "2026-06-15", null, null, null);
		List<LineRow> rows = export.lines(query, 5);
		assertEquals(Arrays.asList("R-4 null", "R-3 null", "R-2 UNKNOWN", "R-1 DRESS", "R-1 SHIRT"),
				rows.stream().map(r -> r.getReturnNumber() + " " + r.getItemCode()).collect(Collectors.toList()));
		LineRow dress = rows.get(3);
		assertEquals("GREMDA", dress.getStoreCode());
		assertEquals("Boutique Gremda", dress.getStoreName());
		assertEquals(at(10), dress.getReturnDate());
		assertEquals("RETURN_VOUCHER", dress.getReturnType());
		assertEquals("COMPLETED", dress.getStatus());
		assertEquals("T-1", dress.getOriginalSalesNumber());
		assertEquals("Caissier Un", dress.getCashier());
		assertEquals("S-1", dress.getSessionNumber());
		assertEquals("Name of DRESS", dress.getItemName(), "the line's name, as the store sent it");
		assertEquals("38 / Noir", dress.getVariantDescription());
		assertEquals("VND-1", dress.getSellerCode());
		assertEquals("2", dress.getQuantity().toPlainString());
		assertEquals(10.0, dress.getUnitPrice());
		assertEquals(11.9, dress.getUnitPriceIncludingVat());
		assertEquals(20.0, dress.getLineTotal());
		assertEquals(23.8, dress.getLineTotalIncludingVat());
		assertNull(dress.getNotes());
		assertEquals("Tache", rows.get(4).getNotes());
		assertEquals("LAFRANE", rows.get(2).getOriginalStoreCode());
		assertEquals("cash2", rows.get(2).getCashier());
		assertNull(rows.get(2).getVariantDescription());
		assertNull(rows.get(1).getQuantity());
		ExportLimit.TooManyRows refused = assertThrows(ExportLimit.TooManyRows.class, () -> export.lines(query, 4));
		assertEquals("{total=5, max=4}", refused.body().get("params").toString(), "the lines, not the 4 returns");
	}

	@Test
	@DisplayName("Each filter gives the list's returns, in the list's order")
	@SuppressWarnings("unchecked")
	void sameAsTheList() {
		for (Object[] f : new Object[][] { { null, null, null, null, null, null }, { gremda, null, null, null, null, null },
				{ null, "2026-06-11", "2026-06-12", null, null, null }, { null, null, null, "r-2", null, null },
				{ null, null, null, null, "COMPLETED", null }, { null, null, null, null, "CANCELLED", null },
				{ null, null, null, null, null, "S-1" }, { lafrane, "2026-06-12T09:30", null, "R", "all", "" } }) {
			HistoryQuery page = HistoryQuery.of(0, 200, f[0] == null ? null : ((Store) f[0]).getId(), (String) f[1],
					(String) f[2], (String) f[3], (String) f[4], (String) f[5]);
			Map<String, Object> answer = list.returns(page);
			List<String> shown = ((List<Map<String, Object>>) answer.get("content")).stream()
					.map(row -> (String) row.get("returnNumber")).collect(Collectors.toList());
			List<String> file = numbers(page);
			assertEquals(((Long) answer.get("totalElements")).intValue(), file.size(), Arrays.toString(f));
			assertEquals(shown, file.subList(0, shown.size()), Arrays.toString(f));
			assertEquals(file, export.lines(page, ExportLimit.MAX_ROWS).stream().map(LineRow::getReturnNumber).distinct()
					.collect(Collectors.toList()), Arrays.toString(f));
		}
	}

	@Test
	@DisplayName("More than a page and more than a block: every return, each with its own ticket's date")
	void blocks() {
		List<Row> rows = export.rows(query(many, null, null, null, null, null), ExportLimit.MAX_ROWS);
		assertEquals(MANY, rows.size());
		for (int k = 0; k < MANY; k++) {
			assertEquals("RM-" + (MANY - 1 - k), rows.get(k).getReturnNumber());
			assertEquals(at(1).plusMinutes(MANY - 1 - k), rows.get(k).getOriginalSalesDate());
		}
	}

	@Test
	@DisplayName("At the limit the file is made; above it nothing, and how many rows the filters give")
	void limit() {
		assertEquals(50_000, ExportLimit.MAX_ROWS);
		HistoryQuery query = query(many, null, null, null, null, null);
		assertEquals(MANY, export.rows(query, MANY).size());
		ExportLimit.TooManyRows refused = assertThrows(ExportLimit.TooManyRows.class, () -> export.rows(query, MANY - 1));
		assertEquals("EXPORT_TOO_MANY_ROWS", refused.body().get("code"));
		assertEquals("{total=2100, max=2099}", refused.body().get("params").toString());
	}

	@Test
	@DisplayName("The address: 403 without the page's right, 409 above the limit, 400 for a date it cannot read, else the rows")
	void address() {
		CurrentUserProvider users = mock(CurrentUserProvider.class);
		HoListExportAPI api = new HoListExportAPI(null, export, null, null, users);
		ResponseEntity<?> refused = api.returns(null, null, null, null, null, null);
		assertEquals(403, refused.getStatusCodeValue());
		assertEquals("RIGHT_MISSING", ((Map<?, ?>) refused.getBody()).get("code"));
		assertEquals(403, api.returnLines(null, null, null, null, null, null).getStatusCodeValue());

		when(users.currentUserHasPermission(RIGHT)).thenReturn(true);
		assertEquals(400, api.returns(null, "yesterday", null, null, null, null).getStatusCodeValue());
		ResponseEntity<?> file = api.returns(gremda.getId(), null, null, null, null, null);
		assertEquals(200, file.getStatusCodeValue());
		assertEquals(2, ((List<?>) ((Map<?, ?>) file.getBody()).get("rows")).size());
		ResponseEntity<?> lines = api.returnLines(gremda.getId(), null, null, null, null, null);
		assertEquals(3, ((List<?>) ((Map<?, ?>) lines.getBody()).get("rows")).size());

		HoReturnRepository huge = mock(HoReturnRepository.class);
		when(huge.countList(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any(),
				org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
				org.mockito.ArgumentMatchers.any())).thenReturn(93_000L);
		ResponseEntity<?> tooMany = new HoListExportAPI(null, new HoReturnsExport(huge, null, null, null), null, null, users).returns(null, null, null,
				null, null, null);
		assertEquals(409, tooMany.getStatusCodeValue());
		assertEquals("{total=93000, max=50000}", ((Map<?, ?>) tooMany.getBody()).get("params").toString());
	}
}
