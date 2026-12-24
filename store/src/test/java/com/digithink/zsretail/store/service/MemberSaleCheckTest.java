package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.SaleFixture.line;
import static com.digithink.zsretail.store.service.SaleFixture.promoted;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service.PromotionMemberRule;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.store.controller.SalesHeaderAPI;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO.SaleLineDTO;
import com.digithink.zsretail.store.dto.SplitBillRequestDTO;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.exception.MemberSaleRefusal;

/**
 * 3.10.0, promotions for loyalty members, step B4 (docs/modules/promotion.md, "For loyalty members"): the real sale save
 * (SaleFixture) with the real promotion engine (PromotionEngineFixture) over the same items and promotions. The member
 * prices checked at the sale, the hold, the hold saved again and the payment; the member or its level gone meanwhile;
 * a table bill in parts; the event; and the tickets without a member price saved exactly as recorded before.
 * Item A 100.000 TTC, B 50.000, C 20.000. M10: 10 % for members on A.
 */
class MemberSaleCheckTest {

	private static final long LEILA = 1;
	private static final long M10 = 70;

	/** The four moments a ticket is saved. */
	enum Moment {
		SALE, HOLD, UPDATE, PAY
	}

	private SaleFixture f;
	private PromotionEngineFixture engine;
	private InMemoryEventLog log;
	private final Map<Long, LoyaltyMember> members = new HashMap<>();
	private boolean loyaltyOn = true;
	private LoyaltyMember leila;
	private Item a;
	private Item b;
	private Item c;
	private Promotion m10;
	/** The cart passes the check asked for: "total items codes customer card member". */
	private final List<String> passes = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		f = new SaleFixture();
		engine = new PromotionEngineFixture();
		LoyaltyProgram program = new LoyaltyProgram();
		program.setLevelsEnabled(true);
		program.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Silver", 0, "K-SILVER"),
				new LoyaltyProgramLevel("Gold", 1000, "K-GOLD"))));
		leila = new LoyaltyMember();
		leila.setId(LEILA);
		leila.setCardNumber("LYL-1");
		leila.setFirstName("Leila");
		leila.setLastName("M");
		leila.setActive(true);
		leila.setLoyaltyPoints(1500);
		leila.setLevelName("Gold");
		members.put(LEILA, leila);
		MemberPromotions memberPromotions = new MemberPromotions(members::get, () -> program, () -> loyaltyOn);
		engine.inject("memberPromotions", memberPromotions);

		a = item("A", 100.0);
		b = item("B", 50.0);
		c = item("C", 20.0);
		m10 = member(M10, "M10", PromotionScope.ITEM, 10.0);
		m10.setItem(a);

		PromotionCalculationService pricing = new PromotionCalculationService() {
			@Override
			public CartCalculateResponseDTO calculateCartPromotion(Double total,
					List<CartCalculateRequestDTO.CartItemDTO> items, List<String> codes, Long customerId, String card,
					Long memberId) {
				StringBuilder asked = new StringBuilder(total + " ");
				items.forEach(i -> asked.append(i.getItemId() + "x" + i.getQuantity().stripTrailingZeros().toPlainString() + " "));
				passes.add(asked + "" + codes + " " + customerId + " " + card + " " + memberId);
				return engine.engine.calculateCartPromotion(total, items, codes, customerId, card, memberId);
			}
		};
		engine.inject("customerRepository", proxy(com.digithink.zsretail.core.repository.CustomerRepository.class,
				(m, args) -> "findById".equals(m) ? Optional.of(f.customer) : UNHANDLED));
		install(f, memberPromotions, pricing);
		set(f.sales, SalesHeaderService.class, "splitTicketDiscount", new SplitTicketDiscount(pricing, null));
		set(f.sales, SalesHeaderService.class, "loyaltyMemberRepository", proxy(LoyaltyMemberRepository.class,
				(m, args) -> "findById".equals(m) ? Optional.ofNullable(members.get(args[0])) : UNHANDLED));
		set(f.sales, SalesHeaderService.class, "loyaltyService", new LoyaltyService() {
			@Override
			public int earnPoints(Long memberId, SalesHeader ticket, CashierSession session, double stamp) {
				return 0;
			}
		});
		log = new InMemoryEventLog();
		set(f.sales, SalesHeaderService.class, "tillEvents", new TillEvents(log.eventLog()));
	}

	private static void install(SaleFixture f, MemberPromotions memberPromotions, PromotionCalculationService pricing) {
		set(f.sales, SalesHeaderService.class, "memberSaleCheck", new MemberSaleCheck(
				proxy(PromotionRepository.class, (m, args) -> "findById".equals(m)
						? Optional.ofNullable(f.promotions.get(args[0])) : UNHANDLED),
				memberPromotions, pricing, proxy(SalesLineRepository.class,
						(m, args) -> "findBySalesHeader".equals(m) ? f.linesOf((SalesHeader) args[0]) : UNHANDLED)));
	}

	// ─── Data ────────────────────────────────────────────────────────

	private Item item(String code, double price) {
		Item item = f.item(code, price);
		engine.items.put(item.getId(), item);
		return item;
	}

	private Promotion promotion(long id, String code, PromotionScope scope, double pct) {
		Promotion p = engine.percent(code, scope, pct);
		p.setId(id);
		f.promotions.put(id, p);
		return p;
	}

	private Promotion member(long id, String code, PromotionScope scope, double pct) {
		Promotion p = promotion(id, code, scope, pct);
		p.setMemberOnly(true);
		return p;
	}

	private ProcessSaleRequestDTO ticket(Long memberId, SaleLineDTO... lines) {
		ProcessSaleRequestDTO request = f.request(lines);
		request.setLoyaltyMemberId(memberId);
		return request;
	}

	/** The ticket discount of a promotion, the till's total after it. */
	private static ProcessSaleRequestDTO discounted(ProcessSaleRequestDTO request, long promotionId, double amount) {
		request.setDiscountSource("PROMOTION");
		request.setPromotionId(promotionId);
		request.setDiscountAmount(amount);
		request.setTotalAmount(request.getTotalAmount() - amount);
		request.getPayments().get(0).setAmount(request.getTotalAmount());
		request.setPaidAmount(request.getTotalAmount());
		return request;
	}

	/** A ticket already on hold, without any promotion, for the moments that need one. */
	private SalesHeader plainHeld() throws Exception {
		return f.sales.savePendingSale(ticket(LEILA, line(a, "1")), f.cashier);
	}

	private SalesHeader save(Moment moment, SalesHeader held, ProcessSaleRequestDTO request) throws Exception {
		switch (moment) {
			case SALE:
				return f.sales.processCompleteSale(request, f.cashier);
			case HOLD:
				return f.sales.savePendingSale(request, f.cashier);
			case UPDATE:
				return f.sales.updatePendingSale(held.getId(), request, f.cashier);
			default:
				return f.sales.completePendingSale(held.getId(), request, f.cashier);
		}
	}

	private SalesHeader heldFor(Moment moment) throws Exception {
		return moment == Moment.UPDATE || moment == Moment.PAY ? plainHeld() : null;
	}

	/** Refused with this code, and nothing written: the tickets and the lines as they were. */
	private MemberSaleRefusal refused(Moment moment, SalesHeader held, ProcessSaleRequestDTO request, String code) {
		List<Long> tickets = new ArrayList<>(f.headers.keySet());
		List<SalesLine> lines = new ArrayList<>(f.savedLines);
		TransactionStatus status = held == null ? null : held.getStatus();
		Double total = held == null ? null : held.getTotalAmount();
		MemberSaleRefusal refusal = assertThrows(MemberSaleRefusal.class, () -> save(moment, held, request));
		assertEquals(code, refusal.getCode());
		assertEquals(tickets, new ArrayList<>(f.headers.keySet()));
		assertEquals(lines, f.savedLines);
		if (held != null) {
			assertEquals(status, held.getStatus());
			assertEquals(total, held.getTotalAmount());
		}
		return refusal;
	}

	// ─── The four moments ────────────────────────────────────────────

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("The right member price is saved; a larger discount is refused, nothing written; a smaller one passes")
	void rightAndWrong(Moment moment) throws Exception {
		SalesHeader held = heldFor(moment);
		MemberSaleRefusal wrong = refused(moment, held, ticket(LEILA, promoted(a, "2", M10, 15)),
				MemberSaleCheck.PRICE_CHANGED);
		assertEquals(30.0, wrong.getParams().get("sent"));
		assertEquals(20.0, wrong.getParams().get("allowed"));
		assertEquals("M10", wrong.getParams().get("promotionName"));
		assertNull(wrong.getRemoved(), "a wrong price is no event");

		SalesHeader saved = save(moment, held, ticket(LEILA, promoted(a, "2", M10, 10), line(b, "1")));
		assertSame(leila, saved.getLoyaltyMember());
		assertSame(m10, f.linesOf(saved).get(0).getPromotion());
		assertEquals(180.0, f.linesOf(saved).get(0).getLineTotalIncludingVat(), 1e-9);

		SalesHeader again = heldFor(moment);
		assertNotNull(save(moment, again, ticket(LEILA, promoted(a, "2", M10, 5))), "less than allowed");
		assertTrue(log.all("MEMBER_PRICE_REMOVED").isEmpty());
	}

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("A member promotion on a ticket without a member: refused at each moment, even when the public price is as good")
	void noMember(Moment moment) throws Exception {
		promotion(80, "P10", PromotionScope.ITEM, 10.0).setItem(a);
		SalesHeader held = heldFor(moment);
		int events = log.rows.size();
		MemberSaleRefusal refusal = refused(moment, held, ticket(null, promoted(a, "1", M10, 10)),
				MemberSaleCheck.NOT_QUALIFIED);
		assertEquals("NO_MEMBER", refusal.getParams().get("reason"));
		assertNull(refusal.getRemoved(), "no member: the till's mistake, no event");
		assertTrue(passes.isEmpty(), "no price asked");
		assertEquals(events, log.rows.size());

		assertNotNull(save(moment, held, ticket(null, promoted(a, "1", 80, 10))), "the public promotion: as before");
	}

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("The ticket discount for members: the right one saved, a larger one refused, none without a member")
	void ticketDiscount(Moment moment) throws Exception {
		member(71, "MT5", PromotionScope.CART, 5.0);
		SalesHeader held = heldFor(moment);
		refused(moment, held, discounted(ticket(LEILA, line(a, "1"), line(b, "1")), 71, 10.0), MemberSaleCheck.PRICE_CHANGED);
		refused(moment, held, discounted(ticket(null, line(a, "1"), line(b, "1")), 71, 7.5), MemberSaleCheck.NOT_QUALIFIED);
		SalesHeader saved = save(moment, held, discounted(ticket(LEILA, line(a, "1"), line(b, "1")), 71, 7.5));
		assertEquals(7.5, saved.getDiscountAmount(), 1e-9);
		assertEquals(71L, saved.getPromotion().getId().longValue());
	}

	@Test
	@DisplayName("3.12.0: a discount typed on another line: that line is not in the \"2 + 1\", as the till priced the ticket; without a"
			+ " discount on it, saying MANUAL changes nothing")
	void typedLine() throws Exception {
		Promotion offer = engine.free("2+1", PromotionScope.ALL_ITEMS, 2, 1);
		offer.setId(90L);
		f.promotions.put(90L, offer);
		m10.setScope(PromotionScope.ALL_ITEMS); // a's 10 % and the "2 + 1" are of one level: the offer takes three pieces
		m10.setItem(null);
		SaleLineDTO typed = line(b, "1");
		typed.setDiscountSource("MANUAL");
		refused(Moment.SALE, null, ticket(LEILA, promoted(a, "1", M10, 10), typed, line(c, "1")), MemberSaleCheck.PRICE_CHANGED);
		typed.setDiscountPercentage(4.0);
		typed.setDiscountAmount(2.0);
		assertNotNull(save(Moment.SALE, null, ticket(LEILA, promoted(a, "1", M10, 10), typed, line(c, "1"))));
	}

	/** 3 A at 100 and 1 B at 50, "CODE20" (20 % on A, a promo code), "2+1" on all, members 30 % on all: 245 with the code. */
	private Promotion codeCart() {
		Promotion code20 = promotion(84, "CODE20", PromotionScope.ITEM, 20.0);
		code20.setItem(a);
		code20.setRequiresCode(true);
		Promotion offer = engine.free("2+1", PromotionScope.ALL_ITEMS, 2, 1);
		offer.setId(90L);
		f.promotions.put(90L, offer);
		m10.setScope(PromotionScope.ALL_ITEMS);
		m10.setItem(null);
		m10.setDiscountPercentage(30.0);
		return code20;
	}

	private ProcessSaleRequestDTO codeTicket(String... typed) {
		ProcessSaleRequestDTO request = ticket(LEILA, promoted(a, "3", M10, 30), promoted(b, "1", M10, 30));
		request.setAppliedCodes(typed == null ? null : new ArrayList<>(Arrays.asList(typed)));
		return request;
	}

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("3.12.0: a promo code typed that no line carries is sent with the ticket: the member price it leads to is saved, at"
			+ " each moment")
	void codeThatNoLineCarries(Moment moment) throws Exception {
		codeCart();
		SalesHeader held = heldFor(moment);
		SalesHeader saved = save(moment, held, codeTicket(null, " ", " code20 "));
		assertEquals(245.0, saved.getTotalAmount(), 1e-9);
		assertTrue(passes.get(passes.size() - 1).contains(" [code20] "), passes.toString());
	}

	@Test
	@DisplayName("3.12.0: the server checks the codes itself: one unknown, ended or off changes nothing; a till of before sends none:"
			+ " priced with the codes its lines carry, as before")
	void codesVerified() throws Exception {
		Promotion code20 = codeCart();
		double open = codePass("CODE20");
		double closed = codePass();
		assertEquals(closed, codePass("NOTHING", "M10", "2+1"), 1e-9, "not a code, or a promotion that asks for none");
		code20.setEndDate(LocalDate.now().minusDays(1));
		assertEquals(closed, codePass("CODE20"), 1e-9);
		code20.setEndDate(null);
		code20.setActive(false);
		assertEquals(closed, codePass("CODE20"), 1e-9);
		code20.setActive(true);
		assertEquals(open, codePass("CODE20"), 1e-9);

		m10.setRequiresCode(true); // the codes typed and the one carried, each once
		passes.clear();
		try {
			save(Moment.SALE, null, codeTicket((String[]) null));
		} catch (MemberSaleRefusal asBefore) {
			assertEquals(MemberSaleCheck.PRICE_CHANGED, asBefore.getCode());
		}
		save(Moment.SALE, null, codeTicket("CODE20"));
		save(Moment.SALE, null, codeTicket("m10", "CODE20"));
		assertEquals(Arrays.asList("[M10]", "[CODE20, M10]", "[m10, CODE20]"), passes.stream()
				.map(p -> p.substring(p.indexOf('['), p.indexOf(']') + 1)).collect(java.util.stream.Collectors.toList()));
	}

	/** What the codes leave to pay on the cart of codeCart(), without a member. */
	private double codePass(String... codes) {
		List<CartCalculateRequestDTO.CartItemDTO> items = Arrays.asList(
				new CartCalculateRequestDTO.CartItemDTO(a.getId(), new BigDecimal(3), null),
				new CartCalculateRequestDTO.CartItemDTO(b.getId(), BigDecimal.ONE, null));
		CartCalculateResponseDTO now = engine.engine.calculateCartPromotion(null, items, MemberSaleCheck.codesOf(Arrays.asList(codes)),
				null, null, null);
		return PromotionCalculationService.paidTtc(now.getLineResults().get(0), a, new BigDecimal(3))
				+ PromotionCalculationService.paidTtc(now.getLineResults().get(1), b, BigDecimal.ONE);
	}

	@Test
	@DisplayName("To the millime: one above passes (the till's rounding), two are refused; a price lowered in the line's total"
			+ " alone counts")
	void millime() throws Exception {
		member(71, "MT5", PromotionScope.CART, 5.0);
		assertNotNull(save(Moment.SALE, null, discounted(ticket(LEILA, line(a, "1")), 71, 5.001)));
		refused(Moment.SALE, null, discounted(ticket(LEILA, line(a, "1")), 71, 5.002), MemberSaleCheck.PRICE_CHANGED);

		SaleLineDTO lowered = promoted(a, "1", M10, 10);
		lowered.setLineTotalIncludingVat(80.0); // says 10 %, charges 20 % less
		assertEquals(20.0, refused(Moment.SALE, null, ticket(LEILA, lowered), MemberSaleCheck.PRICE_CHANGED).getParams()
				.get("sent"));
	}

	@Test
	@DisplayName("Priced as the till's cart pass: the goods without the stamp, the free pieces at a sale, the customer, the card,"
			+ " the codes of the promotions carried, the member of the ticket")
	void askedAsTheTill() throws Exception {
		m10.setRequiresCode(true);
		f.settings.put("ENABLE_TAX_STAMP", "true");
		f.settings.put("TAX_STAMP_VALUE_MILLIMES", "1000");
		item("TAX_STAMP", 1.0);
		Promotion free = engine.free("F21", PromotionScope.ITEM, 2, 1);
		free.setId(81L);
		free.setItem(b);
		f.promotions.put(81L, free);

		SaleLineDTO threeB = line(b, "2"); // a sale: 2 paid, 1 free
		threeB.setFreeQuantity(1);
		threeB.setDiscountSource("PROMOTION");
		threeB.setPromotionId(81L);
		ProcessSaleRequestDTO sale = ticket(LEILA, promoted(a, "1", M10, 10), threeB);
		sale.setConventionCardNumber("MS-0001");
		save(Moment.SALE, null, sale);
		SaleLineDTO heldB = line(b, "3"); // a hold: all 3 in the quantity
		heldB.setLineTotalIncludingVat(100.0);
		heldB.setFreeQuantity(1);
		heldB.setDiscountSource("PROMOTION");
		heldB.setPromotionId(81L);
		ProcessSaleRequestDTO hold = ticket(LEILA, promoted(a, "1", M10, 10), heldB);
		hold.setCustomerId(null);
		f.settings.put("PASSENGER_CUSTOMER", "CLI");
		set(f.sales, SalesHeaderService.class, "customerRepository", proxy(
				com.digithink.zsretail.core.repository.CustomerRepository.class,
				(m, args) -> m.startsWith("find") ? Optional.of(f.customer) : UNHANDLED));
		save(Moment.HOLD, null, hold);
		String items = a.getId() + "x1 " + b.getId() + "x3 ";
		assertEquals(Arrays.asList("190.0 " + items + "[M10] 5 MS-0001 1", "190.0 " + items + "[M10] null null 1"), passes);
	}

	@Test
	@DisplayName("3.12.0, the stamp out of the total: 5 % of the goods is saved, 5 % of the goods and the stamp refused")
	void stamp() throws Exception {
		member(71, "MT5", PromotionScope.CART, 5.0);
		f.settings.put("ENABLE_TAX_STAMP", "true");
		f.settings.put("TAX_STAMP_VALUE_MILLIMES", "1000");
		item("TAX_STAMP", 1.0);
		assertNotNull(save(Moment.SALE, null, discounted(ticket(LEILA, line(a, "1")), 71, 5.0))); // 5 % of 100.000
		refused(Moment.SALE, null, discounted(ticket(LEILA, line(a, "1")), 71, 5.05), MemberSaleCheck.PRICE_CHANGED); // of 101.000
	}

	@Test
	@DisplayName("From 3 pieces over two lines: right with its three pieces, refused once a line was taken off")
	void acrossLines() throws Exception {
		Promotion from3 = member(72, "M3", PromotionScope.ITEM_GROUP, 20.0);
		from3.setPromotionType(com.digithink.zsretail.core.model.enumeration.PromotionType.QUANTITY_PROMOTION);
		from3.setMinimumQuantity(3);
		engine.onGroup(from3, b.getId(), c.getId());
		assertNotNull(save(Moment.SALE, null, ticket(LEILA, promoted(b, "2", 72, 20), promoted(c, "1", 72, 20))));
		refused(Moment.SALE, null, ticket(LEILA, promoted(b, "2", 72, 20)), MemberSaleCheck.PRICE_CHANGED);
	}

	@Test
	@DisplayName("An offer that ended since it was priced: the member price refused before any badge is asked; a public one saved"
			+ " as today")
	void ended() throws Exception {
		Promotion p10 = promotion(80, "P10", PromotionScope.ITEM, 10.0);
		p10.setItem(a);
		m10.setEndDate(LocalDate.now().minusDays(1));
		p10.setEndDate(LocalDate.now().minusDays(1));
		refused(Moment.SALE, null, ticket(LEILA, promoted(a, "1", M10, 10)), MemberSaleCheck.PRICE_CHANGED);
		assertNotNull(save(Moment.SALE, null, ticket(LEILA, promoted(a, "1", 80, 10))));

		set(f.sales, SalesHeaderService.class, "tillRightsGuard", new TillRightsGuard() {
			@Override
			public void checkSale(ProcessSaleRequestDTO request, UserAccount user, CashierSession session,
					SalesHeader pending, String ref) {
				throw new AssertionError("no badge asked for a member price that ended");
			}
		});
		m10.setActive(false);
		refused(Moment.SALE, null, ticket(LEILA, promoted(a, "1", M10, 10)), MemberSaleCheck.PRICE_CHANGED);
	}

	// ─── The held ticket, the member gone meanwhile ──────────────────

	@Test
	@DisplayName("A held ticket taken back is priced at today's promotions with its member: the old price refused, the new saved")
	void heldRepriced() throws Exception {
		SalesHeader held = save(Moment.HOLD, null, ticket(LEILA, promoted(a, "1", M10, 10)));
		m10.setDiscountPercentage(5.0);
		CartCalculateResponseDTO today = engine.engine.calculateCartPromotion(100.0,
				Arrays.asList(new CartCalculateRequestDTO.CartItemDTO(a.getId(), BigDecimal.ONE, 100.0)), new ArrayList<>(),
				null, null, held.getLoyaltyMember().getId());
		assertEquals(5.0, today.getLineResults().get(0).getDiscountPercentage());
		refused(Moment.PAY, held, ticket(LEILA, promoted(a, "1", M10, 10)), MemberSaleCheck.PRICE_CHANGED);
		SalesHeader paid = save(Moment.PAY, held, ticket(LEILA, promoted(a, "1", M10, 5)));
		assertEquals(TransactionStatus.COMPLETED, paid.getStatus());
		assertTrue(log.all("MEMBER_PRICE_REMOVED").isEmpty(), "the member still qualifies");
	}

	@Test
	@DisplayName("The member deactivated while the ticket waits: its price refused, the ticket goes on without it, one event")
	void deactivated() throws Exception {
		SalesHeader held = save(Moment.HOLD, null, ticket(LEILA, promoted(a, "2", M10, 10), line(b, "1")));
		leila.setActive(false);
		MemberSaleRefusal refusal = refused(Moment.PAY, held, ticket(LEILA, promoted(a, "2", M10, 10), line(b, "1")),
				MemberSaleCheck.NOT_QUALIFIED);
		assertEquals("MEMBER_INACTIVE", refusal.getParams().get("reason"));
		assertEquals("Leila M", refusal.getParams().get("memberName"));
		assertNull(refusal.getRemoved(), "told when the ticket is saved without it");

		ProcessSaleRequestDTO without = ticket(null, line(a, "2"), line(b, "1"));
		without.setCartId("3f0f8b1c-0000-4000-8000-000000000001");
		SalesHeader paid = save(Moment.PAY, held, without);
		assertEquals(250.0, paid.getTotalAmount(), 1e-9);
		EventLogEntry event = log.only("MEMBER_PRICE_REMOVED");
		assertEquals(paid.getSalesNumber(), event.getSubjectLabel());
		assertEquals(20.0, event.getAmount(), 1e-9);
		assertEquals("MEMBER_INACTIVE", event.getNewValue());
		assertEquals("Prix membre retiré du ticket " + paid.getSalesNumber() + " : remise de 20,000, promotion « M10 », membre"
				+ " Leila M (LYL-1) : le membre est désactivé.", event.getDetails());
	}

	@Test
	@DisplayName("The level no longer in the promotion: refused, then saved again without it, one event; a level still in it"
			+ " passes")
	void levelRemoved() throws Exception {
		m10.setMemberLevelKeys("K-GOLD");
		assertEquals(java.util.Collections.singleton("K-GOLD"), PromotionMemberRule.keysOf(m10));
		SalesHeader held = save(Moment.HOLD, null, ticket(LEILA, promoted(a, "1", M10, 10)));
		m10.setMemberLevelKeys("K-SILVER");
		assertEquals("LEVEL", refused(Moment.UPDATE, held, ticket(LEILA, promoted(a, "1", M10, 10)),
				MemberSaleCheck.NOT_QUALIFIED).getParams().get("reason"));
		save(Moment.UPDATE, held, ticket(LEILA, line(a, "1"))); // the member stays, without its price
		assertSame(leila, held.getLoyaltyMember());
		assertEquals("LEVEL", log.only("MEMBER_PRICE_REMOVED").getNewValue());
		save(Moment.PAY, held, ticket(LEILA, line(a, "1")));
		log.only("MEMBER_PRICE_REMOVED"); // not told twice
	}

	@Test
	@DisplayName("The member gone, the loyalty off: refused with the reason, the sale goes on without the price")
	void goneOrOff() throws Exception {
		loyaltyOn = false;
		assertEquals("LOYALTY_OFF", refused(Moment.SALE, null, ticket(LEILA, promoted(a, "1", M10, 10)),
				MemberSaleCheck.NOT_QUALIFIED).getParams().get("reason"));
		loyaltyOn = true;
		members.clear();
		MemberSaleRefusal gone = refused(Moment.SALE, null, ticket(LEILA, promoted(a, "1", M10, 10)),
				MemberSaleCheck.NOT_QUALIFIED);
		assertEquals("MEMBER_GONE", gone.getParams().get("reason"));
		assertFalse(gone.getParams().containsKey("memberName"));
		assertNotNull(save(Moment.SALE, null, ticket(LEILA, line(a, "1"))));
	}

	@Test
	@DisplayName("No event: the item taken off, the member replaced by one who qualifies, a member taken off who still does")
	void notALoss() throws Exception {
		SalesHeader held = save(Moment.HOLD, null, ticket(LEILA, promoted(a, "1", M10, 10)));
		save(Moment.UPDATE, held, ticket(null, line(a, "1"))); // the cashier took the member off
		save(Moment.UPDATE, held, ticket(LEILA, promoted(a, "1", M10, 10)));
		leila.setActive(false);
		save(Moment.UPDATE, held, ticket(null, line(b, "1")));
		assertTrue(log.all("MEMBER_PRICE_REMOVED").isEmpty());

		leila.setActive(true);
		LoyaltyMember omar = new LoyaltyMember();
		omar.setId(2L);
		omar.setActive(true);
		members.put(2L, omar);
		save(Moment.UPDATE, held, ticket(LEILA, promoted(a, "1", M10, 10)));
		leila.setActive(false);
		save(Moment.UPDATE, held, ticket(2L, promoted(a, "1", M10, 10)));
		assertTrue(log.all("MEMBER_PRICE_REMOVED").isEmpty());
	}

	// ─── A table bill in parts ───────────────────────────────────────

	@Test
	@DisplayName("A table with a member price is not split, at the preview nor at the payment; paid at once, it is right")
	void splitRefused() throws Exception {
		SalesHeader table = save(Moment.HOLD, null, ticket(LEILA, promoted(a, "1", M10, 10), line(b, "1")));
		splitRefused(table, f.linesOf(table).get(1)); // the other line: refused too
		assertEquals(140.0, save(Moment.PAY, table, ticket(LEILA, promoted(a, "1", M10, 10), line(b, "1"))).getTotalAmount(),
				1e-9);
	}

	@Test
	@DisplayName("A member ticket discount the table, or what stays after the part, would get: not split either")
	void splitRefusedByTheOffer() throws Exception {
		member(71, "MT5", PromotionScope.CART, 5.0);
		SalesHeader table = save(Moment.HOLD, null, ticket(LEILA, line(a, "1"), line(b, "1")));
		splitRefused(table, f.linesOf(table).get(0));

		promotion(82, "P8", PromotionScope.CART, 8.0).setMinimumAmount(120.0); // public, beats it on the whole table only
		splitRefused(table, f.linesOf(table).get(0));
	}

	@Test
	@DisplayName("3.12.0: a table's ticket discount with a promo code: the part pays its share with the code sent, the preview as the"
			+ " split; without it, or with a code that ended, its lines (as before)")
	void splitWithACode() throws Exception {
		Promotion code10 = promotion(85, "TICKET10", PromotionScope.CART, 10.0);
		code10.setRequiresCode(true);
		member(71, "MT5", PromotionScope.CART, 5.0); // the code's beats it: without the code the table is not split
		SalesHeader table = save(Moment.HOLD, null, ticket(LEILA, line(a, "1"), line(b, "1")));
		SalesLine part = f.linesOf(table).get(0);
		splitRefused(table, part);
		List<String> typed = Arrays.asList(" ticket10 ");
		assertEquals(90.0, f.sales.splitPreview(table.getId(), Arrays.asList(part.getId()), typed).total, 1e-9);
		SplitBillRequestDTO split = f.split(table, part);
		split.setAppliedCodes(typed);
		split.setTotalAmount(90.0);
		SalesHeader paid = f.sales.splitAndPay(table.getId(), split, f.cashier);
		assertEquals(90.0, paid.getTotalAmount(), 1e-9);
		assertEquals(10.0, paid.getDiscountAmount(), 1e-9);
		assertSame(code10, paid.getPromotion());
		assertEquals(45.0, f.sales.splitPreview(table.getId(), Arrays.asList(f.linesOf(table).get(0).getId()), typed).total, 1e-9);

		m10.setActive(false);
		f.promotions.get(71L).setActive(false);
		code10.setEndDate(LocalDate.now().minusDays(1));
		assertEquals(50.0, f.sales.splitPreview(table.getId(), Arrays.asList(f.linesOf(table).get(0).getId()), typed).total, 1e-9);
	}

	private void splitRefused(SalesHeader table, SalesLine part) {
		int tickets = f.headers.size();
		assertEquals(MemberSaleCheck.SPLIT, assertThrows(MemberSaleRefusal.class,
				() -> f.sales.splitPreview(table.getId(), Arrays.asList(part.getId()), null)).getCode());
		assertEquals(MemberSaleCheck.SPLIT, assertThrows(MemberSaleRefusal.class,
				() -> f.sales.splitAndPay(table.getId(), f.split(table, part), f.cashier)).getCode());
		assertEquals(tickets, f.headers.size());
		assertEquals(TransactionStatus.PENDING, table.getStatus());
		assertEquals(2, f.linesOf(table).size());
	}

	@Test
	@DisplayName("The member taken off, the table saved again at the public price: split, the parts add up to the whole bill")
	void splitAfterTheMemberIsTakenOff() throws Exception {
		member(71, "MT5", PromotionScope.CART, 5.0);
		promotion(83, "P3", PromotionScope.CART, 3.0);
		SalesHeader table = save(Moment.HOLD, null, ticket(LEILA, promoted(a, "1", M10, 10), line(b, "1"), line(c, "1")));
		save(Moment.UPDATE, table, ticket(null, line(a, "1"), line(b, "1"), line(c, "1")));
		double whole = 170.0 - 5.1;
		double paid = 0.0;
		for (int i = 0; i < 2; i++) {
			SalesLine part = f.linesOf(table).get(0);
			double total = f.sales.splitPreview(table.getId(), Arrays.asList(part.getId()), null).total;
			SplitBillRequestDTO split = f.split(table, part);
			split.setTotalAmount(total);
			paid += f.sales.splitAndPay(table.getId(), split, f.cashier).getTotalAmount();
		}
		SalesLine last = f.linesOf(table).get(0);
		paid += f.sales.splitPreview(table.getId(), Arrays.asList(last.getId()), null).total;
		assertEquals(whole, paid, 1e-9);
	}

	// ─── The answers, the event of a refusal ─────────────────────────

	@Test
	@DisplayName("The API: 409 {error, code, params}; a member who no longer qualifies at a new sale is one event, without a"
			+ " ticket number; a wrong price and a split are none")
	void answers() throws Exception {
		SalesHeaderAPI api = new SalesHeaderAPI();
		set(api, com.digithink.zsretail.core.controller._BaseController.class, "service", f.sales);
		set(api, SalesHeaderAPI.class, "tillEvents", new TillEvents(log.eventLog()));
		CurrentUserProvider user = new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return f.cashier;
			}
		};
		set(api, SalesHeaderAPI.class, "currentUserProvider", user);

		leila.setActive(false);
		ProcessSaleRequestDTO sale = ticket(LEILA, promoted(a, "2", M10, 10));
		assertRefused(api.processSale(sale), MemberSaleCheck.NOT_QUALIFIED);
		EventLogEntry event = log.only("MEMBER_PRICE_REMOVED");
		assertNull(event.getSubjectLabel());
		assertEquals(20.0, event.getAmount(), 1e-9);
		assertEquals("Prix membre retiré (Vente) : remise de 20,000, promotion « M10 », membre Leila M (LYL-1) : le membre est"
				+ " désactivé.", event.getDetails());
		leila.setActive(true);
		log.rows.clear();

		assertRefused(api.savePendingSale(ticket(LEILA, promoted(a, "1", M10, 20))), MemberSaleCheck.PRICE_CHANGED);
		SalesHeader held = save(Moment.HOLD, null, ticket(LEILA, promoted(a, "1", M10, 10), line(b, "1")));
		assertRefused(api.updatePendingSale(held.getId(), ticket(LEILA, promoted(a, "1", M10, 20))),
				MemberSaleCheck.PRICE_CHANGED);
		assertRefused(api.completePendingSale(held.getId(), ticket(LEILA, promoted(a, "1", M10, 20))),
				MemberSaleCheck.PRICE_CHANGED);
		SplitBillRequestDTO split = f.split(held, f.linesOf(held).get(1));
		assertRefused(api.splitPreview(held.getId(), split), MemberSaleCheck.SPLIT);
		assertRefused(api.splitAndPay(held.getId(), split), MemberSaleCheck.SPLIT);
		assertTrue(log.all("MEMBER_PRICE_REMOVED").isEmpty());
	}

	private static void assertRefused(ResponseEntity<?> answer, String code) {
		assertEquals(409, answer.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals(code, body.get("code"));
		assertTrue(body.get("error") instanceof String);
		assertTrue(body.get("params") instanceof Map);
	}

	// ─── Nothing changes without a member price ──────────────────────

	@Test
	@DisplayName("Every ticket recorded before: the same with the check in place, with or without a member on the ticket, and no"
			+ " price asked")
	void identical() throws Exception {
		MemberPromotions untouched = new MemberPromotions(id -> {
			throw new AssertionError("member read");
		}, () -> null, () -> true);
		PromotionCalculationService noPass = new PromotionCalculationService() {
			@Override
			public CartCalculateResponseDTO calculateCartPromotion(Double total,
					List<CartCalculateRequestDTO.CartItemDTO> items, List<String> codes, Long customerId, String card,
					Long memberId) {
				throw new AssertionError("priced again");
			}
		};
		String recorded = new String(Files.readAllBytes(SaleSaveGoldenTest.GOLDEN), StandardCharsets.UTF_8).replace("\r\n",
				"\n");
		for (Long memberId : new Long[] { null, LEILA }) {
			String now = SaleSaveGoldenTest.json(SaleSaveGoldenTest.answers(() -> {
				SaleFixture fixture = new SaleFixture() {
					@Override
					ProcessSaleRequestDTO request(SaleLineDTO... lines) {
						ProcessSaleRequestDTO request = super.request(lines);
						request.setLoyaltyMemberId(memberId);
						return request;
					}
				};
				fixture.promotion(90, "MEMBERS").setMemberOnly(true);
				install(fixture, untouched, noPass);
				set(fixture.sales, SalesHeaderService.class, "loyaltyMemberRepository", proxy(LoyaltyMemberRepository.class,
						(m, args) -> "findById".equals(m) ? Optional.of(leila) : UNHANDLED));
				set(fixture.sales, SalesHeaderService.class, "loyaltyService", new LoyaltyService() {
					@Override
					public int earnPoints(Long id, SalesHeader ticket, CashierSession session, double stamp) {
						return 0;
					}
				});
				return fixture;
			}));
			assertEquals(recorded, now, "member " + memberId);
		}
	}
}
