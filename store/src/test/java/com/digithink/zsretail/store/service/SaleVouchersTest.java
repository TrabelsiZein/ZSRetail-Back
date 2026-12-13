package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.dto.ForeignVoucherDTO;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.store.model.ReturnVoucherUse;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;
import com.digithink.zsretail.store.repository.ReturnVoucherUseRepository;

/**
 * 3.7.0, exchange step 3, part 3g: the vouchers a ticket was paid with (SaleVouchers: the payment row's store, the "reste"
 * slip's rest) and where a voucher was used (VoucherUsesList: the return's detail). Store B; D is another store.
 */
class SaleVouchersTest {

	private static final String OWN = "VOU-STORE-B-202612-000004";
	private static final String FOREIGN = "VOU-STORE-D-202612-000001";

	private final ReturnVoucherRepository repository = mock(ReturnVoucherRepository.class);
	private final GeneralSetupService setup = mock(GeneralSetupService.class);
	private final PaymentRepository paymentRepository = mock(PaymentRepository.class);
	private final ReturnVoucherUseRepository useRepository = mock(ReturnVoucherUseRepository.class);
	private final Map<String, ReturnVoucher> local = new HashMap<>();
	private final PaymentMethod voucherMethod = new PaymentMethod();
	private final PaymentMethod cashMethod = new PaymentMethod();
	private SaleVouchers saleVouchers;
	private SalesHeader sale;

	@BeforeEach
	void setUp() {
		saleVouchers = new SaleVouchers(repository, new ReturnVoucherService(), setup);
		when(repository.findByVoucherNumber(anyString())).thenAnswer(call -> Optional.ofNullable(local.get(call.getArgument(0))));
		when(setup.findValueByCode("DEFAULT_LOCATION")).thenReturn(" STORE-B ");
		voucherMethod.setType(PaymentMethodType.RETURN_VOUCHER);
		cashMethod.setType(PaymentMethodType.CLIENT_ESPECES);
		ReturnVoucher own = new ReturnVoucher();
		own.setId(4L);
		own.setVoucherNumber(OWN);
		own.setVoucherAmount(30.0);
		own.setUsedAmount(18.0); // after this sale's 8,000
		own.setExpiryDate(LocalDate.of(2027, 1, 12));
		local.put(OWN, own);
		sale = new SalesHeader();
		sale.setSalesNumber("STORE-B261213001");
	}

	private Payment pay(String reference, double amount) {
		Payment payment = new Payment();
		payment.setPaymentMethod(voucherMethod);
		payment.setPaymentReference(reference);
		payment.setTotalAmount(amount);
		return payment;
	}

	private Payment cash(double amount) {
		Payment payment = new Payment();
		payment.setPaymentMethod(cashMethod);
		payment.setTotalAmount(amount);
		return payment;
	}

	private static ForeignVoucherDTO answer(String store, double rest, double amount) {
		ForeignVoucherDTO dto = new ForeignVoucherDTO();
		dto.setStoreCode(store);
		dto.setStoreName("Magasin " + store.substring(6));
		dto.setRest(rest);
		dto.setAmount(amount);
		dto.setExpiryDate(LocalDate.of(2027, 2, 1));
		return dto;
	}

