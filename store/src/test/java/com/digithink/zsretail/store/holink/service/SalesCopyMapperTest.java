package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.dto.PaymentCopyDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.SessionCopyDTO;
import com.digithink.zsretail.core.link.dto.SessionCountCopyDTO;
import com.digithink.zsretail.core.link.dto.SessionScannedCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketLineCopyDTO;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.CounterType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.store.model.ScannedTicketPayment;
import com.digithink.zsretail.store.model.SessionCashCount;
import com.digithink.zsretail.store.service.ScannedTicketsSummary;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Head office plan, task 2.2: the copies of a ticket, a return and a session closing. Every reference travels as a
 * business code plus a readable name, never a database id; lines keep the store's order. Plain JUnit on entities built
 * in memory.
 */
class SalesCopyMapperTest {

	/** Database ids used in the entities: none of them may appear in a copy. */
	private static final long[] IDS = { 987001, 987002, 987003, 987004, 987005, 987006, 987007, 987008, 987009,
			987010, 987011, 987012, 987013, 987014, 987015, 987016, 987017 };

	private static final LocalDateTime SOLD = LocalDateTime.of(2026, 10, 3, 10, 15, 30);

	/** Like the head office's Spring Boot mapper: java.time as ISO strings, unknown fields ignored. */
	private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

	private static UserAccount user(long id, String login, String name) {
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername(login);
		user.setFullName(name);
		return user;
	}

	private static CashierSession session(long id, String number) {
		CashierSession session = new CashierSession();
		session.setId(id);
		session.setSessionNumber(number);
		return session;
	}

	private static Item item(long id, String code, String name) {
		Item item = new Item();
		item.setId(id);
		item.setItemCode(code);
		item.setName(name);
		return item;
	}

	private static PaymentMethod method(long id, String code, String name) {
		PaymentMethod method = new PaymentMethod();
		method.setId(id);
		method.setCode(code);
		method.setName(name);
		return method;
	}

	private static Promotion promotion(long id, String code, String name) {
		Promotion promotion = new Promotion();
		promotion.setId(id);
		promotion.setCode(code);
		promotion.setName(name);
		return promotion;
	}

	/** Every field name in the JSON tree: none may be an id. */
	private static void assertNoDatabaseId(Object copy, ObjectMapper mapper) {
		JsonNode json = mapper.valueToTree(copy);
		List<String> names = new ArrayList<>();
		collectNames(json, names);
		for (String name : names) {
			assertFalse(name.equals("id") || name.endsWith("Id") || name.endsWith("ID"), "field " + name);
		}
		for (long id : IDS) {
			assertFalse(json.toString().contains(Long.toString(id)), "id " + id + " in " + json);
		}
	}

	private static void collectNames(JsonNode node, List<String> names) {
		if (node.isObject()) {
			Iterator<String> fields = node.fieldNames();
			while (fields.hasNext()) {
				String name = fields.next();
				names.add(name);
				collectNames(node.get(name), names);
			}
		} else if (node.isArray()) {
			node.forEach(child -> collectNames(child, names));
		}
	}

	// --- Ticket ---

	private SalesHeader fullTicket() {
		SalesHeader header = new SalesHeader();
		header.setId(IDS[0]);
		header.setSalesNumber("SHOWROOM-S-20261003-0007");
		header.setSalesDate(SOLD);
		header.setCompletedDate(SOLD.plusMinutes(2));
		header.setStatus(TransactionStatus.COMPLETED);
		header.setSubtotal(84.03);
		header.setTaxAmount(15.97);
		header.setDiscountAmount(10.0);
		header.setDiscountPercentage(9.09);
		header.setTotalAmount(100.0);
		header.setPaidAmount(120.0);
		header.setChangeAmount(20.0);
		header.setDiscountSource("PROMOTION");
		header.setPromotion(promotion(IDS[1], "PROMO-CART-10", "Cart 10 TND off"));
		Customer customer = new Customer();
		customer.setId(IDS[2]);
		customer.setCustomerCode("C00042");
		customer.setName("Société Ben Ali");
		header.setCustomer(customer);
		header.setCreatedByUser(user(IDS[3], "cashier1", "Amira Cashier"));
		header.setCashierSession(session(IDS[4], "SES-2026-0112"));
		LoyaltyMember member = new LoyaltyMember();
		member.setId(IDS[5]);
		member.setCardNumber("LYL-000017");
		member.setFirstName("Sami");
		member.setLastName("Trabelsi");
		header.setLoyaltyMember(member);
		header.setLoyaltyPointsEarned(10);
		header.setLoyaltyPointsRedeemed(50);
		header.setLoyaltyDeductionAmount(5.0);
		header.setInvoiced(true);
		header.setInvoiceNumber("FAC-0003");
		header.setTableNumber(4);
		header.setNotes("Split from T-1");
		header.setSynchronizationStatus(com.digithink.zsretail.core.model.enumeration.SynchronizationStatus.TOTALLY_SYNCHED);
		header.setErpNo("NAV-123");
		return header;
	}

	private static SalesLine line(long id, Item item, int quantity, String discountSource, Promotion promotion) {
		SalesLine line = new SalesLine();
		line.setId(id);
		line.setItem(item);
		line.setQuantity(BigDecimal.valueOf(quantity));
		line.setUnitPrice(16.81);
		line.setUnitPriceIncludingVat(20.0);
		line.setVatPercent(19);
		line.setVatAmount(3.19 * quantity);
		line.setDiscountPercentage(promotion == null ? null : 10.0);
		line.setDiscountAmount(promotion == null ? null : 2.0);
		line.setDiscountSource(discountSource);
		line.setPromotion(promotion);
		line.setLineTotal(16.81 * quantity);
		line.setLineTotalIncludingVat(20.0 * quantity);
		line.setSynched(true);
		return line;
	}

