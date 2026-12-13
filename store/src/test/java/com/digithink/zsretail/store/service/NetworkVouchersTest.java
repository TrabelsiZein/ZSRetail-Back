package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ForeignVoucherDTO;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.service.ForeignVouchers;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;

/**
 * 3.7.0, exchange step 3, parts 3d + 3e: the vouchers between stores at the till, the head office's answers given (the
 * client mocked; its wire in HeadOfficeClientVouchersTest). Store B sells. Another store's voucher (3d) is held at the
 * head office or the sale refused, each refusal with its code; B's own voucher (3e) is held too, the head office's rest
 * winning, lenient when the head office does not answer or does not have it yet. After a rollback every hold tried is
 * released. Switch off: nothing read, no call.
 */
class NetworkVouchersTest {

	private static final String FOREIGN = "VOU-STORE-D-202612-000001";
	private static final String OWN = "VOU-STORE-B-202612-000004";
	private static final String OLD_OWN = "VOU-202612-000001";
	private static final String SALE = "STORE-B261213001";

	private final ForeignVouchers vouchersSwitch = mock(ForeignVouchers.class);
	private final HeadOfficeClient client = mock(HeadOfficeClient.class);
	private final ReturnVoucherRepository repository = mock(ReturnVoucherRepository.class);
	private final TillEvents events = mock(TillEvents.class);
	private final Map<String, ReturnVoucher> local = new HashMap<>();
	private final PaymentMethod voucherMethod = new PaymentMethod();
	private final PaymentMethod cashMethod = new PaymentMethod();
	private NetworkVouchers network;
	private SalesHeader sale;

	private static void set(Object target, String name, Object value) throws Exception {
		Field field = NetworkVouchers.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	@BeforeEach
	void setUp() throws Exception {
		network = new NetworkVouchers();
		set(network, "foreignVouchers", vouchersSwitch);
		set(network, "headOfficeClient", client);
		set(network, "returnVoucherRepository", repository);
		set(network, "returnVoucherService", new ReturnVoucherService());
		set(network, "tillEvents", events);
		when(vouchersSwitch.on()).thenReturn(true);
		when(repository.findByVoucherNumber(anyString())).thenAnswer(call -> Optional.ofNullable(local.get(call.getArgument(0))));
		when(repository.save(any(ReturnVoucher.class))).thenAnswer(call -> call.getArgument(0));
		local.put(OWN, voucher(OWN, 30.0, 10.0));
		local.put(OLD_OWN, voucher(OLD_OWN, 50.0, 5.0));
		voucherMethod.setType(PaymentMethodType.RETURN_VOUCHER);
		cashMethod.setType(PaymentMethodType.CLIENT_ESPECES);
		sale = new SalesHeader();
		sale.setId(77L);
		sale.setSalesNumber(SALE);
		TransactionSynchronizationManager.initSynchronization();
	}

	@AfterEach
	void tearDown() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	private static ReturnVoucher voucher(String number, double amount, double used) {
		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setVoucherNumber(number);
		voucher.setVoucherAmount(amount);
		voucher.setUsedAmount(used);
		voucher.setExpiryDate(LocalDate.now().plusDays(30));
		return voucher;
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

	private static ForeignVoucherDTO answer(String storeCode, double rest) {
		ForeignVoucherDTO dto = new ForeignVoucherDTO();
		dto.setStoreCode(storeCode);
		dto.setStoreName("Magasin " + storeCode.substring(6));
		dto.setRest(rest);
		return dto;
	}

	private static LiveAnswer<ForeignVoucherDTO> ok(String storeCode, double rest) {
		return LiveAnswer.ok(answer(storeCode, rest));
	}

	private static LiveAnswer<ForeignVoucherDTO> refused(int status, String code) {
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("voucherNumber", "X");
		return LiveAnswer.refused(status, "refused " + code, code, params);
	}

	private static LiveAnswer<ForeignVoucherDTO> offline() {
		return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "head office unreachable"));
	}

	private void hold(Payment... payments) {
		network.holdForSale(sale, new ArrayList<>(Arrays.asList(payments)), null);
	}

