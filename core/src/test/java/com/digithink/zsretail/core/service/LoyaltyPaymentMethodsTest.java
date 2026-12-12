package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.LoyaltyEarningTier;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyTransaction;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.6.0, loyalty rule C (docs/modules/loyalty.md, "Payment methods that give points"): the part of a ticket paid with
 * methods that do not give points earns nothing. Earn base = the goods money (total less stamp) × the share paid with
 * methods that give points, from the ticket's saved payments: (their payments − the change when cash gives points) /
 * (all payments − the change). The tier is chosen on that base; the return removes points on it. A real LoyaltyService
 * over in-memory tables, its payments read from an in-memory payment table.
 */
class LoyaltyPaymentMethodsTest {

	private InMemoryLoyalty db;
	private LoyaltyService service;
	private LoyaltyProgram program;
	private final List<Payment> payments = new ArrayList<>();

	private final PaymentMethod cash = method("ESPECES", PaymentMethodType.CLIENT_ESPECES);
	private final PaymentMethod card = method("CARTE", PaymentMethodType.CLIENT_TPE);
	private final PaymentMethod cheque = method("CHEQUE", PaymentMethodType.CLIENT_CHEQUE);
	private final PaymentMethod voucher = method("BON", PaymentMethodType.RETURN_VOUCHER);

	@BeforeEach
	void setUp() {
		db = new InMemoryLoyalty(1);
		service = db.loyaltyService(null);
		InMemoryLoyalty.inject(service, "paymentRepository", InMemoryLoyalty.proxy(PaymentRepository.class, (m, a) ->
				"findBySalesHeader".equals(m) ? payments.stream().filter(p -> p.getSalesHeader() == a[0])
						.collect(Collectors.toList()) : InMemoryLoyalty.UNHANDLED));
		program = db.program("FID", 1.0, true, null);
	}

	@Test
	@DisplayName("Default: every method gives points (null is yes): the points and the base of before, change included")
	void defaultUnchanged() {
		cash.setGivesLoyaltyPoints(null);
		SalesHeader sale = sale(101.0, 10.0); // 100 TND of goods + 1 TND stamp; 60 card + 51 cash, 10 back
		pay(sale, card, 60.0);
		pay(sale, cash, 51.0);
		assertEquals(101, earn(sale, 1.0), "flat: the total with the stamp, as before");
		assertEquals(100.0, sale.getLoyaltyEarnBase());
		assertEquals(1.0, service.pointsPaymentShare(sale));
	}

	@Test
	@DisplayName("One method that gives no points: the share paid with the others earns (60 cash on, 40 cheque off: 60%)")
	void oneNonEligibleMethod() {
		cheque.setGivesLoyaltyPoints(false);
		SalesHeader sale = sale(100.0, 0.0);
		pay(sale, cash, 60.0);
		pay(sale, cheque, 40.0);
		assertEquals(60, earn(sale, 0.0));
		assertEquals(60.0, sale.getLoyaltyEarnBase());
		LoyaltyTransaction earned = only(LoyaltyTransactionType.EARNED);
		assertEquals(60, earned.getPoints());
		assertTrue(earned.getDescription().contains("60% paid with methods giving points"), earned.getDescription());
	}

	@Test
	@DisplayName("Mixed payment with change: the change comes off cash, whichever side cash is on")
	void mixedWithChangeFromCash() {
		// 100 TND: 60 card + 50 cash, 10 given back; cash gives no points: 60 / 100
		cash.setGivesLoyaltyPoints(false);
		SalesHeader cashOff = sale(100.0, 10.0);
		pay(cashOff, card, 60.0);
		pay(cashOff, cash, 50.0);
		assertEquals(0.6, service.pointsPaymentShare(cashOff), 1e-12);
		assertEquals(60, earn(cashOff, 0.0));

		// The other way: the card gives none, cash does: (50 - 10) / 100
		cash.setGivesLoyaltyPoints(true);
		card.setGivesLoyaltyPoints(false);
		SalesHeader cardOff = sale(100.0, 10.0);
		pay(cardOff, card, 60.0);
		pay(cardOff, cash, 50.0);
		assertEquals(0.4, service.pointsPaymentShare(cardOff), 1e-12);
		assertEquals(40, earn(cardOff, 0.0));
		assertEquals(40.0, cardOff.getLoyaltyEarnBase());

		// A flat programme with a stamp: 101 TND (1 TND stamp), 60% eligible: floor(60.6) points, base 60
		cash.setGivesLoyaltyPoints(false);
		card.setGivesLoyaltyPoints(true);
		SalesHeader stamped = sale(101.0, 0.0);
		pay(stamped, card, 60.6);
		pay(stamped, cash, 40.4);
		assertEquals(60, earn(stamped, 1.0));
		assertEquals(60.0, stamped.getLoyaltyEarnBase());
	}