	@Test
	@DisplayName("Ticket: header, loyalty, customer, cashier and session by code and name; lines in store order; payments")
	void ticket() {
		SalesLine second = line(IDS[7], item(IDS[8], "ITM-200", "Shampoo 250 ml"), 1, null, null);
		SalesLine first = line(IDS[6], item(IDS[9], "ITM-100", "Soap"), 2, "PROMOTION",
				promotion(IDS[10], "PROMO-SOAP", "Soap -10%"));
		Payment cash = new Payment();
		cash.setId(IDS[11]);
		cash.setPaymentMethod(method(IDS[12], "ESP", "Espèces"));
		cash.setTotalAmount(70.0);
		cash.setPaymentDate(SOLD.plusMinutes(2));
		Payment cheque = new Payment();
		cheque.setId(IDS[13]);
		cheque.setPaymentMethod(method(IDS[14], "CHQ", "Chèque"));
		cheque.setTotalAmount(50.0);
		cheque.setPaymentDate(SOLD.plusMinutes(2));
		cheque.setTitleNumber("CH-778899");
		cheque.setDueDate(LocalDate.of(2026, 11, 3));

		TicketCopyDTO copy = SalesCopyMapper.ticket(fullTicket(), Arrays.asList(second, first),
				Arrays.asList(cheque, cash));

		assertEquals("SHOWROOM-S-20261003-0007", copy.getSalesNumber());
		assertEquals(SOLD, copy.getSalesDate());
		assertEquals(SOLD.plusMinutes(2), copy.getCompletedDate());
		assertEquals("COMPLETED", copy.getStatus());
		assertEquals(84.03, copy.getSubtotal());
		assertEquals(15.97, copy.getTaxAmount());
		assertEquals(10.0, copy.getDiscountAmount());
		assertEquals(9.09, copy.getDiscountPercentage());
		assertEquals(100.0, copy.getTotalAmount());
		assertEquals(120.0, copy.getPaidAmount());
		assertEquals(20.0, copy.getChangeAmount());
		assertEquals("PROMOTION", copy.getDiscountSource());
		assertEquals("PROMO-CART-10", copy.getPromotionCode());
		assertEquals("Cart 10 TND off", copy.getPromotionName());
		assertEquals("C00042", copy.getCustomerCode());
		assertEquals("Société Ben Ali", copy.getCustomerName());
		assertEquals("cashier1", copy.getCashierLogin());
		assertEquals("Amira Cashier", copy.getCashierName());
		assertEquals("SES-2026-0112", copy.getSessionNumber());
		assertEquals("LYL-000017", copy.getLoyaltyCardNumber());
		assertEquals("Sami Trabelsi", copy.getLoyaltyMemberName());
		assertEquals(10, copy.getLoyaltyPointsEarned());
		assertEquals(50, copy.getLoyaltyPointsRedeemed());
		assertEquals(5.0, copy.getLoyaltyDeductionAmount());
		assertEquals(true, copy.getInvoiced());
		assertEquals("FAC-0003", copy.getInvoiceNumber());
		assertEquals(4, copy.getTableNumber());
		assertEquals("Split from T-1", copy.getNotes());

		assertEquals(2, copy.getLines().size());
		TicketLineCopyDTO line1 = copy.getLines().get(0);
		assertEquals(1, line1.getLineNo());
		assertEquals("ITM-100", line1.getItemCode(), "store order: lowest id first");
		assertEquals("Soap", line1.getItemName());
		assertEquals(BigDecimal.valueOf(2), line1.getQuantity());
		assertEquals(16.81, line1.getUnitPrice());
		assertEquals(20.0, line1.getUnitPriceIncludingVat());
		assertEquals(19, line1.getVatPercent());
		assertEquals(10.0, line1.getDiscountPercentage());
		assertEquals(2.0, line1.getDiscountAmount());
		assertEquals("PROMOTION", line1.getDiscountSource());
		assertEquals("PROMO-SOAP", line1.getPromotionCode());
		assertEquals(16.81 * 2, line1.getLineTotal());
		assertEquals(40.0, line1.getLineTotalIncludingVat());
		TicketLineCopyDTO line2 = copy.getLines().get(1);
		assertEquals(2, line2.getLineNo());
		assertEquals("ITM-200", line2.getItemCode());
		assertNull(line2.getDiscountSource());
		assertNull(line2.getPromotionCode());

		assertEquals(2, copy.getPayments().size());
		PaymentCopyDTO payment1 = copy.getPayments().get(0);
		assertEquals("ESP", payment1.getPaymentMethodCode());
		assertEquals("Espèces", payment1.getPaymentMethodName());
		assertEquals(70.0, payment1.getAmount());
		PaymentCopyDTO payment2 = copy.getPayments().get(1);
		assertEquals("CHQ", payment2.getPaymentMethodCode());
		assertEquals(50.0, payment2.getAmount());
		assertEquals("CH-778899", payment2.getTitleNumber());
		assertEquals(LocalDate.of(2026, 11, 3), payment2.getDueDate());

		assertNoDatabaseId(copy, mapper);
		String json = mapper.valueToTree(copy).toString();
		assertFalse(json.contains("NAV-123") || json.contains("SYNCHED"), "no ERP field: " + json);
	}

	@Test
	@DisplayName("Walk-in ticket: no customer, member, promotion or cashier gives empty fields, no failure")
	void walkInTicket() {
		SalesHeader header = new SalesHeader();
		header.setId(IDS[0]);
		header.setSalesNumber("T-2");
		header.setSalesDate(SOLD);
		header.setStatus(TransactionStatus.COMPLETED);

		TicketCopyDTO copy = SalesCopyMapper.ticket(header, Collections.emptyList(), null);

		assertEquals("T-2", copy.getSalesNumber());
		assertNull(copy.getCustomerCode());
		assertNull(copy.getCustomerName());
		assertNull(copy.getLoyaltyCardNumber());
		assertNull(copy.getLoyaltyMemberName());
		assertNull(copy.getPromotionCode());
		assertNull(copy.getCashierLogin());
		assertNull(copy.getSessionNumber());
		assertTrue(copy.getLines().isEmpty());
		assertTrue(copy.getPayments().isEmpty());

		LoyaltyMember member = new LoyaltyMember();
		member.setCardNumber("LYL-000018");
		member.setFirstName(" Nour ");
		header.setLoyaltyMember(member);
		assertEquals("Nour", SalesCopyMapper.ticket(header, null, null).getLoyaltyMemberName());
	}

	// --- Return ---