	@Test
	@DisplayName("Own voucher: its local rest after the sale, the store's code; another store's: the head office's rest and"
			+ " store; the payments of one voucher added; cash and the exchange's credit not listed")
	void entries() {
		Map<String, ForeignVoucherDTO> held = new HashMap<>();
		held.put(FOREIGN, answer("STORE-D", 7.5, 50.0));
		sale.setHeldVouchers(held);
		Payment foreignFirst = pay(FOREIGN, 10.0);
		foreignFirst.setVoucherStoreCode("STORE-D");
		Payment credit = pay("VOU-STORE-B-202612-000009", 40.0);
		credit.setExchangeCredit(true);
		List<Map<String, Object>> list = saleVouchers.of(sale,
				Arrays.asList(foreignFirst, cash(3.0), pay(OWN, 8.0), pay(FOREIGN + " ", 2.5), credit), true);
		assertEquals(2, list.size());
		Map<String, Object> foreign = list.get(0);
		assertEquals(FOREIGN, foreign.get("voucherNumber"));
		assertEquals(12.5, foreign.get("amount"));
		assertEquals("STORE-D", foreign.get("storeCode"));
		assertEquals("Magasin D", foreign.get("storeName"));
		assertEquals(true, foreign.get("foreign"));
		assertEquals(7.5, foreign.get("rest"));
		assertEquals(50.0, foreign.get("voucherAmount"));
		assertEquals(LocalDate.of(2027, 2, 1), foreign.get("expiryDate"));
		Map<String, Object> own = list.get(1);
		assertEquals(OWN, own.get("voucherNumber"));
		assertEquals("STORE-B", own.get("storeCode"), "not checked by the head office: the store's own code");
		assertNull(own.get("storeName"));
		assertEquals(false, own.get("foreign"));
		assertEquals(12.0, own.get("rest"));
		assertEquals(30.0, own.get("voucherAmount"));
	}

	@Test
	@DisplayName("Own voucher held at the head office: the smaller of the two rests; a reprint: no rests")
	void ownHeldAndReprint() {
		sale.setHeldVouchers(Collections.singletonMap(OWN, answer("STORE-B", 9.0, 30.0)));
		Map<String, Object> own = saleVouchers.of(sale, Collections.singletonList(pay(OWN, 8.0)), true).get(0);
		assertEquals(9.0, own.get("rest"));
		assertEquals("STORE-B", own.get("storeCode"));
		Map<String, Object> reprint = saleVouchers.of(sale, Collections.singletonList(pay(OWN, 8.0)), false).get(0);
		assertFalse(reprint.containsKey("rest"));
		assertFalse(reprint.containsKey("voucherAmount"));
	}

	@Test
	@DisplayName("No voucher on the ticket: nothing listed and no key added (the answers as before)")
	void none() {
		Map<String, Object> answer = new LinkedHashMap<>();
		saleVouchers.put(answer, sale, Arrays.asList(cash(10.0)), true);
		assertTrue(answer.isEmpty());
		saleVouchers.put(answer, sale, null, true);
		assertTrue(answer.isEmpty());
		saleVouchers.put(answer, sale, new ArrayList<>(Collections.singletonList(pay(OWN, 1.0))), true);
		assertEquals(1, ((List<?>) answer.get("vouchers")).size());
	}

	@Test
	@DisplayName("The uses of a voucher: this store's tickets (one row per ticket) and the other stores', oldest first")
	void uses() {
		VoucherUsesList list = new VoucherUsesList(paymentRepository, useRepository, setup);
		ReturnVoucher own = local.get(OWN);
		Payment first = ticketPayment("STORE-B261212001", LocalDateTime.of(2026, 12, 12, 9, 0), 5.0);
		Payment second = ticketPayment("STORE-B261213001", LocalDateTime.of(2026, 12, 13, 11, 0), 2.0);
		Payment secondAgain = pay(OWN, 1.0);
		secondAgain.setSalesHeader(second.getSalesHeader());
		when(paymentRepository.findVoucherUses(OWN)).thenReturn(Arrays.asList(first, second, secondAgain));
		ReturnVoucherUse elsewhere = new ReturnVoucherUse();
		elsewhere.setStoreCode("STORE-D");
		elsewhere.setStoreName("Magasin D");
		elsewhere.setSalesNumber("STORE-D261212004");
		elsewhere.setAmount(10.0);
		elsewhere.setUsedAt(LocalDateTime.of(2026, 12, 12, 15, 0));
		when(useRepository.findByReturnVoucherIdOrderByUsedAtAscIdAsc(4L)).thenReturn(Collections.singletonList(elsewhere));

		List<Map<String, Object>> rows = list.of(own);
		assertEquals(Arrays.asList("STORE-B261212001", "STORE-D261212004", "STORE-B261213001"),
				Arrays.asList(rows.get(0).get("salesNumber"), rows.get(1).get("salesNumber"), rows.get(2).get("salesNumber")));
		assertEquals("STORE-B", rows.get(0).get("storeCode"));
		assertEquals(true, rows.get(0).get("here"));
		assertEquals(false, rows.get(1).get("here"));
		assertEquals("Magasin D", rows.get(1).get("storeName"));
		assertEquals(3.0, rows.get(2).get("amount"), "the ticket's two payments with it");
		assertTrue(list.of(null).isEmpty());
	}

