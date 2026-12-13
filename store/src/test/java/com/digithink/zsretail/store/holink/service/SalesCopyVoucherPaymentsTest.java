package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.dto.PaymentCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.7.0, exchange step 3, part 3f: a ticket copy's payments carry voucherNumber and voucherStoreCode only when set, so
 * every other copy is byte-identical. A payment checked at the head office (voucher_store_code) sends both whatever the
 * switch now; another return voucher payment sends its number alone while the store takes part; no other payment ever.
 */
class SalesCopyVoucherPaymentsTest {

	private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 13, 10, 30);

	private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

	private static PaymentMethod method(long id, String code, PaymentMethodType type) {
		PaymentMethod method = new PaymentMethod();
		method.setId(id);
		method.setCode(code);
		method.setName(code);
		method.setType(type);
		return method;
	}

	private static Payment payment(long id, PaymentMethod method, double amount, String reference, String storeCode) {
		Payment payment = new Payment();
		payment.setId(id);
		payment.setPaymentMethod(method);
		payment.setTotalAmount(amount);
		payment.setPaymentDate(AT);
		payment.setPaymentReference(reference);
		payment.setVoucherStoreCode(storeCode);
		return payment;
	}

	private final PaymentMethod cash = method(1, "ESP", PaymentMethodType.CLIENT_ESPECES);
	private final PaymentMethod voucher = method(2, "BON", PaymentMethodType.RETURN_VOUCHER);

	private static SalesHeader header() {
		SalesHeader header = new SalesHeader();
		header.setId(5L);
		header.setSalesNumber("STORE-B261213004");
		header.setSalesDate(AT);
		header.setStatus(TransactionStatus.COMPLETED);
		header.setTotalAmount(50.0);
		return header;
	}

	private TicketCopyDTO copy(List<Payment> payments, boolean takesPart) {
		TicketCopyDTO copy = SalesCopyMapper.ticket(header(), new ArrayList<>(), payments);
		SalesCopyMapper.voucherPayments(copy, payments, takesPart);
		return copy;
	}

	private String before(List<Payment> payments) throws Exception {
		return json.writeValueAsString(SalesCopyMapper.ticket(header(), new ArrayList<>(), payments));
	}

	@Test
	@DisplayName("Never took part, or the switch on without a voucher payment: the copy byte-identical")
	void unchanged() throws Exception {
		List<Payment> plain = Arrays.asList(payment(1, cash, 30.0, null, null),
				payment(2, voucher, 20.0, "VOU-202611-000004", null));
		assertEquals(before(plain), json.writeValueAsString(copy(plain, false)));
		List<Payment> cashOnly = Collections.singletonList(payment(1, cash, 50.0, "ref", null));
		assertEquals(before(cashOnly), json.writeValueAsString(copy(cashOnly, true)));
		assertFalse(json.writeValueAsString(copy(plain, false)).contains("voucher"));
	}

	@Test
	@DisplayName("Checked at the head office: number and store code, the switch on or off; on: the others' number alone")
	void voucherFields() throws Exception {
		List<Payment> payments = Arrays.asList(payment(1, cash, 10.0, null, null),
				payment(2, voucher, 25.0, " VOU-STORE-D-202612-000001 ", "STORE-D"),
				payment(3, voucher, 15.0, "VOU-STORE-B-202612-000002", null));
		TicketCopyDTO off = copy(payments, false);
		PaymentCopyDTO checked = off.getPayments().get(1);
		assertEquals("VOU-STORE-D-202612-000001", checked.getVoucherNumber());
		assertEquals("STORE-D", checked.getVoucherStoreCode());
		assertNull(off.getPayments().get(2).getVoucherNumber(), "switch off: a voucher not checked is sent as before");
		assertNull(off.getPayments().get(0).getVoucherNumber());

		TicketCopyDTO on = copy(payments, true);
		assertEquals("VOU-STORE-B-202612-000002", on.getPayments().get(2).getVoucherNumber());
		assertNull(on.getPayments().get(2).getVoucherStoreCode());
		assertNull(on.getPayments().get(0).getVoucherNumber(), "never on another payment");
		String sent = json.writeValueAsString(on);
		assertEquals(2, sent.split("\"voucherNumber\"", -1).length - 1, sent);
		assertEquals(1, sent.split("\"voucherStoreCode\":\"STORE-D\"", -1).length - 1, sent);
	}
}