	@Test
	@DisplayName("Return: original sales number, voucher as written at the return, lines in store order")
	void returnCopy() {
		SalesHeader original = new SalesHeader();
		original.setId(IDS[0]);
		original.setSalesNumber("SHOWROOM-S-20261001-0003");
		ReturnHeader header = new ReturnHeader();
		header.setId(IDS[1]);
		header.setReturnNumber("RET-0005");
		header.setReturnDate(SOLD);
		header.setStatus(TransactionStatus.COMPLETED);
		header.setReturnType(ReturnType.RETURN_VOUCHER);
		header.setOriginalSalesHeader(original);
		header.setTotalReturnAmount(40.0);
		header.setDiscountPercentage(5.0);
		header.setCreatedByUser(user(IDS[2], "cashier2", "Karim"));
		header.setCashierSession(session(IDS[3], "SES-2026-0113"));
		header.setNotes("damaged");
		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setId(IDS[4]);
		voucher.setVoucherNumber("BON-0009");
		voucher.setVoucherAmount(40.0);
		voucher.setExpiryDate(LocalDate.of(2027, 1, 1));
		voucher.setUsedAmount(15.0);
		header.setReturnVoucher(voucher);
		ReturnLine late = new ReturnLine();
		late.setId(IDS[6]);
		late.setItem(item(IDS[7], "ITM-200", "Shampoo 250 ml"));
		late.setQuantity(BigDecimal.ONE);
		late.setUnitPrice(16.81);
		late.setUnitPriceIncludingVat(20.0);
		late.setLineTotal(16.81);
		late.setLineTotalIncludingVat(20.0);
		ReturnLine early = new ReturnLine();
		early.setId(IDS[5]);
		early.setItem(item(IDS[8], "ITM-100", "Soap"));
		early.setQuantity(new BigDecimal("2.000")); // read from the DECIMAL(18,3) column
		early.setUnitPrice(8.40);
		early.setUnitPriceIncludingVat(10.0);
		early.setLineTotal(16.80);
		early.setLineTotalIncludingVat(20.0);
		early.setNotes("box open");

		ReturnCopyDTO copy = SalesCopyMapper.returnCopy(header, Arrays.asList(late, early));

		assertEquals("RET-0005", copy.getReturnNumber());
		assertEquals(SOLD, copy.getReturnDate());
		assertEquals("COMPLETED", copy.getStatus());
		assertEquals("RETURN_VOUCHER", copy.getReturnType());
		assertEquals("SHOWROOM-S-20261001-0003", copy.getOriginalSalesNumber());
		assertEquals(40.0, copy.getTotalReturnAmount());
		assertEquals(5.0, copy.getDiscountPercentage());
		assertEquals("cashier2", copy.getCashierLogin());
		assertEquals("Karim", copy.getCashierName());
		assertEquals("SES-2026-0113", copy.getSessionNumber());
		assertEquals("BON-0009", copy.getVoucherNumber());
		assertEquals(40.0, copy.getVoucherAmount());
		assertEquals(LocalDate.of(2027, 1, 1), copy.getVoucherExpiryDate());
		assertEquals("damaged", copy.getNotes());
		assertEquals(2, copy.getLines().size());
		assertEquals(1, copy.getLines().get(0).getLineNo());
		assertEquals("ITM-100", copy.getLines().get(0).getItemCode());
		assertEquals("Soap", copy.getLines().get(0).getItemName());
		assertEquals(new BigDecimal("2"), copy.getLines().get(0).getQuantity()); // 2.2.2: 2.000 travels as 2
		assertEquals(8.40, copy.getLines().get(0).getUnitPrice());
		assertEquals(10.0, copy.getLines().get(0).getUnitPriceIncludingVat());
		assertEquals(16.80, copy.getLines().get(0).getLineTotal());
		assertEquals(20.0, copy.getLines().get(0).getLineTotalIncludingVat());
		assertEquals("box open", copy.getLines().get(0).getNotes());
		assertEquals("ITM-200", copy.getLines().get(1).getItemCode());
		assertNoDatabaseId(copy, mapper);
		assertFalse(mapper.valueToTree(copy).toString().contains("15.0"), "voucher use is not in the copy");

		header.setReturnVoucher(null);
		header.setReturnType(ReturnType.SIMPLE_RETURN);
		ReturnCopyDTO simple = SalesCopyMapper.returnCopy(header, null);
		assertEquals("SIMPLE_RETURN", simple.getReturnType());
		assertNull(simple.getVoucherNumber());
		assertTrue(simple.getLines().isEmpty());
	}

	// --- Session ---

	@Test
	@DisplayName("Session closing: cashier and verifier by login and name, amounts, cash count lines with payment method code")
	void session() {
		CashierSession session = session(IDS[0], "SES-2026-0112");
		session.setStatus(SessionStatus.TERMINATED);
		session.setCashier(user(IDS[1], "cashier1", "Amira Cashier"));
		session.setOpenedAt(SOLD.minusHours(8));
		session.setClosedAt(SOLD);
		session.setOpeningCash(100.0);
		session.setRealCash(870.5);
		session.setPosUserClosureCash(870.0);
		session.setResponsibleClosureCash(870.5);
		session.setVerifiedBy(user(IDS[2], "manager", "Leila Manager"));
		session.setVerifiedAt(SOLD.plusMinutes(30));
		session.setVerificationNotes("0.5 found");
		SessionCashCount cheque = new SessionCashCount();
		cheque.setId(IDS[4]);
		cheque.setCounterType(CounterType.RESPONSIBLE);
		cheque.setPaymentMethod(method(IDS[5], "CHQ", "Chèque"));
		cheque.setDenominationValue(50.0);
		cheque.setQuantity(1);
		cheque.setLineTotal(50.0);
		cheque.setReferenceNumber("CH-778899");
		SessionCashCount cash = new SessionCashCount();
		cash.setId(IDS[3]);
		cash.setCounterType(CounterType.POS_USER);
		cash.setDenominationValue(20.0);
		cash.setQuantity(41);
		cash.setLineTotal(820.0);

		SessionCopyDTO copy = SalesCopyMapper.session(session, Arrays.asList(cheque, cash));

		assertEquals("SES-2026-0112", copy.getSessionNumber());
		assertEquals("TERMINATED", copy.getStatus());
		assertEquals("cashier1", copy.getCashierLogin());
		assertEquals("Amira Cashier", copy.getCashierName());
		assertEquals(SOLD.minusHours(8), copy.getOpenedAt());
		assertEquals(SOLD, copy.getClosedAt());
		assertEquals(100.0, copy.getOpeningCash());
		assertEquals(870.5, copy.getRealCash());
		assertEquals(870.0, copy.getPosUserClosureCash());
		assertEquals(870.5, copy.getResponsibleClosureCash());
		assertEquals("manager", copy.getVerifiedByLogin());
		assertEquals("Leila Manager", copy.getVerifiedByName());
		assertEquals(SOLD.plusMinutes(30), copy.getVerifiedAt());
		assertEquals("0.5 found", copy.getVerificationNotes());
		assertEquals(2, copy.getCounts().size());
		SessionCountCopyDTO count1 = copy.getCounts().get(0);
		assertEquals(1, count1.getLineNo());
		assertEquals("POS_USER", count1.getCounterType());
		assertNull(count1.getPaymentMethodCode(), "cash has no payment method");
		assertEquals(20.0, count1.getDenominationValue());
		assertEquals(41, count1.getQuantity());
		assertEquals(820.0, count1.getLineTotal());
		SessionCountCopyDTO count2 = copy.getCounts().get(1);
		assertEquals("RESPONSIBLE", count2.getCounterType());
		assertEquals("CHQ", count2.getPaymentMethodCode());
		assertEquals("Chèque", count2.getPaymentMethodName());
		assertEquals("CH-778899", count2.getReferenceNumber());
		assertNoDatabaseId(copy, mapper);

		CashierSession closed = session(IDS[6], "SES-2026-0114");
		closed.setStatus(SessionStatus.CLOSED);
		SessionCopyDTO closedCopy = SalesCopyMapper.session(closed, null);
		assertEquals("CLOSED", closedCopy.getStatus());
		assertNull(closedCopy.getVerifiedByLogin());
		assertTrue(closedCopy.getCounts().isEmpty());
		assertTrue(closedCopy.getScannedTickets().isEmpty(), "sent empty: no scanned-tickets method in the session");
	}

