package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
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

import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.headoffice.controller.HoListExportAPI;
import com.digithink.zsretail.headoffice.model.HoVoucher;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoVoucherRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.14.0, the Excel file of the head office's vouchers (docs/modules/list-exports.md), on H2 with the real queries: the
 * page's own rows, all those of its filters, each with its uses; the limit on the vouchers and on the uses; the right.
 */
class HoVouchersExportTest {

	private static final String RIGHT = "read:admin-headoffice-vouchers";
	/** More than two blocks of vouchers. */
	private static final int MANY = 2100;

	private static AnnotationConfigApplicationContext context;
	private static HoNetworkVouchers vouchers;
	private static Store gremda;
	private static Store lafrane;
	private static Store many;

	@BeforeAll
	static void database() {
		HoVoucherHolds holds = mock(HoVoucherHolds.class);
		when(holds.unconfirmed()).thenReturn(new ArrayList<>());
		context = JpaContext.start("ho-vouchers-export", "headoffice", Collections.singletonMap("node.type", "HEAD_OFFICE"),
				holds, HoNetworkVouchers.class);
		vouchers = context.getBean(HoNetworkVouchers.class);
		gremda = store("GREMDA", "Boutique Gremda");
		lafrane = store("LAFRANE", "Boutique Lafrane");
		many = store("MANY", "Boutique Many");
		HoVoucher open = voucher(gremda, "VOU-1", at(10), 50.0, 5.0);
		open.setReturnNumber("R-1");
		open.setExpiryDate(LocalDate.of(2027, 6, 10));
		open.setForfeitedAmount(2.5);
		HoVoucher over = voucher(gremda, "VOU-2", at(11), 30.0, 25.0);
		HoVoucher spent = voucher(lafrane, "VOU-1", at(12), 20.0, null);
		HoVoucher closed = voucher(lafrane, "VOU-3", at(13), 10.0, 4.0);
		closed.setStatus(HoVoucher.CLOSED);
		save(Arrays.asList(open, over, spent, closed));
		// Saved out of order
		HoVoucherUse released = use(open, lafrane, "T-3", 9.0, HoVoucherUse.RELEASED, at(16));
		released.setReleasedAt(at(17));
		released.setReleasedBy("admin");
		HoVoucherUse confirmed = use(open, lafrane, "T-1", 12.0, HoVoucherUse.CONFIRMED, at(14));
		confirmed.setConfirmedAt(at(15));
		uses().saveAll(Arrays.asList(released, use(open, gremda, "T-2", 5.0, HoVoucherUse.HOLD, at(15)), confirmed,
				use(over, lafrane, "T-4", 12.0, HoVoucherUse.CONFIRMED, at(14)),
				use(spent, gremda, "T-5", 20.0, HoVoucherUse.CONFIRMED, at(14))));

		List<HoVoucher> all = IntStream.range(0, MANY)
				.mapToObj(k -> voucher(many, "M-" + k, at(20).plusMinutes(k), 100.0, 0.0)).collect(Collectors.toList());
		save(all);
		uses().saveAll(IntStream.range(0, MANY)
				.mapToObj(k -> use(all.get(k), gremda, "TM-" + k, 1.0 + k % 50, HoVoucherUse.CONFIRMED, at(21)))
				.collect(Collectors.toList()));
	}

	@AfterAll
	static void close() {
		context.close();
	}

	private static void save(List<HoVoucher> list) {
		context.getBean(HoVoucherRepository.class).saveAll(list);
	}

