package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.SaleFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.SplitBillRequestDTO;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;

/**
 * 3.6.0 (ZEN): a convention's accepted payment methods at the sale's save, through the real save (SaleFixture) with the
 * real ConventionSaleCheck and ConventionPaymentMethodCheck: accepted, refused (nothing written), the empty list (every
 * method), a mixed payment (every line judged), a ticket without a convention (never touched, no query), the code's case,
 * the held ticket paid, the split payment of a held table ticket, the module off.
 */
class ConventionPaymentMethodSaleTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 4);
	private static final long TPE_ID = 2L;
	private static final long RESTO_ID = 3L;

	private final Map<String, ConventionCard> cards = new HashMap<>();
	private final Map<Long, ConventionCard> cardsById = new HashMap<>();
	private final Map<Long, Convention> conventions = new HashMap<>();
	private final Map<Long, PaymentMethod> methods = new HashMap<>();
	/** The calls of findAcceptedPaymentMethodCodes (the "no query without a card" proof). */
	private int codeQueries;
	private boolean enabled = true;

	private SaleFixture f;
	private Item a;
	private Convention zen;

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		a = f.item("A", 11.9);
		f.cash.setCode("ESP");
		methods.put(SaleFixture.CASH_METHOD_ID, f.cash);
		method(TPE_ID, "TPE", "Carte bancaire");
		method(RESTO_ID, "TICKET-RESTO", "Ticket Restaurant");
		set(f.sales, SalesHeaderService.class, "paymentMethodRepository", paymentMethods());

		zen = new Convention();
		zen.setId(1L);
		zen.setCode("ZEN-STAFF");
		zen.setName("Personnel ZEN");
		zen.setStatus(ConventionStatus.ACTIVE);
		zen.setStartDate(TODAY.minusDays(30));
		conventions.put(1L, zen);
		ConventionCard card = new ConventionCard();
		card.setId(901L);
		card.setCardNumber("ZEN-00001");
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(zen);
		cards.put(card.getCardNumber(), card);
		cardsById.put(card.getId(), card);

		ConventionRepository conventionRepository = conventionRepository();
		set(f.sales, SalesHeaderService.class, "conventionSaleCheck", new ConventionSaleCheck(resolver(conventionRepository),
				proxy(PromotionRepository.class, (m, args) -> "findById".equals(m) ? Optional.ofNullable(f.promotions.get(args[0]))
						: UNHANDLED)));
		set(f.sales, SalesHeaderService.class, "conventionPaymentMethodCheck",
				new ConventionPaymentMethodCheck(conventionRepository, paymentMethods()));
	}

	// ─── No convention, an empty list ──────────────────────────────

	@Test
	@DisplayName("A ticket without a card: never touched, any method, no query (the convention's list filled or not)")
	void noConvention() throws Exception {
		accept("TPE");
		SalesHeader sale = f.sales.processCompleteSale(paid(null, f.cash), f.cashier);
		assertEquals(TransactionStatus.COMPLETED, sale.getStatus());
		assertNull(sale.getConventionId());
		assertEquals(0, codeQueries, "no query without a card");
	}

	@Test
	@DisplayName("An empty list: every method, as before (cash, card, a mixed payment)")
	void emptyList() throws Exception {
		assertEquals(1L, f.sales.processCompleteSale(paid("ZEN-00001", f.cash), f.cashier).getConventionId());
		assertEquals(1L, f.sales.processCompleteSale(paid("ZEN-00001", methods.get(TPE_ID), f.cash), f.cashier)
				.getConventionId());
	}

	// ─── Accepted, refused ──────────────────────────────────────────

	@Test
	@DisplayName("An accepted method: saved; the code compared trimmed, case ignored")
	void accepted() throws Exception {
		accept(" tpe ", "TICKET-RESTO");
		SalesHeader sale = f.sales.processCompleteSale(paid("ZEN-00001", methods.get(TPE_ID)), f.cashier);
		assertEquals(TransactionStatus.COMPLETED, sale.getStatus());
		assertEquals(1L, sale.getConventionId());
	}

	@Test
	@DisplayName("A method outside the list: CONVENTION_SALE_PAYMENT_METHOD (409, the convention and the method), nothing written")
	void refused() {
		accept("TPE");
		ConventionSaleRefusal refusal = assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.processCompleteSale(paid("ZEN-00001", f.cash), f.cashier));
		assertEquals(ConventionPaymentMethodCheck.REFUSED, refusal.getCode());
		assertEquals(409, refusal.status());
		assertEquals("ZEN-STAFF", refusal.getParams().get("conventionCode"));
		assertEquals("Personnel ZEN", refusal.getParams().get("conventionName"));
		assertEquals("ESP", refusal.getParams().get("paymentMethodCode"));
		assertEquals("Cash", refusal.getParams().get("paymentMethodName"));
		assertTrue(f.headers.isEmpty() && f.savedLines.isEmpty(), "nothing written");
		assertTrue(f.stock.movements.isEmpty());
	}

	@Test
	@DisplayName("A mixed payment: every line judged; one line outside the list refuses the ticket, all in it are saved")
	void mixed() throws Exception {
		accept("TPE", "TICKET-RESTO");
		ConventionSaleRefusal refusal = assertThrows(ConventionSaleRefusal.class, () -> f.sales.processCompleteSale(
				paid("ZEN-00001", methods.get(TPE_ID), f.cash), f.cashier));
		assertEquals("ESP", refusal.getParams().get("paymentMethodCode"), "the cash line");
		assertTrue(f.headers.isEmpty(), "nothing written");
		SalesHeader sale = f.sales.processCompleteSale(paid("ZEN-00001", methods.get(TPE_ID), methods.get(RESTO_ID)),
				f.cashier);
		assertEquals(TransactionStatus.COMPLETED, sale.getStatus());
	}

	@Test
	@DisplayName("The module off: the card ignored, so is the list")
	void moduleOff() throws Exception {
		accept("TPE");
		enabled = false;
		SalesHeader sale = f.sales.processCompleteSale(paid("ZEN-00001", f.cash), f.cashier);
		assertNull(sale.getConventionId());
		assertEquals(0, codeQueries);
	}

	// ─── The held ticket, the split ─────────────────────────────────

	@Test
	@DisplayName("A held ticket with the card, paid: the same rule at its payment (its hold has no payment: never judged)")
	void heldTicketPaid() throws Exception {
		accept("TPE");
		ProcessSaleRequestDTO hold = paid("ZEN-00001");
		SalesHeader held = f.sales.savePendingSale(hold, f.cashier);
		assertEquals(0, codeQueries, "the hold has no payment");
		assertEquals(ConventionPaymentMethodCheck.REFUSED, assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.completePendingSale(held.getId(), paid("ZEN-00001", f.cash), f.cashier)).getCode());
		assertEquals(TransactionStatus.PENDING, f.headers.get(held.getId()).getStatus(), "still held");
		assertEquals(TransactionStatus.COMPLETED,
				f.sales.completePendingSale(held.getId(), paid("ZEN-00001", methods.get(TPE_ID)), f.cashier).getStatus());
	}

	@Test
	@DisplayName("The split payment of a held table ticket with the card: refused with the reason, accepted with a listed method")
	void split() throws Exception {
		accept("TPE");
		ProcessSaleRequestDTO hold = paid("ZEN-00001");
		hold.setLines(new ArrayList<>(Arrays.asList(line(a, "1"), line(a, "2"))));
		SalesHeader held = f.sales.savePendingSale(hold, f.cashier);
		List<SalesLine> lines = f.linesOf(held);
		SplitBillRequestDTO cashPart = f.split(held, lines.get(0));
		assertEquals(ConventionPaymentMethodCheck.REFUSED, assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.splitAndPay(held.getId(), cashPart, f.cashier)).getCode());
		SplitBillRequestDTO cardPart = f.split(held, lines.get(0));
		cardPart.getPayments().get(0).setPaymentMethodId(TPE_ID);
		assertEquals(1L, f.sales.splitAndPay(held.getId(), cardPart, f.cashier).getConventionId());
	}

	// ─── Helpers ────────────────────────────────────────────────────

	private void accept(String... codes) {
		zen.getAcceptedPaymentMethodCodes().clear();
		zen.getAcceptedPaymentMethodCodes().addAll(Arrays.asList(codes));
	}

	/** One line of A, the card (null: none), paid by these methods in equal parts (none: a held ticket's request). */
	private ProcessSaleRequestDTO paid(String card, PaymentMethod... by) {
		ProcessSaleRequestDTO r = f.request(line(a, "1"));
		r.setConventionCardNumber(card);
		List<ProcessSaleRequestDTO.PaymentDTO> payments = new ArrayList<>();
		double share = Math.round(r.getTotalAmount() / Math.max(1, by.length) * 1000) / 1000.0;
		double left = r.getTotalAmount();
		for (int i = 0; i < by.length; i++) {
			ProcessSaleRequestDTO.PaymentDTO payment = new ProcessSaleRequestDTO.PaymentDTO();
			payment.setPaymentMethodId(by[i].getId());
			payment.setAmount(i == by.length - 1 ? Math.round(left * 1000) / 1000.0 : share);
			left -= share;
			payments.add(payment);
		}
		r.setPayments(payments);
		return r;
	}

	private void method(long id, String code, String name) {
		PaymentMethod m = new PaymentMethod();
		m.setId(id);
		m.setCode(code);
		m.setName(name);
		methods.put(id, m);
	}

	private PaymentMethodRepository paymentMethods() {
		return proxy(PaymentMethodRepository.class, (m, args) -> "findById".equals(m)
				? Optional.ofNullable(methods.get(args[0])) : UNHANDLED);
	}

	private ConventionRepository conventionRepository() {
		return proxy(ConventionRepository.class, (m, args) -> {
			switch (m) {
				case "findById":
					return Optional.ofNullable(conventions.get(args[0]));
				case "findAcceptedPaymentMethodCodes":
					codeQueries++;
					Convention c = conventions.get(args[0]);
					return c == null ? new ArrayList<String>() : new ArrayList<>(c.getAcceptedPaymentMethodCodes());
				default:
					return UNHANDLED;
			}
		});
	}

	private ConventionResolver resolver(ConventionRepository conventionRepository) {
		ConventionCardRepository cardRepository = proxy(ConventionCardRepository.class, (m, args) -> {
			switch (m) {
				case "findWithConventionByCardNumber":
					return Optional.ofNullable(cards.get(args[0]));
				case "findById":
					return Optional.ofNullable(cardsById.get(args[0]));
				default:
					return UNHANDLED;
			}
		});
		return new ConventionResolver(cardRepository, conventionRepository, () -> enabled, () -> TODAY);
	}
}
