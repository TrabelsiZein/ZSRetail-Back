package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.ForeignVouchersSwitch;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.holink.service.VoucherEarlyPush;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;

/**
 * 3.7.0, exchange step 3, part 3c: while the store takes part in the vouchers between stores, a use of a voucher moves
 * its return's change time (so the sales push sends the return's copy again with what is used now) and asks for an early
 * push; switch off or absent, the use is as before: the return untouched, nothing asked.
 */
class ReturnVoucherUseTouchTest {

	private static final LocalDateTime BEFORE = LocalDateTime.of(2026, 12, 1, 9, 0);

	private final ReturnVoucherRepository repository = mock(ReturnVoucherRepository.class);
	private final VoucherEarlyPush early = mock(VoucherEarlyPush.class);
	private ReturnVoucherService service;
	private ReturnVoucher voucher;

	private static void set(Object target, String name, Object value) throws Exception {
		for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
			try {
				Field field = type.getDeclaredField(name);
				field.setAccessible(true);
				field.set(target, value);
				return;
			} catch (NoSuchFieldException next) {
				// the field is in a superclass
			}
		}
		throw new NoSuchFieldException(name);
	}

	@BeforeEach
	void setUp() throws Exception {
		service = new ReturnVoucherService();
		set(service, "returnVoucherRepository", repository);
		CurrentUserProvider users = mock(CurrentUserProvider.class);
		when(users.getCurrentUserName()).thenReturn("caissier");
		set(service, "currentUserProvider", users);
		ReturnHeader header = new ReturnHeader();
		header.setReturnNumber("RET-202612-000001");
		header.setUpdatedAt(BEFORE);
		voucher = new ReturnVoucher();
		voucher.setId(5L);
		voucher.setVoucherNumber("VOU-STORE-D-202612-000001");
		voucher.setReturnHeader(header);
		voucher.setVoucherAmount(30.0);
		voucher.setUsedAmount(0.0);
		voucher.setExpiryDate(LocalDate.now().plusDays(30));
		when(repository.findByVoucherNumber("VOU-STORE-D-202612-000001")).thenReturn(Optional.of(voucher));
		when(repository.save(any(ReturnVoucher.class))).thenAnswer(call -> call.getArgument(0));
	}

	@Test
	@DisplayName("Taking part: the use moves the return's change time and asks for an early push")
	void touchedWhenOn() throws Exception {
		ForeignVouchersSwitch on = () -> true;
		set(service, "foreignVouchers", on);
		set(service, "voucherEarlyPush", early);
		LocalDateTime start = LocalDateTime.now();
		ReturnVoucher used = service.useVoucherAmount("VOU-STORE-D-202612-000001", 12.5);
		assertEquals(12.5, used.getUsedAmount());
		assertTrue(!used.getReturnHeader().getUpdatedAt().isBefore(start), "the return's change time moved");
		verify(early).voucherChanged();
	}

	@Test
	@DisplayName("Switch off, or no switch bean: the return untouched, nothing asked (the use as before)")
	void untouchedWhenOff() throws Exception {
		ForeignVouchersSwitch off = () -> false;
		set(service, "foreignVouchers", off);
		set(service, "voucherEarlyPush", early);
		service.useVoucherAmount("VOU-STORE-D-202612-000001", 10.0);
		assertEquals(BEFORE, voucher.getReturnHeader().getUpdatedAt());
		verify(early, never()).voucherChanged();

		set(service, "foreignVouchers", null);
		service.useVoucherAmount("VOU-STORE-D-202612-000001", 5.0);
		assertEquals(BEFORE, voucher.getReturnHeader().getUpdatedAt());
		assertEquals(15.0, voucher.getUsedAmount());
		verify(early, never()).voucherChanged();
	}

	@Test
	@DisplayName("Taking part without an early push bean (a store without a sales push): the return touched, nothing else")
	void withoutEarlyPush() throws Exception {
		ForeignVouchersSwitch on = () -> true;
		set(service, "foreignVouchers", on);
		voucher.setReturnHeader(null);
		service.useVoucherAmount("VOU-STORE-D-202612-000001", 10.0); // no return loaded: nothing to touch, no failure
		assertNull(voucher.getReturnHeader());
	}
}