	@Test
	@DisplayName("3.2.0: per scanned-tickets method, the expected tickets, face and net; a method declared without ticket: zeros")
	void sessionScannedTickets() throws Exception {
		PaymentMethod meal = method(IDS[5], "TR", "Ticket Restaurant");
		meal.setBehaviour(PaymentMethodBehaviour.SCANNED_TICKETS);
		PaymentMethod gift = method(IDS[7], "CC", "Chèque cadeau");
		gift.setBehaviour(PaymentMethodBehaviour.SCANNED_TICKETS);
		List<ScannedTicketPayment> tickets = Arrays.asList(scannedTicket(meal, "10.000", "9.000", "9.000"),
				scannedTicket(meal, "5.000", "4.500", "4.000"));
		SessionCashCount mealCount = new SessionCashCount();
		mealCount.setId(IDS[3]);
		mealCount.setCounterType(CounterType.POS_USER);
		mealCount.setPaymentMethod(meal);
		mealCount.setQuantity(2);
		mealCount.setLineTotal(15.0);
		SessionCashCount giftCount = new SessionCashCount();
		giftCount.setId(IDS[4]);
		giftCount.setCounterType(CounterType.POS_USER);
		giftCount.setPaymentMethod(gift);
		giftCount.setQuantity(1);
		giftCount.setLineTotal(20.0);

		SessionCopyDTO copy = SalesCopyMapper.session(session(IDS[0], "SES-2026-0115"),
				Arrays.asList(mealCount, giftCount), ScannedTicketsSummary.byMethodCode(tickets));

		assertEquals(2, copy.getScannedTickets().size());
		SessionScannedCopyDTO mealEntry = copy.getScannedTickets().get(0);
		assertEquals("TR", mealEntry.getPaymentMethodCode());
		assertEquals(2, mealEntry.getTicketCount());
		assertEquals(15.0, mealEntry.getFaceTotal(), 0.0);
		assertEquals(13.0, mealEntry.getNetTotal(), 0.0, "the parts applied: 9.000 + 4.000");
		SessionScannedCopyDTO giftEntry = copy.getScannedTickets().get(1);
		assertEquals("CC", giftEntry.getPaymentMethodCode());
		assertEquals(0, giftEntry.getTicketCount());
		assertEquals(0.0, giftEntry.getFaceTotal(), 0.0);
		assertEquals(0.0, giftEntry.getNetTotal(), 0.0);
		assertNoDatabaseId(copy, mapper);

		// An older store sends no field: read as null (unknown), not as an empty list (none)
		String old = mapper.writeValueAsString(copy).replaceAll(",\"scannedTickets\":\\[[^\\]]*\\]", "");
		assertFalse(old.contains("scannedTickets"), old);
		assertNull(mapper.readValue(old, SessionCopyDTO.class).getScannedTickets());
	}

	@Test
	@DisplayName("3.2.0, step 5: the session copy carries its cash movements in and out (zeros without any); the 3-argument"
			+ " copy and an older store send no field (read as null)")
	void sessionCashMovements() throws Exception {
		java.util.List<com.digithink.zsretail.store.cashmovement.model.CashMovement> movements = new java.util.ArrayList<>();
		for (Object[] m : new Object[][] { { "APPORT", 20.0 }, { "PRELEVEMENT", 50.0 }, { "DEPENSE", 4.5 } }) {
			com.digithink.zsretail.store.cashmovement.model.CashMovement movement =
					new com.digithink.zsretail.store.cashmovement.model.CashMovement();
			movement.setType(com.digithink.zsretail.store.cashmovement.model.CashMovementType.valueOf((String) m[0]));
			movement.setAmount((Double) m[1]);
			movements.add(movement);
		}
		SessionCopyDTO copy = SalesCopyMapper.session(session(IDS[0], "SES-2026-0116"), null, Collections.emptyMap(),
				com.digithink.zsretail.store.cashmovement.service.CashMovementTotals.of(movements));
		assertEquals(20.0, copy.getCashMovements().getInTotal(), 0.0);
		assertEquals(54.5, copy.getCashMovements().getOutTotal(), 0.0);
		SessionCopyDTO none = SalesCopyMapper.session(session(IDS[0], "SES-2026-0117"), null, Collections.emptyMap(),
				com.digithink.zsretail.store.cashmovement.service.CashMovementTotals.of(Collections.emptyList()));
		assertEquals(0.0, none.getCashMovements().getInTotal(), 0.0, "zeros, not null: a 3.2.0 store");
		assertNull(SalesCopyMapper.session(session(IDS[0], "SES-2026-0118"), null, Collections.emptyMap()).getCashMovements());
		String old = mapper.writeValueAsString(copy).replaceAll(",\"cashMovements\":\\{[^}]*\\}", "");
		assertFalse(old.contains("cashMovements"), old);
		assertNull(mapper.readValue(old, SessionCopyDTO.class).getCashMovements());
	}

	private static ScannedTicketPayment scannedTicket(PaymentMethod method, String face, String counted, String applied) {
		Payment payment = new Payment();
		payment.setPaymentMethod(method);
		ScannedTicketPayment ticket = new ScannedTicketPayment();
		ticket.setPayment(payment);
		ticket.setIssuerName("Edenred");
		ticket.setFaceValue(new BigDecimal(face));
		ticket.setCountedValue(new BigDecimal(counted));
		ticket.setAppliedAmount(new BigDecimal(applied));
		ticket.setExcessAmount(new BigDecimal(counted).subtract(new BigDecimal(applied)));
		return ticket;
	}

	// --- JSON ---

	@Test
	@DisplayName("JSON: dates as ISO strings, read back equal; a store code or unknown field in the body is ignored")
	void json() throws Exception {
		TicketCopyDTO copy = SalesCopyMapper.ticket(fullTicket(),
				Arrays.asList(line(IDS[6], item(IDS[9], "ITM-100", "Soap"), 2, null, null)), null);
		String json = mapper.writeValueAsString(copy);
		assertTrue(json.contains("\"salesDate\":\"2026-10-03T10:15:30\""), json);

		assertEquals(copy, mapper.readValue(json, TicketCopyDTO.class));
		String withStore = json.replaceFirst("\\{", "{\"storeCode\":\"OTHER\",\"id\":5,");
		assertEquals(copy, new ObjectMapper().findAndRegisterModules().readValue(withStore, TicketCopyDTO.class),
				"ignored even by a strict mapper");
	}

	// --- 2.2.1: decimal quantities ---

	/** The full ticket of {@link #ticket()} with whole quantities, read from DECIMAL(18,3) columns (2.000, 1.000). */
	private TicketCopyDTO wholeTicketFromDecimalColumns() {
		SalesLine second = line(IDS[7], item(IDS[8], "ITM-200", "Shampoo 250 ml"), 1, null, null);
		SalesLine first = line(IDS[6], item(IDS[9], "ITM-100", "Soap"), 2, "PROMOTION",
				promotion(IDS[10], "PROMO-SOAP", "Soap -10%"));
		second.setQuantity(new BigDecimal("1.000"));
		first.setQuantity(new BigDecimal("2.000"));
		Payment cash = new Payment();
		cash.setId(IDS[11]);
		cash.setPaymentMethod(method(IDS[12], "ESP", "Espèces"));
		cash.setTotalAmount(120.0);
		cash.setPaymentDate(SOLD.plusMinutes(2));
		return SalesCopyMapper.ticket(fullTicket(), Arrays.asList(second, first), Arrays.asList(cash));
	}