	@Test
	@DisplayName("Tiered programme, mixed payment: the tier chosen on the eligible amount (650 TND, half off: 325 at 1.5)")
	void tieredMixedPayment() {
		tiers();
		cheque.setGivesLoyaltyPoints(false);
		SalesHeader sale = sale(651.0, 0.0); // 650 TND of goods + 1 TND stamp
		pay(sale, card, 325.5);
		pay(sale, cheque, 325.5);
		assertEquals(487, earn(sale, 1.0), "325 x 1.5 = 487.5; on the whole ticket it would be 1300");
		assertEquals(325.0, sale.getLoyaltyEarnBase());
		assertTrue(only(LoyaltyTransactionType.EARNED).getDescription().contains("(1.5 pts/TND)"));
	}

	@Test
	@DisplayName("Only methods that give no points: 0 points, no EARNED row, the balance unchanged, the base 0")
	void allNonEligible() {
		voucher.setGivesLoyaltyPoints(false);
		cheque.setGivesLoyaltyPoints(false);
		SalesHeader sale = sale(100.0, 0.0);
		pay(sale, voucher, 30.0);
		pay(sale, cheque, 70.0);
		LoyaltyMember member = member(500);
		assertEquals(0, service.earnPoints(member.getId(), sale, null, 0.0));
		assertEquals(500, member.getLoyaltyPoints());
		assertTrue(db.transactions.isEmpty(), "no EARNED row");
		assertEquals(0.0, sale.getLoyaltyEarnBase());
		assertNull(sale.getLoyaltyPointsEarned(), "the ticket shows no points earned (as a 0-point ticket of before)");
	}

	@Test
	@DisplayName("Return of a mixed ticket: partial then full, on the stored base (tiered: the kept money falls a tier)")
	void returnOfMixedTicket() {
		tiers();
		cheque.setGivesLoyaltyPoints(false);
		LoyaltyMember member = member(1000);
		SalesHeader sale = sale(651.0, 0.0);
		pay(sale, card, 325.5);
		pay(sale, cheque, 325.5);
		assertEquals(487, service.earnPoints(member.getId(), sale, null, 1.0));
		assertEquals(1487, member.getLoyaltyPoints());

		// 40% of the goods back: of 325 eligible, 130 returned, 195 kept (no longer above 200: 1 pt/TND):
		// 130 x 1.5 = 195, plus 195 x 1.5 - 195 x 1 = 292 - 195: 292 removed
		service.applyReturn(member.getId(), sale, ret("R1"), 650.0, 260.0, 1.0);
		assertEquals(292, reversed());
		assertEquals(1195, member.getLoyaltyPoints());

		// The rest: everything earned is removed, 195 more
		service.applyReturn(member.getId(), sale, ret("R2"), 650.0, 650.0, 1.0);
		assertEquals(487, reversed());
		assertEquals(1000, member.getLoyaltyPoints());
	}

	@Test
	@DisplayName("Return of a flat mixed ticket: half returned removes half of the eligible money's points")
	void returnOfFlatMixedTicket() {
		cash.setGivesLoyaltyPoints(false);
		LoyaltyMember member = member(0);
		SalesHeader sale = sale(100.0, 10.0);
		pay(sale, card, 60.0);
		pay(sale, cash, 50.0);
		assertEquals(60, service.earnPoints(member.getId(), sale, null, 0.0));
		service.applyReturn(member.getId(), sale, ret("R1"), 100.0, 50.0, 0.0);
		assertEquals(30, reversed(), "50% of the 60 TND that earned");
		assertEquals(30, member.getLoyaltyPoints());
	}

	@Test
	@DisplayName("A ticket of before (no base), paid in part with a method now off: its return keeps the old formula")
	void oldTicketWithNullBase() {
		cheque.setGivesLoyaltyPoints(false);
		LoyaltyMember member = member(0);
		SalesHeader old = sale(101.0, 0.0);
		pay(old, cheque, 101.0);
		LoyaltyTransaction earned = new LoyaltyTransaction(); // earned before 3.6.0 on the whole ticket
		earned.setLoyaltyMember(member);
		earned.setLoyaltyProgram(program);
		earned.setSalesHeader(old);
		earned.setType(LoyaltyTransactionType.EARNED);
		earned.setPoints(101);
		db.transactionRepository().save(earned);
		member.setLoyaltyPoints(101);
		assertNull(old.getLoyaltyEarnBase());
		service.applyReturn(member.getId(), old, ret("R1"), 100.0, 50.0, 1.0);
		assertEquals(50, reversed(), "(101 - 1) x 50%, the formula of before; the method's switch is not read");
	}

