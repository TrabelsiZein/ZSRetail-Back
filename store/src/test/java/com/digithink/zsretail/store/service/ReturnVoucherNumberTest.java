package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.store.model.NumberCounter;
import com.digithink.zsretail.store.repository.NumberCounterRepository;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;

/**
 * 3.7.0, exchange step 3, part 3b: the number ReturnHeaderService gives a new voucher. No VoucherNumbers (a store not
 * linked to a head office) and the switch off: today's number, unchanged (VOU-yyyyMM- and the count of the vouchers
 * + 1). The switch on: the number with the store code. The counter here is a row in memory; its locking and rollback are
 * VoucherNumbersTest's.
 */
class ReturnVoucherNumberTest {

	private final List<ReturnVoucher> saved = new ArrayList<>();
	private final NumberCounter counter = new NumberCounter(VoucherNumbers.SERIES, "", 0);
	private ReturnHeaderService service;
	private boolean takesPart;

	@BeforeEach
	void setUp() throws Exception {
		service = new ReturnHeaderService();
		set("generalSetupRepository", proxy(GeneralSetupRepository.class, (method, args) -> Optional.empty()));
		set("returnVoucherRepository", proxy(ReturnVoucherRepository.class, (method, args) -> {
			switch (method) {
				case "save":
					saved.add((ReturnVoucher) args[0]);
					return args[0];
				case "count":
					return 2L + saved.size(); // two vouchers of before
				default:
					throw new UnsupportedOperationException(method);
			}
		}));
	}

	private void set(String field, Object value) throws Exception {
		Field f = ReturnHeaderService.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(service, value);
	}

	interface Answer {
		Object answer(String method, Object[] args);
	}

	@SuppressWarnings("unchecked")
	private static <T> T proxy(Class<T> type, Answer answer) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type },
				(p, method, args) -> answer.answer(method.getName(), args));
	}

	/** VoucherNumbers over a counter row in memory, store STORE-B, the switch read at each voucher. */
	private VoucherNumbers voucherNumbers() {
		NumberCounterRepository counters = proxy(NumberCounterRepository.class, (method, args) -> {
			switch (method) {
				case "increment":
					counter.setLastValue(counter.getLastValue() + 1);
					return 1;
				case "state":
					List<Object[]> state = new ArrayList<>();
					state.add(new Object[] { counter.getCounterMonth(), counter.getLastValue() });
					return state;
				case "restart":
					counter.setLastValue(1);
					counter.setCounterMonth((String) args[1]);
					return 1;
				default:
					throw new UnsupportedOperationException(method);
			}
		});
		return new VoucherNumbers(counters, () -> takesPart, () -> "STORE-B", LocalDate::now, Runnable::run);
	}

	private String voucherNumber() throws Exception {
		ReturnHeader header = new ReturnHeader();
		header.setReturnNumber("RET-202612-000001");
		header.setTotalReturnAmount(12.5);
		return service.createReturnVoucher(header, null).getVoucherNumber();
	}

	private static String month() {
		LocalDateTime now = LocalDateTime.now();
		return now.getYear() + String.format("%02d", now.getMonthValue());
	}

	@Test
	@DisplayName("A store not linked to a head office (no VoucherNumbers): today's number, the count of the vouchers + 1")
	void notLinked() throws Exception {
		assertEquals("VOU-" + month() + "-000003", voucherNumber());
		assertEquals("VOU-" + month() + "-000004", voucherNumber());
	}

	@Test
	@DisplayName("Switch off: today's number, the counter untouched; on: the store code and the counter; off again: as before")
	void switchDecides() throws Exception {
		set("voucherNumbers", voucherNumbers());
		takesPart = false;
		assertEquals("VOU-" + month() + "-000003", voucherNumber());
		assertEquals(0L, counter.getLastValue(), "the counter untouched");
		takesPart = true;
		assertEquals("VOU-STORE-B-" + month() + "-000001", voucherNumber());
		assertEquals("VOU-STORE-B-" + month() + "-000002", voucherNumber());
		takesPart = false;
		String after = voucherNumber();
		assertEquals("VOU-" + month() + "-000006", after, "the count of every voucher + 1: never a number given before");
		assertTrue(saved.stream().map(ReturnVoucher::getVoucherNumber).distinct().count() == saved.size(), "all distinct");
	}
}