	/** JSON of the whole-quantity ticket as 2.2.0 sends it (sorted properties, as the copy hash reads it). */
	private static final String WHOLE_TICKET_JSON_220 = "{\"cashierLogin\":\"cashier1\",\"cashierName\":\"Amira Cashier\",\"changeAmount\":20.0,\"completedDate\":\"2026-10-03T10:17:30\",\"customerCode\":\"C00042\",\"customerName\":\"Société Ben Ali\",\"discountAmount\":10.0,\"discountPercentage\":9.09,\"discountSource\":\"PROMOTION\",\"invoiceNumber\":\"FAC-0003\",\"invoiced\":true,\"lines\":[{\"discountAmount\":2.0,\"discountPercentage\":10.0,\"discountSource\":\"PROMOTION\",\"itemCode\":\"ITM-100\",\"itemName\":\"Soap\",\"lineNo\":1,\"lineTotal\":33.62,\"lineTotalIncludingVat\":40.0,\"promotionCode\":\"PROMO-SOAP\",\"quantity\":2,\"unitPrice\":16.81,\"unitPriceIncludingVat\":20.0,\"vatAmount\":6.38,\"vatPercent\":19},{\"discountAmount\":null,\"discountPercentage\":null,\"discountSource\":null,\"itemCode\":\"ITM-200\",\"itemName\":\"Shampoo 250 ml\",\"lineNo\":2,\"lineTotal\":16.81,\"lineTotalIncludingVat\":20.0,\"promotionCode\":null,\"quantity\":1,\"unitPrice\":16.81,\"unitPriceIncludingVat\":20.0,\"vatAmount\":3.19,\"vatPercent\":19}],\"loyaltyCardNumber\":\"LYL-000017\",\"loyaltyDeductionAmount\":5.0,\"loyaltyMemberName\":\"Sami Trabelsi\",\"loyaltyPointsEarned\":10,\"loyaltyPointsRedeemed\":50,\"notes\":\"Split from T-1\",\"paidAmount\":120.0,\"payments\":[{\"amount\":120.0,\"dueDate\":null,\"paymentDate\":\"2026-10-03T10:17:30\",\"paymentMethodCode\":\"ESP\",\"paymentMethodName\":\"Espèces\",\"titleNumber\":null}],\"promotionCode\":\"PROMO-CART-10\",\"promotionName\":\"Cart 10 TND off\",\"salesDate\":\"2026-10-03T10:15:30\",\"salesNumber\":\"SHOWROOM-S-20261003-0007\",\"sessionNumber\":\"SES-2026-0112\",\"status\":\"COMPLETED\",\"subtotal\":84.03,\"tableNumber\":4,\"taxAmount\":15.97,\"totalAmount\":100.0}";

	/** The copy hash of that ticket in 2.2.0 (SalesPushService.hash). */
	private static final String WHOLE_TICKET_HASH_220 = "de22aa270c20adfdb8ad74ffd992589da4f1ecd997a0dcee1452ffbc104aaa93";

	/** 3.13.0 adds the name of each line's promotion to the copy: without it, the copy of before. */
	private static TicketCopyDTO withoutPromotionNames(TicketCopyDTO copy) {
		copy.getLines().forEach(line -> line.setPromotionName(null));
		return copy;
	}

	@Test
	@DisplayName("2.2.1: a ticket with whole quantities only gives the JSON and the copy hash of 2.2.0 (2, never 2.000)")
	void wholeQuantitiesAsIn220() throws Exception {
		TicketCopyDTO copy = withoutPromotionNames(wholeTicketFromDecimalColumns());
		String sorted = mapper.copy().configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
				.writeValueAsString(copy);
		assertEquals(WHOLE_TICKET_JSON_220, sorted);
		assertEquals(WHOLE_TICKET_HASH_220, SalesPushService.hash(copy));
	}

	// --- 3.6.0, conventions step 6, U1: a return without a convention as before ---

	/** A return of a ticket without a card, its lines linked to their sales lines (as the store reads them). */
	private ReturnCopyDTO returnWithoutConvention() {
		SalesHeader original = new SalesHeader();
		original.setId(IDS[0]);
		original.setSalesNumber("SHOWROOM-S-20261001-0003");
		original.setCompletedDate(SOLD.minusDays(2));
		ReturnHeader header = new ReturnHeader();
		header.setId(IDS[1]);
		header.setReturnNumber("RET-0006");
		header.setReturnDate(SOLD);
		header.setStatus(TransactionStatus.COMPLETED);
		header.setReturnType(ReturnType.SIMPLE_RETURN);
		header.setOriginalSalesHeader(original);
		header.setTotalReturnAmount(20.0);
		header.setDiscountPercentage(0.0);
		header.setCreatedByUser(user(IDS[2], "cashier2", "Karim"));
		header.setCashierSession(session(IDS[3], "SES-2026-0113"));
		SalesLine sold = line(IDS[5], item(IDS[8], "ITM-100", "Soap"), 2, null, null);
		ReturnLine back = new ReturnLine();
		back.setId(IDS[6]);
		back.setOriginalSalesLine(sold);
		back.setItem(sold.getItem());
		back.setQuantity(new BigDecimal("1.000"));
		back.setUnitPrice(16.81);
		back.setUnitPriceIncludingVat(20.0);
		back.setLineTotal(16.81);
		back.setLineTotalIncludingVat(20.0);
		return SalesCopyMapper.returnCopy(header, Arrays.asList(back));
	}

	/** Its JSON as 3.5.0 sends it (sorted properties, as the copy hash reads it), taken before U1 changed the copies. */
	private static final String RETURN_JSON_350 = "{\"cashierLogin\":\"cashier2\",\"cashierName\":\"Karim\",\"discountPercentage\":0.0,\"lines\":[{\"itemCode\":\"ITM-100\",\"itemName\":\"Soap\",\"lineNo\":1,\"lineTotal\":16.81,\"lineTotalIncludingVat\":20.0,\"notes\":null,\"quantity\":1,\"unitPrice\":16.81,\"unitPriceIncludingVat\":20.0}],\"notes\":null,\"originalSalesNumber\":\"SHOWROOM-S-20261001-0003\",\"returnDate\":\"2026-10-03T10:15:30\",\"returnNumber\":\"RET-0006\",\"returnType\":\"SIMPLE_RETURN\",\"sessionNumber\":\"SES-2026-0113\",\"status\":\"COMPLETED\",\"totalReturnAmount\":20.0,\"voucherAmount\":null,\"voucherExpiryDate\":null,\"voucherNumber\":null}";

	private static final String RETURN_HASH_350 = "62cdfd87f731273a138b4597458330fc377227dbc3fba2899848e19a743d0246";

	private String sorted(Object copy) throws Exception {
		return mapper.copy().configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
				.writeValueAsString(copy);
	}

	@Test
	@DisplayName("U1: a return without a convention gives the JSON and the copy hash of before (3.5.0), also through the"
			+ " U1 signature without card names; a ticket without one keeps 2.2.0's (wholeQuantitiesAsIn220)")
	void withoutConventionAsBefore() throws Exception {
		ReturnCopyDTO copy = returnWithoutConvention();
		assertEquals(RETURN_JSON_350, sorted(copy));
		assertEquals(RETURN_HASH_350, SalesPushService.hash(copy));
		TicketCopyDTO ticket = withoutPromotionNames(wholeTicketFromDecimalColumns());
		assertEquals(WHOLE_TICKET_HASH_220, SalesPushService.hash(ticket));
		assertFalse(sorted(ticket).contains("convention"), "no convention key without a card");
	}

