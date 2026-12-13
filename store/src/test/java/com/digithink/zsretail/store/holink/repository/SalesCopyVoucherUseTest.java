package com.digithink.zsretail.store.holink.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.ForeignVouchersSwitch;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.7.0, exchange step 3, part 3c: a return's copy carries what is used of its voucher (voucherUsedAmount) only while the
 * store takes part in the vouchers between stores and the return has a voucher; otherwise the field is not set and the
 * JSON is the same as before (the key absent).
 */
class SalesCopyVoucherUseTest {

	private final JpaSalesDocumentSource source = new JpaSalesDocumentSource(null, null, null, null, null, null, null, null,
			null, null);
	private final ObjectMapper json = new ObjectMapper();

	private void switchBean(ForeignVouchersSwitch bean) throws Exception {
		Field field = JpaSalesDocumentSource.class.getDeclaredField("foreignVouchers");
		field.setAccessible(true);
		field.set(source, bean);
	}

	private static ReturnHeader withVoucher(Double used) {
		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setVoucherNumber("VOU-STORE-D-202612-000001");
		voucher.setVoucherAmount(30.0);
		voucher.setUsedAmount(used);
		ReturnHeader header = new ReturnHeader();
		header.setReturnNumber("RET-202612-000001");
		header.setReturnVoucher(voucher);
		return header;
	}

	private static ReturnCopyDTO copy() {
		ReturnCopyDTO copy = new ReturnCopyDTO();
		copy.setReturnNumber("RET-202612-000001");
		copy.setVoucherNumber("VOU-STORE-D-202612-000001");
		copy.setVoucherAmount(30.0);
		return copy;
	}

	@Test
	@DisplayName("Taking part: what is used now, 0 when nothing")
	void setWhenOn() throws Exception {
		switchBean(() -> true);
		ReturnCopyDTO used = copy();
		source.voucherUse(withVoucher(12.5), used);
		assertEquals(12.5, used.getVoucherUsedAmount());
		assertTrue(json.writeValueAsString(used).contains("\"voucherUsedAmount\":12.5"));

		ReturnCopyDTO nothing = copy();
		source.voucherUse(withVoucher(null), nothing);
		assertEquals(0.0, nothing.getVoucherUsedAmount());
	}

	@Test
	@DisplayName("Switch off, no switch bean, or a return without a voucher: not set, the JSON as before")
	void notSetOtherwise() throws Exception {
		String before = json.writeValueAsString(copy());
		assertFalse(before.contains("voucherUsedAmount"), before);

		ReturnCopyDTO noBean = copy();
		source.voucherUse(withVoucher(12.5), noBean);
		assertEquals(before, json.writeValueAsString(noBean));

		switchBean(() -> false);
		ReturnCopyDTO off = copy();
		source.voucherUse(withVoucher(12.5), off);
		assertEquals(before, json.writeValueAsString(off));

		switchBean(() -> true);
		ReturnCopyDTO noVoucher = copy();
		source.voucherUse(new ReturnHeader(), noVoucher);
		assertNull(noVoucher.getVoucherUsedAmount());
	}
}