	private static void rollback() {
		List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
		TransactionSynchronizationManager.clearSynchronization();
		registered.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
	}

	private static void commit() {
		List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
		TransactionSynchronizationManager.clearSynchronization();
		registered.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
	}

	// ─── Switch off, nothing to hold ─────────────────────────────────

	@Test
	@DisplayName("Switch off: no voucher read, no call, the payments untouched; a sale without a voucher calls nothing")
	void switchOff() {
		when(vouchersSwitch.on()).thenReturn(false);
		Payment foreign = pay(FOREIGN, 20.0);
		hold(foreign, pay(OWN, 5.0));
		assertFalse(network.foreign(FOREIGN));
		verifyNoInteractions(client, repository);
		assertNull(foreign.getVoucherStoreCode());
		assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());

		when(vouchersSwitch.on()).thenReturn(true);
		hold(cash(50.0));
		verifyNoInteractions(client);
	}

	@Test
	@DisplayName("foreign(): a number not in this database while on; a local one, a blank one, or the switch off: not")
	void foreignNumber() {
		assertTrue(network.foreign(FOREIGN));
		assertFalse(network.foreign(OWN));
		assertFalse(network.foreign("  "));
		assertFalse(network.foreign(null));
	}

	// ─── 3d: another store's voucher ─────────────────────────────────

	@Test
	@DisplayName("Another store's voucher: held for the sale with the payments' sum, the issuing store on each payment")
	void acceptForeign() {
		when(client.holdVoucher(FOREIGN, SALE, 12.5)).thenReturn(ok("STORE-D", 7.5));
		Payment first = pay(FOREIGN, 5.0);
		Payment second = pay(FOREIGN, 7.5);
		hold(first, cash(3.0), second);
		verify(client, times(1)).holdVoucher(anyString(), anyString(), anyDouble());
		assertEquals("STORE-D", first.getVoucherStoreCode());
		assertEquals("STORE-D", second.getVoucherStoreCode());
		commit();
		verify(client, never()).releaseVoucher(anyString(), anyString());
	}

	@Test
	@DisplayName("Each head office refusal is the sale's refusal with its own code and params (409, 400 for an invalid body)")
	void eachRefusal() {
		Object[][] cases = { { 404, "FOREIGN_VOUCHER_UNKNOWN" }, { 404, "FOREIGN_VOUCHER_NOT_ARRIVED" },
				{ 409, "FOREIGN_VOUCHER_AMBIGUOUS" }, { 403, "FOREIGN_VOUCHER_STORE_OFF" },
				{ 409, "FOREIGN_VOUCHER_STORE_OFFLINE" }, { 409, "FOREIGN_VOUCHER_EXPIRED" },
				{ 409, "FOREIGN_VOUCHER_USED_UP" }, { 409, "FOREIGN_VOUCHER_OVER" }, { 403, "FOREIGN_VOUCHERS_OFF" } };
		for (Object[] c : cases) {
			when(client.holdVoucher(eq(FOREIGN), anyString(), anyDouble())).thenReturn(refused((Integer) c[0], (String) c[1]));
			ExchangeRefusal refusal = assertThrows(ExchangeRefusal.class, () -> hold(pay(FOREIGN, 5.0)));
			assertEquals(c[1], refusal.getCode());
			assertEquals(409, refusal.getStatus());
			assertEquals("X", refusal.getParams().get("voucherNumber"));
		}
		when(client.holdVoucher(eq(FOREIGN), anyString(), anyDouble())).thenReturn(refused(400, "FOREIGN_VOUCHER_INVALID"));
		assertEquals(400, assertThrows(ExchangeRefusal.class, () -> hold(pay(FOREIGN, 5.0))).getStatus());
		when(client.holdVoucher(eq(FOREIGN), anyString(), anyDouble()))
				.thenReturn(LiveAnswer.refused(409, "no code", null, Collections.emptyMap()));
		assertEquals(NetworkVouchers.HEAD_OFFICE_REFUSED,
				assertThrows(ExchangeRefusal.class, () -> hold(pay(FOREIGN, 5.0))).getCode());
	}

	@Test
	@DisplayName("Head office offline: another store's voucher refused (FOREIGN_VOUCHER_HEAD_OFFICE_OFFLINE), nothing debited")
	void foreignOffline() {
		when(client.holdVoucher(eq(FOREIGN), anyString(), anyDouble())).thenReturn(offline());
		Payment payment = pay(FOREIGN, 5.0);
		ExchangeRefusal refusal = assertThrows(ExchangeRefusal.class, () -> hold(payment));
		assertEquals(NetworkVouchers.HEAD_OFFICE_OFFLINE, refusal.getCode());
		assertEquals(FOREIGN, refusal.getParams().get("voucherNumber"));
		assertNull(payment.getVoucherStoreCode());
		verify(repository, never()).save(any());
	}

	@Test
	@DisplayName("A hold then a rollback: every hold tried released after it (the refused one too), best effort; none after"
			+ " a commit")
	void holdRollbackRelease() {
		when(client.holdVoucher(eq(OWN), anyString(), anyDouble())).thenReturn(ok("STORE-B", 15.0));
		when(client.holdVoucher(eq(FOREIGN), anyString(), anyDouble())).thenReturn(offline());
		when(client.releaseVoucher(OWN, SALE)).thenThrow(new IllegalStateException("network down"));
		when(client.releaseVoucher(FOREIGN, SALE)).thenReturn(ok("STORE-D", 30.0));
		assertThrows(ExchangeRefusal.class, () -> hold(pay(OWN, 5.0), pay(FOREIGN, 10.0)));
		rollback(); // a failing release is only logged
		verify(client).releaseVoucher(OWN, SALE);
		verify(client).releaseVoucher(FOREIGN, SALE);

		TransactionSynchronizationManager.initSynchronization();
		when(client.holdVoucher(eq(FOREIGN), anyString(), anyDouble())).thenReturn(ok("STORE-D", 20.0));
		hold(pay(FOREIGN, 10.0));
		rollback(); // the sale failed later (stock, the exchange's call 2): released too
		verify(client, times(2)).releaseVoucher(FOREIGN, SALE);
	}

	// ─── 3e: the store's own voucher ─────────────────────────────────

	@Test
	@DisplayName("Own voucher held: its store code on the payment, the amount added to checkedUsedAmount (reported apart)")
	void ownHeld() {
		when(client.holdVoucher(OWN, SALE, 5.0)).thenReturn(ok("STORE-B", 15.0));
		Payment payment = pay(OWN, 5.0);
		hold(payment);
		assertEquals("STORE-B", payment.getVoucherStoreCode());
		assertEquals(5.0, local.get(OWN).getCheckedUsedAmount());
		verify(repository).save(local.get(OWN));

		when(client.holdVoucher(eq(OWN), anyString(), anyDouble())).thenReturn(ok("STORE-B", 12.5));
		sale.setSalesNumber("STORE-B261213002");
		hold(pay(OWN, 2.5));
		assertEquals(7.5, local.get(OWN).getCheckedUsedAmount());
		verify(events, never()).voucherNotChecked(any(), anyString(), anyDouble(), anyString());
	}

	@Test
	@DisplayName("Own voucher, head office offline, or the voucher unknown or not arrived there: lenient, VOUCHER_NOT_CHECKED,"
			+ " no store code, nothing checked")
	void ownLenient() {
		Map<String, LiveAnswer<ForeignVoucherDTO>> cases = new LinkedHashMap<>();
		cases.put("head office unreachable", offline());
		cases.put("FOREIGN_VOUCHER_UNKNOWN", refused(404, "FOREIGN_VOUCHER_UNKNOWN"));
		cases.put("FOREIGN_VOUCHER_NOT_ARRIVED", refused(404, "FOREIGN_VOUCHER_NOT_ARRIVED"));
		for (Map.Entry<String, LiveAnswer<ForeignVoucherDTO>> c : cases.entrySet()) {
			when(client.holdVoucher(eq(OWN), anyString(), anyDouble())).thenReturn(c.getValue());
			Payment payment = pay(OWN, 5.0);
			hold(payment);
			assertNull(payment.getVoucherStoreCode());
			assertNull(local.get(OWN).getCheckedUsedAmount());
			verify(events).voucherNotChecked(sale, OWN, 5.0, c.getKey());
		}
	}

	@Test
	@DisplayName("Own voucher refused by the head office: an old number open in two stores (ambiguous), above its rest, used"
			+ " up elsewhere")
	void ownRefused() {
		when(client.holdVoucher(eq(OLD_OWN), anyString(), anyDouble())).thenReturn(refused(409, "FOREIGN_VOUCHER_AMBIGUOUS"));
		assertEquals("FOREIGN_VOUCHER_AMBIGUOUS",
				assertThrows(ExchangeRefusal.class, () -> hold(pay(OLD_OWN, 5.0))).getCode());
		for (String code : new String[] { "FOREIGN_VOUCHER_OVER", "FOREIGN_VOUCHER_USED_UP" }) {
			when(client.holdVoucher(eq(OWN), anyString(), anyDouble())).thenReturn(refused(409, code));
			assertEquals(code, assertThrows(ExchangeRefusal.class, () -> hold(pay(OWN, 5.0))).getCode());
		}
		assertNull(local.get(OWN).getCheckedUsedAmount());
		verify(events, never()).voucherNotChecked(any(), anyString(), anyDouble(), anyString());
	}

	@Test
	@DisplayName("The exchange's own credit voucher never calls the head office; another voucher of the same sale is held")
	void exchangeCredit() {
		String credit = "VOU-STORE-B-202612-000009";
		local.put(credit, voucher(credit, 40.0, 40.0));
		network.holdForSale(sale, new ArrayList<>(Collections.singletonList(pay(credit, 40.0))), credit);
		verifyNoInteractions(client);
		when(client.holdVoucher(FOREIGN, SALE, 6.0)).thenReturn(ok("STORE-D", 0.0));
		network.holdForSale(sale, new ArrayList<>(Arrays.asList(pay(credit, 40.0), pay(FOREIGN, 6.0))), credit);
		verify(client, never()).holdVoucher(eq(credit), anyString(), anyDouble());
		verify(client).holdVoucher(FOREIGN, SALE, 6.0);
	}

	// ─── 3g + 3h: the answers kept for the "reste" slip, the events ───

	@Test
	@DisplayName("3g + 3h: a hold's answer kept on the sale (own and other store's); FOREIGN_VOUCHER_USED for another store's"
			+ " only; each refusal noted with its gesture and amount (the unknown number filtered by TillEvents)")
	void heldAndEvents() {
		when(client.holdVoucher(FOREIGN, SALE, 12.5)).thenReturn(ok("STORE-D", 7.5));
		when(client.holdVoucher(OWN, SALE, 5.0)).thenReturn(ok("STORE-B", 15.0));
		hold(pay(FOREIGN, 12.5), pay(OWN, 5.0));
		assertEquals(7.5, sale.getHeldVouchers().get(FOREIGN).getRest());
		assertEquals("Magasin D", sale.getHeldVouchers().get(FOREIGN).getStoreName());
		assertEquals(15.0, sale.getHeldVouchers().get(OWN).getRest());
		verify(events).foreignVoucherUsed(sale, FOREIGN, "STORE-D", 12.5, 7.5);
		verify(events, never()).foreignVoucherUsed(any(), eq(OWN), anyString(), anyDouble(), any());

		when(client.holdVoucher(eq(FOREIGN), anyString(), anyDouble())).thenReturn(refused(409, "FOREIGN_VOUCHER_OVER"));
		ExchangeRefusal over = assertThrows(ExchangeRefusal.class, () -> hold(pay(FOREIGN, 5.0)));
		verify(events).foreignVoucherRefused(FOREIGN, over, NetworkVouchers.SALE, 5.0);
		when(client.holdVoucher(eq(OWN), anyString(), anyDouble())).thenReturn(refused(409, "FOREIGN_VOUCHER_USED_UP"));
		ExchangeRefusal usedUp = assertThrows(ExchangeRefusal.class, () -> hold(pay(OWN, 5.0)));
		verify(events).foreignVoucherRefused(OWN, usedUp, NetworkVouchers.SALE, 5.0);
		when(client.foreignVoucher(FOREIGN)).thenReturn(offline());
		ExchangeRefusal offline = assertThrows(ExchangeRefusal.class, () -> network.validate(FOREIGN));
		verify(events).foreignVoucherRefused(FOREIGN, offline, NetworkVouchers.CHECK, null);
	}

	// ─── The payment page's question ─────────────────────────────────

	@Test
	@DisplayName("Validate, another store's voucher: its store and the head office's rest; refused or offline with its code")
	void validateForeign() {
		when(client.foreignVoucher(FOREIGN)).thenReturn(ok("STORE-D", 17.25));
		Map<String, Object> found = network.validate(" " + FOREIGN + " ");
		assertEquals(true, found.get("isValid"));
		assertEquals(17.25, found.get("remainingAmount"));
		assertEquals("STORE-D", found.get("storeCode"));
		assertEquals("Magasin D", found.get("storeName"));
		assertEquals(true, found.get("foreign"));
		assertEquals(true, found.get("headOfficeChecked"));

		when(client.foreignVoucher(FOREIGN)).thenReturn(refused(409, "FOREIGN_VOUCHER_STORE_OFFLINE"));
		assertEquals("FOREIGN_VOUCHER_STORE_OFFLINE",
				assertThrows(ExchangeRefusal.class, () -> network.validate(FOREIGN)).getCode());
		when(client.foreignVoucher(FOREIGN)).thenReturn(offline());
		assertEquals(NetworkVouchers.HEAD_OFFICE_OFFLINE,
				assertThrows(ExchangeRefusal.class, () -> network.validate(FOREIGN)).getCode());
	}

	@Test
	@DisplayName("Validate, own voucher: the head office's rest when less; offline or unknown there: the local rest; refused"
			+ " when the head office refuses it; expired here: the head office not asked")
	void validateOwn() {
		when(client.foreignVoucher(OWN)).thenReturn(ok("STORE-B", 12.0));
		Map<String, Object> lowered = network.validate(OWN);
		assertEquals(12.0, lowered.get("remainingAmount"));
		assertEquals(true, lowered.get("headOfficeChecked"));
		assertEquals(false, lowered.get("foreign"));
		when(client.foreignVoucher(OWN)).thenReturn(ok("STORE-B", 25.0));
		assertEquals(20.0, network.validate(OWN).get("remainingAmount"));

		when(client.foreignVoucher(OWN)).thenReturn(offline());
		Map<String, Object> offline = network.validate(OWN);
		assertEquals(20.0, offline.get("remainingAmount"));
		assertEquals(false, offline.get("headOfficeChecked"));
		when(client.foreignVoucher(OWN)).thenReturn(refused(404, "FOREIGN_VOUCHER_NOT_ARRIVED"));
		assertEquals(20.0, network.validate(OWN).get("remainingAmount"));

		when(client.foreignVoucher(OLD_OWN)).thenReturn(refused(409, "FOREIGN_VOUCHER_AMBIGUOUS"));
		assertEquals("FOREIGN_VOUCHER_AMBIGUOUS",
				assertThrows(ExchangeRefusal.class, () -> network.validate(OLD_OWN)).getCode());

		String expired = "VOU-STORE-B-202601-000001";
		ReturnVoucher old = voucher(expired, 10.0, 0.0);
		old.setExpiryDate(LocalDate.now().minusDays(1));
		local.put(expired, old);
		assertEquals(false, network.validate(expired).get("isValid"));
		verify(client, never()).foreignVoucher(expired);
	}

	@Test
	@DisplayName("On every store linked to a head office")
	void condition() {
		assertEquals(Installation.LINKED_TO_HEAD_OFFICE,
				NetworkVouchers.class.getAnnotation(ConditionalOnInstallation.class).value());
	}
}