	@Test
	@DisplayName("Exchange 2e: a ticket that earned points carries its earn base and its lines that earned none (false"
			+ " only); a line that earned, and a ticket without an earn base, carry no such key")
	void loyaltyEarnBaseAndLines() throws Exception {
		SalesHeader header = fullTicket();
		header.setLoyaltyEarnBase(87.5);
		SalesLine earned = line(IDS[6], item(IDS[9], "ITM-100", "Soap"), 2, null, null);
		earned.setLoyaltyEligible(true);
		SalesLine promoted = line(IDS[7], item(IDS[8], "ITM-200", "Shampoo 250 ml"), 1, "PROMOTION",
				promotion(IDS[10], "PROMO-SOAP", "Soap -10%"));
		promoted.setLoyaltyEligible(false);
		TicketCopyDTO copy = SalesCopyMapper.ticket(header, Arrays.asList(earned, promoted), null);
		assertEquals(87.5, copy.getLoyaltyEarnBase());
		TicketLineCopyDTO first = copy.getLines().stream().filter(l -> "ITM-100".equals(l.getItemCode())).findFirst().get();
		TicketLineCopyDTO second = copy.getLines().stream().filter(l -> "ITM-200".equals(l.getItemCode())).findFirst().get();
		assertEquals(null, first.getLoyaltyEligible());
		assertEquals(Boolean.FALSE, second.getLoyaltyEligible());
		String json = sorted(copy);
		assertTrue(json.contains("\"loyaltyEarnBase\":87.5") && json.contains("\"loyaltyEligible\":false"), json);

		String before = sorted(wholeTicketFromDecimalColumns());
		assertFalse(before.contains("loyaltyEarnBase") || before.contains("loyaltyEligible"), before);
	}

	/** The card's names as the document source reads them. */
	private static final SalesCopyMapper.CardNames CARD = new SalesCopyMapper.CardNames("ZEN-SANTE", "ZEN-SANTE-00011");

	/** A ticket with a card: two lines priced by the reserved promotion, one public, the fiscal stamp. */
	private SalesHeader cardTicket(List<SalesLine> lines) {
		SalesHeader header = fullTicket();
		header.setConventionId(IDS[13]);
		header.setConventionCardId(IDS[14]);
		header.setConventionUse(Boolean.TRUE);
		Item soap = item(IDS[9], "ITM-100", "Soap");
		Item shampoo = item(IDS[8], "ITM-200", "Shampoo 250 ml");
		SalesLine first = line(IDS[6], soap, 2, "PROMOTION", promotion(IDS[10], "SANTE-20", "Santé -20%"));
		first.setConventionId(IDS[13]);
		first.setConventionAmount(32.0);
		SalesLine second = line(IDS[7], shampoo, 1, "PROMOTION", promotion(IDS[10], "SANTE-20", "Santé -20%"));
		second.setConventionId(IDS[13]);
		second.setConventionAmount(16.0005);
		SalesLine publicLine = line(IDS[11], item(IDS[12], "ITM-300", "Brush"), 1, null, null);
		lines.addAll(Arrays.asList(first, second, publicLine));
		return header;
	}

	@Test
	@DisplayName("U1: a ticket with a card carries its convention code and card number (never an id), its use, the sum of"
			+ " its lines' amounts (unrounded); each counted line its amount, a public line none")
	void ticketWithCard() throws Exception {
		List<SalesLine> lines = new ArrayList<>();
		SalesHeader header = cardTicket(lines);

		TicketCopyDTO copy = SalesCopyMapper.ticket(header, lines, null, CARD);

		assertEquals("ZEN-SANTE", copy.getConventionCode());
		assertEquals("ZEN-SANTE-00011", copy.getConventionCardNumber());
		assertEquals(Boolean.TRUE, copy.getConventionUse());
		assertEquals(48.0005, copy.getConventionAmount(), 1e-9, "32 + 16.0005, unrounded: a count rounds once");
		assertEquals(32.0, copy.getLines().get(0).getConventionAmount());
		assertEquals(16.0005, copy.getLines().get(1).getConventionAmount());
		assertNull(copy.getLines().get(2).getConventionAmount(), "a public line does not count");
		assertNoDatabaseId(copy, mapper);
		String json = mapper.writeValueAsString(copy);
		assertFalse(json.substring(json.indexOf("\"lines\"")).contains("\"conventionAmount\":null"), json);
		assertEquals(copy, mapper.readValue(json, TicketCopyDTO.class), "read back equal");

		header.setConventionUse(Boolean.FALSE); // a full return gave the use back: the ticket sent again says so
		assertEquals(Boolean.FALSE, SalesCopyMapper.ticket(header, lines, null, CARD).getConventionUse());
	}

	@Test
	@DisplayName("U1: a card without a benefit (no counted line): the card's names, no use and no amount in the JSON")
	void cardWithoutBenefit() throws Exception {
		SalesHeader header = fullTicket();
		header.setConventionId(IDS[13]);
		header.setConventionCardId(IDS[14]);
		List<SalesLine> lines = Arrays.asList(line(IDS[6], item(IDS[9], "ITM-100", "Soap"), 1, null, null));

		TicketCopyDTO copy = SalesCopyMapper.ticket(header, lines, null, CARD);

		assertEquals("ZEN-SANTE-00011", copy.getConventionCardNumber());
		assertNull(copy.getConventionUse());
		assertNull(copy.getConventionAmount());
		String json = mapper.writeValueAsString(copy);
		assertFalse(json.contains("conventionUse") || json.contains("conventionAmount"), json);
		assertFalse(json.contains("conventionPublicAmount") || json.contains("conventionPaidAmount"), "B2: no figure");
	}

	@Test
	@DisplayName("B2: the Relevé's figures given with the card travel as numbers (to the millime); the names alone (U1's"
			+ " CardNames) add no key: the card copies of before B2 keep their JSON")
	void figuresWithTheCard() throws Exception {
		List<SalesLine> lines = new ArrayList<>();
		SalesHeader header = cardTicket(lines);
		String before = sorted(SalesCopyMapper.ticket(header, lines, null, CARD));
		assertFalse(before.contains("conventionPublicAmount") || before.contains("conventionPaidAmount"), before);

		TicketCopyDTO copy = SalesCopyMapper.ticket(header, lines, null,
				CARD.withFigures(new BigDecimal("60.000"), new BigDecimal("48.001")));
		assertEquals(60.0, copy.getConventionPublicAmount());
		assertEquals(48.001, copy.getConventionPaidAmount());
		String json = mapper.writeValueAsString(copy);
		assertTrue(json.contains("\"conventionPublicAmount\":60.0") && json.contains("\"conventionPaidAmount\":48.001"),
				json);
		assertEquals(before, sorted(copy).replace(",\"conventionPaidAmount\":48.001", "")
				.replace(",\"conventionPublicAmount\":60.0", ""), "the rest unchanged");
		ReturnCopyDTO back = cardReturn("1", true);
		assertNull(back.getConventionPublicAmount(), "the names alone: no figure");
	}

