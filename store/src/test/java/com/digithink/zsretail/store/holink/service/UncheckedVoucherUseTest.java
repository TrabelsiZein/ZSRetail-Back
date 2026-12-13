package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.VoucherCopyDTO;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;

/**
 * 3.7.0, exchange step 3, parts 3d + 3e (decision 1): the issuing store reports only the uses of its vouchers not held
 * at the head office, used less checked_used_amount (never below 0), in a return's copy and in the vouchers snapshot;
 * the uses held there are counted there, from its holds. Which vouchers the snapshot sends is unchanged: those with a
 * local rest.
 */
class UncheckedVoucherUseTest {

	private static ReturnVoucher voucher(String number, double amount, Double used, Double checked) {
		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setVoucherNumber(number);
		voucher.setVoucherAmount(amount);
		voucher.setUsedAmount(used);
		voucher.setCheckedUsedAmount(checked);
		voucher.setExpiryDate(LocalDate.of(2027, 1, 31));
		voucher.setStatus(TransactionStatus.PENDING);
		return voucher;
	}

	@Test
	@DisplayName("used − checked, to the millime, 0 when nothing or when every use was held")
	void unchecked() {
		assertEquals(0.0, SalesCopyMapper.uncheckedUsed(voucher("V1", 30.0, null, null)));
		assertEquals(12.5, SalesCopyMapper.uncheckedUsed(voucher("V2", 30.0, 12.5, null)));
		assertEquals(4.5, SalesCopyMapper.uncheckedUsed(voucher("V3", 30.0, 12.5, 8.0)));
		assertEquals(0.0, SalesCopyMapper.uncheckedUsed(voucher("V4", 30.0, 12.5, 12.5)));
		assertEquals(0.0, SalesCopyMapper.uncheckedUsed(voucher("V5", 30.0, 5.0, 7.0)), "never below 0");
		assertEquals(0.1, SalesCopyMapper.uncheckedUsed(voucher("V6", 30.0, 0.3, 0.2)), "rounded");
	}

	@Test
	@DisplayName("A return's copy: voucherUsedAmount is the unchecked part")
	void copy() {
		ReturnCopyDTO copy = new ReturnCopyDTO();
		SalesCopyMapper.voucherUse(copy, voucher("V3", 30.0, 12.5, 8.0));
		assertEquals(4.5, copy.getVoucherUsedAmount());
	}

	@Test
	@DisplayName("The snapshot: usedAmount is the unchecked part; a voucher with no local rest is still left out")
	void snapshot() {
		List<ReturnVoucher> open = Arrays.asList(voucher("V3", 30.0, 12.5, 8.0), voucher("V7", 20.0, 20.0, 20.0),
				voucher("V8", 20.0, null, null));
		VoucherSnapshot snapshot = new VoucherSnapshot(null, () -> open, s -> null,
				() -> LocalDateTime.of(2026, 12, 13, 10, 0));
		List<VoucherCopyDTO> copies = snapshot.snapshot().getVouchers();
		assertEquals(2, copies.size());
		assertEquals("V3", copies.get(0).getVoucherNumber());
		assertEquals(4.5, copies.get(0).getUsedAmount());
		assertEquals("V8", copies.get(1).getVoucherNumber());
		assertEquals(0.0, copies.get(1).getUsedAmount());
	}
}
