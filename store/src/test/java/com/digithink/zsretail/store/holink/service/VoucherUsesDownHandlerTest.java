package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.link.dto.VoucherUseCopyDTO;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.model.DownCursor;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.model.ReturnVoucherUse;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;
import com.digithink.zsretail.store.repository.ReturnVoucherUseRepository;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 3.7.0, exchange step 3, part 3f: the issuing store's side of the copies down VOUCHER_USES. A use confirmed in another
 * store is kept once (where, which sale, how much, when) and raises the voucher's used and checked amounts by its
 * amount, so the store never reports it back (used − checked unchanged); received again, nothing. When it is pulled: the
 * switch on; off, only until the cursor reaches the head office's last change announced in the heartbeat answer; never
 * for a store that has none. Repositories in memory.
 */
class VoucherUsesDownHandlerTest {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 13, 11, 0);
	private static final String VOUCHER = "VOU-STORE-D-202612-000001";

	private final AtomicBoolean on = new AtomicBoolean(true);
	private final Map<String, ReturnVoucher> vouchers = new HashMap<>();
	private final List<ReturnVoucherUse> saved = new ArrayList<>();
	private final List<ReturnVoucher> voucherSaves = new ArrayList<>();
	private String cursor;
	private VoucherUsesDownHandler handler;

	@BeforeEach
	void setUp() {
		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setId(1L);
		voucher.setVoucherNumber(VOUCHER);
		voucher.setVoucherAmount(30.0);
		voucher.setUsedAmount(5.0); // used here without a hold (unchecked)
		voucher.setExpiryDate(LocalDate.of(2027, 1, 12));
		voucher.setStatus(TransactionStatus.PENDING);
		vouchers.put(VOUCHER, voucher);
		ReturnVoucherRepository voucherRepository = stub(ReturnVoucherRepository.class, (m, a) -> {
			switch (m) {
				case "lockByVoucherNumber": return Optional.ofNullable(vouchers.get(a[0]));
				case "save": voucherSaves.add((ReturnVoucher) a[0]); return a[0];
				default: return UNHANDLED;
			}
		});
		ReturnVoucherUseRepository useRepository = stub(ReturnVoucherUseRepository.class, (m, a) -> {
			switch (m) {
				case "existsByReturnVoucherIdAndStoreCodeAndSalesNumber":
					return saved.stream().anyMatch(u -> u.getReturnVoucher().getId().equals(a[0])
							&& u.getStoreCode().equals(a[1]) && u.getSalesNumber().equals(a[2]));
				case "save": saved.add((ReturnVoucherUse) a[0]); return a[0];
				default: return UNHANDLED;
			}
		});
		DownCursorRepository cursors = stub(DownCursorRepository.class, (m, a) -> {
			if (!"findByDomain".equals(m)) return UNHANDLED;
			assertEquals(DataDomain.VOUCHER_USES, a[0]);
			if (cursor == null) return Optional.empty();
			DownCursor row = new DownCursor();
			row.setDomain(DataDomain.VOUCHER_USES);
			row.setCursorValue(cursor);
			return Optional.of(row);
		});
		handler = new VoucherUsesDownHandler(on::get, voucherRepository, useRepository, cursors,
				TransactionOperations.withoutTransaction(), () -> NOW);
	}

	private static JsonNode use(long id, String number, String store, String sale, double amount) {
		VoucherUseCopyDTO copy = new VoucherUseCopyDTO();
		copy.setCode("USE:" + id);
		copy.setVoucherNumber(number);
		copy.setStoreCode(store);
		copy.setStoreName("Magasin " + store.substring(6));
		copy.setSalesNumber(sale);
		copy.setAmount(amount);
		copy.setUsedAt(NOW.minusHours(2));
		copy.setConfirmedAt(NOW.minusHours(1));
		return VoucherUsesDownHandler.COPY_MAPPER.valueToTree(copy);
	}

	private ReturnVoucher voucher() {
		return vouchers.get(VOUCHER);
	}

	@Test
	@DisplayName("A use confirmed in B: kept with where and when, used and checked raised by its amount, never reported back")
	void appliedOnce() {
		DownApplyResult first = handler.apply(Arrays.asList(use(7, VOUCHER, "STORE-B", "STORE-B261213004", 12.5)),
				Collections.emptyList());
		assertEquals(1, first.getApplied());
		assertEquals(17.5, voucher().getUsedAmount());
		assertEquals(12.5, voucher().getCheckedUsedAmount());
		assertEquals(5.0, SalesCopyMapper.uncheckedUsed(voucher()), "only the use made here without a hold is reported");
		ReturnVoucherUse kept = saved.get(0);
		assertEquals("STORE-B", kept.getStoreCode());
		assertEquals("Magasin B", kept.getStoreName());
		assertEquals("STORE-B261213004", kept.getSalesNumber());
		assertEquals(12.5, kept.getAmount());
		assertEquals(NOW.minusHours(2), kept.getUsedAt());
		assertEquals(NOW.minusHours(1), kept.getConfirmedAt());
		assertEquals(NOW, kept.getReceivedAt());
		assertEquals("USE:7", kept.getHeadOfficeCode());
		assertEquals(TransactionStatus.PENDING, voucher().getStatus());

		// The same page again (cursor not saved), or the use sent again: nothing more
		DownApplyResult again = handler.apply(Arrays.asList(use(7, VOUCHER, "STORE-B", "STORE-B261213004", 12.5)),
				Collections.singletonList("USE:99"));
		assertEquals(0, again.getApplied());
		assertEquals(1, again.getUnchanged());
		assertEquals(0, again.getRemoved(), "a removed code is ignored");
		assertEquals(17.5, voucher().getUsedAmount());
		assertEquals(12.5, voucher().getCheckedUsedAmount());
		assertEquals(1, saved.size());
		assertEquals(1, voucherSaves.size());
	}

	@Test
	@DisplayName("Two stores' uses: each once; nothing left: the voucher COMPLETED; above its amount: applied as it is")
	void usedUpAndOver() {
		handler.apply(Arrays.asList(use(7, VOUCHER, "STORE-B", "STORE-B261213004", 12.5),
				use(8, VOUCHER, "STORE-C", "STORE-C261213001", 12.5)), Collections.emptyList());
		assertEquals(30.0, voucher().getUsedAmount());
		assertEquals(25.0, voucher().getCheckedUsedAmount());
		assertEquals(TransactionStatus.COMPLETED, voucher().getStatus());
		assertEquals(2, saved.size());

		handler.apply(Arrays.asList(use(9, VOUCHER, "STORE-C", "STORE-C261213002", 2.0)), Collections.emptyList());
		assertEquals(32.0, voucher().getUsedAmount(), "the truth kept, a WARN written");
		assertEquals(5.0, SalesCopyMapper.uncheckedUsed(voucher()));
	}

	@Test
	@DisplayName("After the step 3 screen test: a use taking the voucher above its amount writes VOUCHER_OVER_USED (Alert),"
			+ " its return, the amount over; not below the amount; nothing when the event log is off")
	void overUseWritesAnAlert() {
		com.digithink.zsretail.core.support.InMemoryEventLog events = new com.digithink.zsretail.core.support.InMemoryEventLog();
		handler.setTillEvents(new com.digithink.zsretail.store.eventlog.TillEvents(events.eventLog()));
		com.digithink.zsretail.core.model.ReturnHeader made = new com.digithink.zsretail.core.model.ReturnHeader();
		made.setId(5L);
		made.setReturnNumber("RET-202612-000005");
		voucher().setReturnHeader(made);

		handler.apply(Arrays.asList(use(7, VOUCHER, "STORE-B", "STORE-B261213004", 25.0)), Collections.emptyList());
		assertTrue(events.codes().isEmpty(), "30 of 30: used up, not over");

		handler.apply(Arrays.asList(use(8, VOUCHER, "STORE-B", "STORE-B261213005", 22.61)), Collections.emptyList());
		com.digithink.zsretail.core.eventlog.model.EventLogEntry row = events.only("VOUCHER_OVER_USED");
		assertEquals(com.digithink.zsretail.core.eventlog.EventImportance.ALERT, row.getImportance());
		assertEquals("RET-202612-000005", row.getSubjectLabel());
		assertEquals(22.61, row.getAmount(), 0.0005);
		assertTrue(row.getDetails().contains("VOU-STORE-D-202612-000001") && row.getDetails().contains("52,610 sur 30,000")
				&& row.getDetails().contains("STORE-B261213005"), row.getDetails());

		events.on = false;
		handler.apply(Arrays.asList(use(9, VOUCHER, "STORE-C", "STORE-C261213001", 1.0)), Collections.emptyList());
		assertEquals(1, events.codes().size(), "the log off: nothing more");
	}

	@Test
	@DisplayName("A voucher not in this store, or an incomplete record: an error, the others applied")
	void problems() {
		JsonNode incomplete = use(10, VOUCHER, "STORE-B", "STORE-B261213005", 0.0);
		DownApplyResult result = handler.apply(Arrays.asList(use(11, "VOU-STORE-D-202612-000099", "STORE-B", "S1", 3.0),
				incomplete, use(12, VOUCHER, "STORE-B", "STORE-B261213006", 4.0)), Collections.emptyList());
		assertEquals(2, result.getErrors());
		assertEquals(1, result.getApplied());
		assertTrue(result.getFirstProblem().startsWith("USE:11"), result.getFirstProblem());
		assertEquals(9.0, voucher().getUsedAmount());
	}

	@Test
	@DisplayName("Pulled while the switch is on; off, only until the cursor reaches the head office's last change; never"
			+ " without one")
	void active() {
		assertTrue(handler.active(), "switch on");
		on.set(false);
		assertFalse(handler.active(), "off, nothing announced (a store that never took part)");
		handler.announced(12L);
		assertTrue(handler.active(), "off, no cursor yet, 12 waiting");
		cursor = "11";
		assertTrue(handler.active());
		cursor = "12";
		assertFalse(handler.active(), "everything in");
		handler.announced(15L); // another use confirmed elsewhere since
		assertTrue(handler.active());
		handler.announced(null);
		assertFalse(handler.active());
		cursor = "not a number";
		handler.announced(1L);
		assertTrue(handler.active(), "an unreadable cursor counts as 0");
	}

	// ─── Stub plumbing ───────────────────────────────────────────────

	private interface Handler {
		Object handle(String method, Object[] args);
	}

	private static final Object UNHANDLED = new Object();

	@SuppressWarnings("unchecked")
	private static <T> T stub(Class<T> type, Handler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
				case "hashCode": return System.identityHashCode(proxy);
				case "equals": return proxy == args[0];
				case "toString": return type.getSimpleName() + "Stub";
				default: break;
			}
			Object result = handler.handle(method.getName(), args == null ? new Object[0] : args);
			if (result == UNHANDLED) {
				throw new UnsupportedOperationException("Unexpected call: " + type.getSimpleName() + "." + method.getName());
			}
			return result;
		});
	}
}