	/** A return of the card ticket: {@code soap} of its 2 soaps, its shampoo, its public brush. */
	private ReturnCopyDTO cardReturn(String soap, boolean withCard) {
		List<SalesLine> sold = new ArrayList<>();
		SalesHeader original = cardTicket(sold);
		ReturnHeader header = new ReturnHeader();
		header.setId(IDS[15]);
		header.setReturnNumber("RET-0007");
		header.setReturnDate(SOLD.plusMonths(1));
		header.setStatus(TransactionStatus.COMPLETED);
		header.setReturnType(ReturnType.SIMPLE_RETURN);
		header.setOriginalSalesHeader(original);
		List<ReturnLine> lines = new ArrayList<>();
		long id = 987100;
		for (SalesLine line : sold) {
			ReturnLine back = new ReturnLine();
			back.setId(id++);
			back.setOriginalSalesLine(line);
			back.setItem(line.getItem());
			back.setQuantity("ITM-100".equals(line.getItem().getItemCode()) ? new BigDecimal(soap) : line.getQuantity());
			lines.add(back);
		}
		return SalesCopyMapper.returnCopy(header, lines, withCard ? CARD : null);
	}

	@Test
	@DisplayName("U1: a return of a card ticket: the card's names, the original ticket's completed date, each line the"
			+ " share of its original line's amount (unrounded), the header their sum; a public line gives nothing back")
	void returnWithCard() throws Exception {
		ReturnCopyDTO whole = cardReturn("2", true);
		assertEquals("ZEN-SANTE", whole.getConventionCode());
		assertEquals("ZEN-SANTE-00011", whole.getConventionCardNumber());
		assertEquals(SOLD.plusMinutes(2), whole.getOriginalCompletedDate(), "the month the amount goes back to");
		assertEquals(32.0, whole.getLines().get(0).getConventionAmount(), 0.0, "the whole amount: no division");
		assertEquals(16.0005, whole.getLines().get(1).getConventionAmount(), 0.0);
		assertNull(whole.getLines().get(2).getConventionAmount());
		assertEquals(48.0005, whole.getConventionAmount(), 1e-9, "unrounded");

		ReturnCopyDTO partial = cardReturn("1", true);
		assertEquals(16.0, partial.getLines().get(0).getConventionAmount(), 0.0, "32 x 1 / 2");
		ReturnCopyDTO third = cardReturn("0.3", true);
		assertEquals(32.0 * 0.3 / 2.0, third.getLines().get(0).getConventionAmount(), 0.0, "unrounded share");
		assertNoDatabaseId(partial, mapper);
		String json = mapper.writeValueAsString(partial);
		assertTrue(json.contains("\"originalCompletedDate\":\"2026-10-03T10:17:30\""), json);
		assertEquals(partial, mapper.readValue(json, ReturnCopyDTO.class));

		ReturnCopyDTO noCard = cardReturn("2", false);
		assertFalse(sorted(noCard).contains("convention") || sorted(noCard).contains("originalCompletedDate"),
				"without the card's names nothing is added");
	}

	@Test
	@DisplayName("U1: a return of a card ticket with no counted line returned: the card's names, no amount")
	void returnOfPublicLinesOnly() {
		List<SalesLine> sold = new ArrayList<>();
		SalesHeader original = cardTicket(sold);
		ReturnHeader header = new ReturnHeader();
		header.setReturnNumber("RET-0008");
		header.setOriginalSalesHeader(original);
		ReturnLine brush = new ReturnLine();
		brush.setOriginalSalesLine(sold.get(2));
		brush.setItem(sold.get(2).getItem());
		brush.setQuantity(BigDecimal.ONE);

		ReturnCopyDTO copy = SalesCopyMapper.returnCopy(header, Arrays.asList(brush), CARD);

		assertEquals("ZEN-SANTE-00011", copy.getConventionCardNumber());
		assertNull(copy.getConventionAmount());
		assertNull(copy.getLines().get(0).getConventionAmount());
	}

	@Test
	@DisplayName("U1, an older head office: the copies with their new fields are read by a strict mapper all the same"
			+ " (@JsonIgnoreProperties(ignoreUnknown = true), on these classes since 2.2)")
	void olderHeadOffice() throws Exception {
		List<SalesLine> lines = new ArrayList<>();
		String json = mapper.writeValueAsString(SalesCopyMapper.ticket(cardTicket(lines), lines, null, CARD))
				.replace("\"conventionCode\"", "\"aFieldOfALaterVersion\"");
		ObjectMapper strict = new ObjectMapper().findAndRegisterModules()
				.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
		TicketCopyDTO read = strict.readValue(json, TicketCopyDTO.class);
		assertEquals("SHOWROOM-S-20261003-0007", read.getSalesNumber());
		assertNull(read.getConventionCode(), "an unknown field is ignored, not refused");
		String returnJson = mapper.writeValueAsString(cardReturn("1", true)).replace("\"originalCompletedDate\"",
				"\"anotherLaterField\"");
		assertEquals("RET-0007", strict.readValue(returnJson, ReturnCopyDTO.class).getReturnNumber());
	}

	// --- 3.11.0 (ZEN): the extra percentage of a line's promotion ---

	@Test
	@DisplayName("3.11.0: a line's extra percentage and amount in the copy, only when set; without them the JSON and the hash"
			+ " of before, whatever the promotion's extra is today")
	void promotionExtra() throws Exception {
		Promotion soap = promotion(IDS[7], "PROMO-SOAP", "Soap");
		SalesLine with = line(IDS[5], item(IDS[8], "ITM-100", "Soap"), 1, "PROMOTION", soap);
		SalesLine none = line(IDS[6], item(IDS[9], "ITM-200", "Shampoo"), 1, "PROMOTION", soap);
		String hash = SalesPushService.hash(SalesCopyMapper.ticket(fullTicket(), Arrays.asList(with, none), null));
		String before = sorted(SalesCopyMapper.ticket(fullTicket(), Arrays.asList(with, none), null));
		assertFalse(before.toLowerCase().contains("extra"), before);
		soap.setExtraDiscountPercentage(20.0);
		soap.setExtraStartDate(java.time.LocalDate.of(2026, 10, 1));
		assertEquals(hash, SalesPushService.hash(SalesCopyMapper.ticket(fullTicket(), Arrays.asList(with, none), null)));

		with.setPromotionExtraPercentage(20.0);
		with.setPromotionExtraAmount(10.0);
		TicketCopyDTO copy = SalesCopyMapper.ticket(fullTicket(), Arrays.asList(with, none), null);
		assertEquals(20.0, copy.getLines().get(0).getPromotionExtraPercentage());
		String json = sorted(copy);
		assertTrue(json.contains("\"promotionExtraAmount\":10.0,\"promotionExtraPercentage\":20.0"), json);
		assertEquals(1, json.split("\"promotionExtraAmount\"", -1).length - 1, json);
	}