	private static HoVoucherUseRepository uses() {
		return context.getBean(HoVoucherUseRepository.class);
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

	private static HoVoucher voucher(Store store, String number, LocalDateTime date, double amount, Double used) {
		HoVoucher voucher = new HoVoucher();
		voucher.setStore(store);
		voucher.setVoucherNumber(number);
		voucher.setVoucherDate(date);
		voucher.setAmount(amount);
		voucher.setUsedAmount(used);
		voucher.setSource(HoVoucher.FROM_RETURN_COPY);
		return voucher;
	}

	private static HoVoucherUse use(HoVoucher voucher, Store store, String sale, double amount, String status,
			LocalDateTime heldAt) {
		HoVoucherUse use = new HoVoucherUse();
		use.setVoucher(voucher);
		use.setStore(store);
		use.setSalesNumber(sale);
		use.setAmount(amount);
		use.setStatus(status);
		use.setHeldAt(heldAt);
		return use;
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> usesOf(Map<String, Object> row) {
		return (List<Map<String, Object>>) row.get("uses");
	}

	private static List<Object> each(List<Map<String, Object>> rows, String key) {
		return rows.stream().map(row -> row.get(key)).collect(Collectors.toList());
	}

	@Test
	@DisplayName("Every value of a voucher and of its uses, the oldest use first")
	void values() {
		Map<String, Object> row = vouchers.export(gremda.getId(), null, "vou-1", 10).get(0);
		assertEquals("GREMDA", row.get("storeCode"));
		assertEquals("Boutique Gremda", row.get("storeName"));
		assertEquals("VOU-1", row.get("voucherNumber"));
		assertEquals("R-1", row.get("returnNumber"));
		assertEquals(at(10), row.get("voucherDate"));
		assertEquals(LocalDate.of(2027, 6, 10), row.get("expiryDate"));
		assertEquals(50.0, row.get("amount"));
		assertEquals(5.0, row.get("usedAmount"));
		assertEquals(2.5, row.get("forfeitedAmount"));
		assertEquals(5.0, row.get("heldAmount"));
		assertEquals(12.0, row.get("confirmedAmount"));
		assertEquals(25.5, row.get("rest"), "the released use is not counted");
		assertEquals("OPEN", row.get("displayStatus"));
		assertEquals(Arrays.asList("T-1", "T-2", "T-3"), each(usesOf(row), "salesNumber"));
		assertEquals(Arrays.asList("LAFRANE", "GREMDA", "LAFRANE"), each(usesOf(row), "storeCode"));
		assertEquals(at(15), usesOf(row).get(0).get("confirmedAt"));
		assertEquals(at(17), usesOf(row).get(2).get("releasedAt"));
		assertEquals("admin", usesOf(row).get(2).get("releasedBy"));
	}

	@Test
	@DisplayName("The page's status: over-used below 0, used up at 0 (the used amount unknown), closed")
	void statuses() {
		List<Map<String, Object>> rows = new ArrayList<>(vouchers.export(lafrane.getId(), null, null, 10));
		rows.addAll(vouchers.export(gremda.getId(), "OVER_USED", null, 10));
		assertEquals(Arrays.asList("VOU-3", "VOU-1", "VOU-2"), each(rows, "voucherNumber"));
		assertEquals(Arrays.asList("CLOSED", "USED_UP", "OVER_USED"), each(rows, "displayStatus"));
		assertEquals(Arrays.asList(6.0, 0.0, -7.0), each(rows, "rest"));
		assertEquals(Arrays.asList(0.0, 0.0, 7.0), each(rows, "overUsedAmount"));
		assertNull(rows.get(1).get("usedAmount"));
	}

	@Test
	@DisplayName("Each filter gives the page's rows, all its pages, in its order, every value the same")
	@SuppressWarnings("unchecked")
	void sameAsThePage() {
		for (Object[] f : new Object[][] { { null, null, null }, { gremda, null, null }, { null, null, " vou-1 " },
				{ null, "open", null }, { null, "USED_UP", null }, { null, "OVER_USED", "" }, { null, "CLOSED", null },
				{ null, "SOMETHING", null }, { many, "OPEN", "M-20" } }) {
			Long storeId = f[0] == null ? null : ((Store) f[0]).getId();
			List<Map<String, Object>> shown = new ArrayList<>();
			Map<String, Object> page;
			do {
				page = vouchers.page(storeId, (String) f[1], (String) f[2], shown.size() / 100, 100);
				shown.addAll((List<Map<String, Object>>) page.get("content"));
			} while (((List<?>) page.get("content")).size() == 100);
			assertEquals(((Long) page.get("totalElements")).intValue(), shown.size(), Arrays.toString(f));
			assertEquals(shown, vouchers.export(storeId, (String) f[1], (String) f[2], ExportLimit.MAX_ROWS),
					Arrays.toString(f));
		}
	}

	@Test
	@DisplayName("More than a block: every voucher with its own use")
	void blocks() {
		List<Map<String, Object>> rows = vouchers.export(many.getId(), null, null, MANY);
		assertEquals(MANY, rows.size());
		for (int k = 0; k < MANY; k++) {
			int number = MANY - 1 - k;
			assertEquals("M-" + number, rows.get(k).get("voucherNumber"));
			assertEquals(Collections.singletonList("TM-" + number), each(usesOf(rows.get(k)), "salesNumber"));
			assertEquals(99.0 - number % 50, rows.get(k).get("rest"));
		}
	}

	@Test
	@DisplayName("Above the limit nothing: the vouchers, then the uses, counted each on its own")
	void limit() {
		ExportLimit.TooManyRows refused = assertThrows(ExportLimit.TooManyRows.class,
				() -> vouchers.export(many.getId(), null, null, MANY - 1));
		assertEquals("{total=2100, max=2099}", refused.body().get("params").toString());
		assertEquals(3, usesOf(vouchers.export(gremda.getId(), "OPEN", null, 3).get(0)).size());
		refused = assertThrows(ExportLimit.TooManyRows.class, () -> vouchers.export(gremda.getId(), "OPEN", null, 2));
		assertEquals("{total=3, max=2}", refused.body().get("params").toString(), "one voucher, three uses");
	}

	@Test
	@DisplayName("The address: 403 without the page's right, 409 above the limit, else the rows")
	void address() {
		CurrentUserProvider users = mock(CurrentUserProvider.class);
		HoListExportAPI api = new HoListExportAPI(null, null, vouchers, null, users);
		ResponseEntity<?> refused = api.vouchers(null, null, null);
		assertEquals(403, refused.getStatusCodeValue());
		assertEquals("RIGHT_MISSING", ((Map<?, ?>) refused.getBody()).get("code"));

		when(users.currentUserHasPermission(RIGHT)).thenReturn(true);
		ResponseEntity<?> file = api.vouchers(gremda.getId(), null, null);
		assertEquals(200, file.getStatusCodeValue());
		assertEquals(2, ((List<?>) ((Map<?, ?>) file.getBody()).get("rows")).size());

		HoVoucherRepository huge = mock(HoVoucherRepository.class);
		when(huge.countList(any(), any(), any())).thenReturn(93_000L);
		ResponseEntity<?> tooMany = new HoListExportAPI(null, null, new HoNetworkVouchers(huge, null, null), null, users)
				.vouchers(null, null, null);
		assertEquals(409, tooMany.getStatusCodeValue());
		assertTrue(tooMany.getBody().toString().contains("total=93000"));
	}
}