	@Test
	@DisplayName("Cancelled payments do not count; the event log describes the switch")
	void cancelledPaymentsAndEventLog() {
		cheque.setGivesLoyaltyPoints(false);
		SalesHeader sale = sale(100.0, 0.0);
		pay(sale, cheque, 100.0).setStatus(TransactionStatus.CANCELLED);
		pay(sale, card, 100.0);
		assertEquals(1.0, service.pointsPaymentShare(sale));
		assertEquals("non", AdminEvents.describe(cheque).get("Donne des points fidélité"));
		assertEquals("oui", AdminEvents.describe(card).get("Donne des points fidélité"));
		card.setGivesLoyaltyPoints(null);
		assertEquals("oui", AdminEvents.describe(card).get("Donne des points fidélité"), "null is yes");
	}

	@Test
	@DisplayName("3.7.0, exchange: the payment with the exchange's own voucher earns whatever the voucher method's flag")
	void exchangeCreditAlwaysEarns() {
		voucher.setGivesLoyaltyPoints(false);
		SalesHeader exchange = sale(130.0, 0.0); // credit 100 paid the new ticket's first 100, 30 by card
		pay(exchange, voucher, 100.0).setExchangeCredit(true);
		pay(exchange, card, 30.0);
		assertEquals(1.0, service.pointsPaymentShare(exchange));
		assertEquals(130, earn(exchange, 0.0));

		// Another voucher (an old one the customer brought) on the same ticket keeps its method's flag
		SalesHeader mixed = sale(130.0, 0.0);
		pay(mixed, voucher, 100.0).setExchangeCredit(true);
		pay(mixed, voucher, 30.0);
		assertEquals(100.0 / 130.0, service.pointsPaymentShare(mixed), 1e-12);

		// Without the mark (every voucher payment of before): the flag counts, as before
		SalesHeader before = sale(130.0, 0.0);
		pay(before, voucher, 100.0);
		pay(before, card, 30.0);
		assertEquals(30.0 / 130.0, service.pointsPaymentShare(before), 1e-12);
	}

	// ─── Fixtures ────────────────────────────────────────────────

	private int earn(SalesHeader sale, double stamp) {
		return service.earnPoints(member(0).getId(), sale, null, stamp);
	}

	private void tiers() {
		program.setEarningTiers(new ArrayList<>(Arrays.asList(new LoyaltyEarningTier(200.0, 1.5),
				new LoyaltyEarningTier(500.0, 2.0))));
	}

	private int reversed() {
		return db.transactions.stream().filter(t -> t.getType() == LoyaltyTransactionType.REVERSED)
				.mapToInt(LoyaltyTransaction::getPoints).sum();
	}

	private LoyaltyTransaction only(LoyaltyTransactionType type) {
		List<LoyaltyTransaction> rows = db.transactions.stream().filter(t -> t.getType() == type)
				.collect(Collectors.toList());
		assertEquals(1, rows.size(), type.name());
		return rows.get(0);
	}

	private LoyaltyMember member(int points) {
		LoyaltyMember member = db.member("LYL-" + db.nextId(), "SAMI", "BEN", null, true, null);
		member.setLoyaltyPoints(points);
		member.setTotalPointsEarned(points);
		return member;
	}

	private SalesHeader sale(double total, double change) {
		SalesHeader sale = new SalesHeader();
		sale.setId(db.nextId());
		sale.setSalesNumber("S" + sale.getId());
		sale.setTotalAmount(total);
		sale.setChangeAmount(change);
		return sale;
	}

	private Payment pay(SalesHeader sale, PaymentMethod method, double amount) {
		Payment payment = new Payment();
		payment.setId(db.nextId());
		payment.setSalesHeader(sale);
		payment.setPaymentMethod(method);
		payment.setTotalAmount(amount);
		payment.setStatus(TransactionStatus.COMPLETED);
		payments.add(payment);
		return payment;
	}

	private static ReturnHeader ret(String number) {
		ReturnHeader ret = new ReturnHeader();
		ret.setReturnNumber(number);
		return ret;
	}

	private PaymentMethod method(String code, PaymentMethodType type) {
		PaymentMethod method = new PaymentMethod();
		method.setId((long) code.hashCode());
		method.setCode(code);
		method.setName(code);
		method.setType(type);
		return method;
	}
}