	@Test
	@DisplayName("3.13.0: the name of a line's promotion beside its code; a line without a promotion writes no key")
	void promotionName() throws Exception {
		SalesLine with = line(IDS[5], item(IDS[8], "ITM-100", "Soap"), 1, "PROMOTION", promotion(IDS[7], "PROMO-SOAP", "Savons -50 %"));
		SalesLine none = line(IDS[6], item(IDS[9], "ITM-200", "Shampoo"), 1, null, null);
		TicketCopyDTO copy = SalesCopyMapper.ticket(fullTicket(), Arrays.asList(with, none), null);
		assertEquals("PROMO-SOAP", copy.getLines().get(0).getPromotionCode());
		assertEquals("Savons -50 %", copy.getLines().get(0).getPromotionName());
		assertFalse(mapper.writeValueAsString(copy.getLines().get(1)).contains("promotionName"));
	}

	// --- 3.7.0, sellers B6 (decision 8): the seller's code and name in the copies ---

	@Test
	@DisplayName("B6: a line's seller code and name in the ticket copy, a return line its sold line's; a line without a"
			+ " seller writes no seller key (the copies and hashes of before: withoutConventionAsBefore)")
	void sellers() throws Exception {
		SalesLine sami = line(IDS[5], item(IDS[8], "ITM-100", "Soap"), 2, null, null);
		sami.setSellerId(3L);
		sami.setSellerCode("S01");
		sami.setSellerName("Sami Ben Ali");
		SalesLine none = line(IDS[6], item(IDS[9], "ITM-200", "Shampoo"), 1, null, null);
		TicketCopyDTO ticket = SalesCopyMapper.ticket(fullTicket(), Arrays.asList(sami, none), null);
		assertEquals("S01", ticket.getLines().get(0).getSellerCode());
		assertEquals("Sami Ben Ali", ticket.getLines().get(0).getSellerName());
		assertNull(ticket.getLines().get(1).getSellerCode());
		String json = sorted(ticket);
		assertTrue(json.contains("\"sellerCode\":\"S01\",\"sellerName\":\"Sami Ben Ali\""), json);
		assertEquals(1, json.split("\"sellerCode\"", -1).length - 1, "only the line with a seller: " + json);

		ReturnHeader header = new ReturnHeader();
		header.setId(IDS[1]);
		header.setReturnNumber("RET-0008");
		header.setReturnDate(SOLD);
		header.setStatus(TransactionStatus.COMPLETED);
		header.setReturnType(ReturnType.SIMPLE_RETURN);
		ReturnLine back = new ReturnLine();
		back.setId(IDS[7]);
		back.setOriginalSalesLine(sami);
		back.setItem(sami.getItem());
		back.setQuantity(BigDecimal.ONE);
		ReturnLine plain = new ReturnLine();
		plain.setId(IDS[7] + 1);
		plain.setOriginalSalesLine(none);
		plain.setItem(none.getItem());
		plain.setQuantity(BigDecimal.ONE);
		ReturnCopyDTO returned = SalesCopyMapper.returnCopy(header, Arrays.asList(back, plain));
		assertEquals("S01", returned.getLines().get(0).getSellerCode());
		assertEquals("Sami Ben Ali", returned.getLines().get(0).getSellerName());
		assertNull(returned.getLines().get(1).getSellerName());
		assertFalse(mapper.writeValueAsString(returned.getLines().get(1)).contains("seller"));
	}

	@Test
	@DisplayName("3.7.0, exchange 2c: a return of another store's ticket: its number, its store and each line's number"
			+ " from the snapshot, no seller; a return of this store's ticket carries no store")
	void foreignReturnCopy() {
		ReturnHeader foreign = new ReturnHeader();
		foreign.setReturnNumber("RET-202612-000009");
		foreign.setOriginalStoreCode("S02");
		foreign.setOriginalSalesNumber("S02-T-1");
		Item item = new Item();
		item.setItemCode("A");
		ReturnLine line = new ReturnLine();
		line.setItem(item);
		line.setQuantity(BigDecimal.ONE);
		line.setOriginalLineNo(3);
		ReturnCopyDTO copy = SalesCopyMapper.returnCopy(foreign, Arrays.asList(line), null);
		assertEquals("S02-T-1", copy.getOriginalSalesNumber());
		assertEquals("S02", copy.getOriginalStoreCode());
		assertEquals(Integer.valueOf(3), copy.getLines().get(0).getOriginalLineNo());
		assertNull(copy.getLines().get(0).getSellerCode());

		SalesHeader own = new SalesHeader();
		own.setSalesNumber("T-1");
		ReturnHeader local = new ReturnHeader();
		local.setReturnNumber("RET-202612-000010");
		local.setOriginalSalesHeader(own);
		ReturnCopyDTO localCopy = SalesCopyMapper.returnCopy(local, new ArrayList<>(), null);
		assertEquals("T-1", localCopy.getOriginalSalesNumber());
		assertNull(localCopy.getOriginalStoreCode());
	}

	@Test
	@DisplayName("3.7.0, exchange 2b: with the positions (a store taking part), each return line names its line in the"
			+ " ticket's copy; without them (every other store) no originalLineNo key: the copy and its hash as before")
	void originalLinePositions() throws Exception {
		SalesLine soap = line(IDS[5], item(IDS[8], "ITM-100", "Soap"), 2, null, null);
		SalesLine shampoo = line(IDS[6], item(IDS[9], "ITM-200", "Shampoo"), 1, null, null);
		TicketCopyDTO ticket = SalesCopyMapper.ticket(fullTicket(), Arrays.asList(shampoo, soap), null);
		java.util.Map<Long, Integer> positions = SalesCopyMapper.linePositions(Arrays.asList(shampoo, soap));
		for (TicketLineCopyDTO sold : ticket.getLines()) {
			Long id = "ITM-100".equals(sold.getItemCode()) ? soap.getId() : shampoo.getId();
			assertEquals(sold.getLineNo(), positions.get(id), "the same numbering as the ticket's copy");
		}
		ReturnHeader header = new ReturnHeader();
		header.setId(IDS[1]);
		header.setReturnNumber("RET-0009");
		header.setReturnDate(SOLD);
		header.setStatus(TransactionStatus.COMPLETED);
		header.setReturnType(ReturnType.SIMPLE_RETURN);
		ReturnLine back = new ReturnLine();
		back.setId(IDS[7]);
		back.setOriginalSalesLine(shampoo);
		back.setItem(shampoo.getItem());
		back.setQuantity(BigDecimal.ONE);
		ReturnCopyDTO taking = SalesCopyMapper.returnCopy(header, Arrays.asList(back), null, positions);
		assertEquals(positions.get(shampoo.getId()), taking.getLines().get(0).getOriginalLineNo());
		assertNull(taking.getOriginalStoreCode(), "a return of the store's own ticket names no store");
		ReturnCopyDTO plain = SalesCopyMapper.returnCopy(header, Arrays.asList(back));
		assertNull(plain.getLines().get(0).getOriginalLineNo());
		String json = mapper.writeValueAsString(plain);
		assertFalse(json.contains("originalLineNo") || json.contains("originalStoreCode"), json);
	}
}