	@Test
	@DisplayName("After the step 3 screen test: an own ticket paid without the head office's check is marked notChecked,"
			+ " only when the voucher was used in other stores too; the amount over the voucher's")
	void notCheckedAndOverUsed() {
		VoucherUsesList list = new VoucherUsesList(paymentRepository, useRepository, setup);
		ReturnVoucher own = local.get(OWN);
		Payment offline = ticketPayment("STORE-B261212001", LocalDateTime.of(2026, 12, 12, 9, 0), 5.0); // no store code
		Payment held = ticketPayment("STORE-B261213001", LocalDateTime.of(2026, 12, 13, 11, 0), 2.0);
		held.setVoucherStoreCode("STORE-B"); // held at the head office
		when(paymentRepository.findVoucherUses(OWN)).thenReturn(Arrays.asList(offline, held));
		when(useRepository.findByReturnVoucherIdOrderByUsedAtAscIdAsc(4L)).thenReturn(Collections.emptyList());
		for (Map<String, Object> row : list.of(own)) {
			assertFalse(row.containsKey("notChecked"), "no use elsewhere: nothing to say");
		}

		ReturnVoucherUse elsewhere = new ReturnVoucherUse();
		elsewhere.setStoreCode("STORE-D");
		elsewhere.setSalesNumber("STORE-D261212004");
		elsewhere.setAmount(10.0);
		elsewhere.setUsedAt(LocalDateTime.of(2026, 12, 12, 15, 0));
		when(useRepository.findByReturnVoucherIdOrderByUsedAtAscIdAsc(4L)).thenReturn(Collections.singletonList(elsewhere));
		List<Map<String, Object>> rows = list.of(own);
		assertEquals(true, rows.get(0).get("notChecked"));
		assertFalse(rows.get(1).containsKey("notChecked"), "the other store's use");
		assertFalse(rows.get(2).containsKey("notChecked"), "held at the head office");

		assertEquals(0.0, VoucherUsesList.overUsed(own), "18 of 30");
		own.setUsedAmount(46.41);
		own.setVoucherAmount(23.8);
		assertEquals(22.61, VoucherUsesList.overUsed(own), 0.0005);
		own.setUsedAmount(20.0);
		own.setForfeitedAmount(5.0);
		assertEquals(1.2, VoucherUsesList.overUsed(own), 0.0005, "the amount given up counts");
		assertEquals(0.0, VoucherUsesList.overUsed(null));
	}

	@Test
	@DisplayName("After the step 3 screen test: the Returns list's mark, per voucher its uses elsewhere (count, amount);"
			+ " no voucher on the page: no query")
	void usedElsewhereMark() {
		VoucherUsesList list = new VoucherUsesList(paymentRepository, useRepository, setup);
		assertTrue(list.elsewhereByVoucher(Collections.emptySet()).isEmpty());
		org.mockito.Mockito.verify(useRepository, org.mockito.Mockito.never()).sumByVoucherIds(org.mockito.ArgumentMatchers.any());
		when(useRepository.sumByVoucherIds(org.mockito.ArgumentMatchers.any())).thenReturn(
				Collections.singletonList(new Object[] { 4L, 2L, 32.65799999 }));
		Map<Long, Map<String, Object>> marks = list.elsewhereByVoucher(new java.util.HashSet<>(Arrays.asList(4L, 9L)));
		assertEquals(1, marks.size(), "voucher 9: no use elsewhere, no mark");
		assertEquals(2L, marks.get(4L).get("usedElsewhereCount"));
		assertEquals(32.658, marks.get(4L).get("usedElsewhereAmount"));
	}

	private Payment ticketPayment(String salesNumber, LocalDateTime date, double amount) {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber(salesNumber);
		ticket.setSalesDate(date);
		Payment payment = pay(OWN, amount);
		payment.setSalesHeader(ticket);
		return payment;
	}
}
