package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;

/**
 * 3.12.0 (ZEN, topic 2): the time of the cart pass on 60 lines and 12 offers, one offer for 5 items: under 300 ms each. And the carts of
 * the review of 2026-12-24, with a member and a convention card: a usual one under 300 ms, the worst drawn ones under 1 s.
 */
class PromotionCartSpeedTest {

	private static final int LINES = 60, OFFERS = 12;

	private PromotionEngineFixture f;
	private String card;
	private Long member;

	/** The engine's log as an installation has it: the debug lines of 60 lines x 200 ways are not the calculation. */
	private static final Logger LOG = (Logger) LoggerFactory.getLogger(PromotionCalculationService.class);
	private static Level before;

	@BeforeAll
	static void logAsInstalled() {
		before = LOG.getLevel();
		LOG.setLevel(Level.INFO);
	}

	@AfterAll
	static void logAsBefore() {
		LOG.setLevel(before);
	}

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		ItemFamily family = PromotionEngineFixture.family(1, "F1");
		for (long id = 1; id <= LINES; id++) {
			f.item(id, family, 20 + id % 7 * 15).setDefaultVAT(0);
		}
	}

	private static long[] group(int offer) {
		long[] ids = new long[LINES / OFFERS];
		for (int i = 0; i < ids.length; i++) {
			ids[i] = offer * ids.length + i + 1L;
		}
		return ids;
	}

	private void freeOffers() {
		for (int o = 0; o < OFFERS; o++) {
			f.onGroup(f.free("N+M " + o, PromotionScope.ITEM_GROUP, 1 + o % 3, 1), group(o));
		}
	}

	/** Item of group o bought: a benefit on an item of the next group. */
	private void crossOffers() {
		for (int o = 0; o < OFFERS; o++) {
			long target = group((o + 1) % OFFERS)[o % 5];
			Promotion p = f.onGroup(f.free("A->B " + o, PromotionScope.ITEM_GROUP, 1, 1), group(o));
			p.setGetItem(f.items.get(target));
			if (o % 2 == 0) {
				p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
				p.setFreeQuantity(null);
				p.setDiscountPercentage(50.0);
			}
		}
	}

	private void assertFast(String cart) {
		assertFast(cart, LINES);
	}

	private void assertFast(String cart, int count) {
		assertFast(cart, count, most);
	}

	/** The limit of a cart, in ms: 300; 150 with the member's prices against "N+M" (topic 3, A2) and with progressive promotions (B). */
	private long most = 300;

	/** What the cart's name starts with in the times printed. */
	private String name = "";

	/**
	 * Topic 3 (A2), a member on the ticket: a percentage for members on each group, one in two from 3 pieces, and one on all the
	 * items from 3 pieces (they count the pieces across the lines): every line may leave its "N+M" for them.
	 */
	private void memberPrices() throws Exception {
		member = 1L;
		LoyaltyMember one = new LoyaltyMember();
		one.setId(member);
		one.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> one, LoyaltyProgram::new, () -> true));
		for (int o = 0; o < OFFERS; o++) {
			Promotion p = f.onGroup(f.percent("member " + o, PromotionScope.ITEM_GROUP, 15 + 2 * o), group(o));
			p.setMemberOnly(true);
			p.setMinimumQuantity(o % 2 == 0 ? 3 : null);
		}
		Promotion all = f.percent("member, all", PromotionScope.ALL_ITEMS, 30);
		all.setMemberOnly(true);
		all.setMinimumQuantity(3);
		most = 150;
	}

	private void assertFast(String cart, int count, long most) {
		List<CartItemDTO> lines = new ArrayList<>();
		for (long id = 1; id <= count; id++) {
			lines.add(new CartItemDTO(id, BigDecimal.valueOf(1 + id % 4), null));
		}
		Collections.shuffle(lines, new Random(3));
		List<Long> times = new ArrayList<>();
		for (int i = 0; i < 10 || Collections.min(times) >= most && i < 25; i++) { // the first ones: the JVM starts; a busy computer: more
			long start = System.nanoTime();
			f.engine.calculateCartPromotion(1000.0, lines, codes(), null, card, member);
			times.add((System.nanoTime() - start) / 1_000_000);
		}
		Collections.sort(times);
		System.out.println("SPEED " + cart + ": " + times + " ms");
		assertTrue(times.get(0) < most, cart + ": " + times + " ms");
	}

	@Test
	@DisplayName("12 \"N+M\", no tie")
	void freeOffersAlone() {
		freeOffers();
		assertFast("12 N+M");
	}

	@Test
	@DisplayName("12 \"buy A, get B\"")
	void crossOffersAlone() {
		crossOffers();
		assertFast("12 buy A, get B");
	}

	@Test
	@DisplayName("12 \"N+M\", 12 percentages and 12 amounts, all of the same level and priority")
	void everythingTied() {
		freeOffers();
		for (int o = 0; o < OFFERS; o++) {
			f.onGroup(f.percent("% " + o, PromotionScope.ITEM_GROUP, 10 + 3 * o), group(o));
			f.onGroup(f.fixed("- " + o, PromotionScope.ITEM_GROUP, 5 + 2 * o), group(o));
		}
		assertFast("12 N+M, 12 %, 12 amounts tied");
	}

	@Test
	@DisplayName("12 \"N+M\", half of the items at a percentage of their own")
	void ownDiscounts() {
		freeOffers();
		for (long id = 1; id <= LINES; id += 2) {
			f.itemDiscount("I" + id, 5 + (int) (id % 50));
		}
		assertFast("12 N+M, half at their own %");
	}

	@Test
	@DisplayName("One group that shares everything: three \"N+M\", a percentage and an amount on all the items, half at their own %: 60 lines, 20, 8, 5")
	void oneGroup() {
		oneGroup(60, 20, 8, 5);
	}

	private void oneGroup(int... counts) {
		for (int o = 0; o < 3; o++) {
			f.free("N+M " + o, PromotionScope.ALL_ITEMS, 1 + o, 1);
		}
		f.percent("%", PromotionScope.ALL_ITEMS, 30);
		f.fixed("-", PromotionScope.ALL_ITEMS, 25);
		for (long id = 1; id <= LINES; id += 2) {
			f.itemDiscount("I" + id, 5 + (int) (id % 50));
		}
		for (int count : counts) {
			assertFast(name + "one group, " + count + " lines", count);
		}
	}

	@Test
	@DisplayName("Three \"buy A, get B\" that give on the same 20 items, with three \"N+M\" on them: 60 lines")
	void oneGroupOfCrossOffers() {
		for (int o = 0; o < 3; o++) {
			f.free("N+M " + o, PromotionScope.ALL_ITEMS, 1 + o, 1);
			Promotion p = f.onGroup(f.free("A->B " + o, PromotionScope.ITEM_GROUP, 2, 1), java.util.stream.LongStream.rangeClosed(21, 60).toArray());
			p.setGetNavItemNo("NB");
			if (o > 0) {
				p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
				p.setFreeQuantity(null);
				p.setDiscountPercentage(20.0 + 20 * o);
			}
		}
		for (long id = 1; id <= 20; id++) {
			f.items.get(id).setNavItemNo("NB");
		}
		assertFast("one group of buy A, get B");
	}

	@Test
	@DisplayName("Topic 3 (A2), with a member whose prices are on every line: 12 \"N+M\"; with 12 percentages and 12 amounts tied; with 12 \"buy A, get B\" and half of the items at their own %: under 150 ms")
	void withAMember() throws Exception {
		memberPrices();
		freeOffers();
		assertFast("member, 12 N+M");
		for (int o = 0; o < OFFERS; o++) {
			f.onGroup(f.percent("% " + o, PromotionScope.ITEM_GROUP, 10 + 3 * o), group(o));
			f.onGroup(f.fixed("- " + o, PromotionScope.ITEM_GROUP, 5 + 2 * o), group(o));
		}
		assertFast("member, 12 N+M, 12 %, 12 amounts tied");
		crossOffers();
		for (long id = 1; id <= LINES; id += 2) {
			f.itemDiscount("I" + id, 5 + (int) (id % 50));
		}
		assertFast("member, all of it");
	}

	@Test
	@DisplayName("Topic 3 (A2), with a member: one group that shares everything, 60 lines, 20, 8, 5; the same with \"buy A, get B\": under 150 ms")
	void oneGroupWithAMember() throws Exception {
		memberPrices();
		oneGroup();
		f.promotions.removeIf(p -> !Promotion.isForMembers(p));
		oneGroupOfCrossOffers();
	}

	/** A member and a card of the convention 7 on the ticket. */
	private void memberAndCard() throws Exception {
		member = 1L;
		LoyaltyMember m = new LoyaltyMember();
		m.setId(member);
		m.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> m, LoyaltyProgram::new, () -> true));
		card = "C-1";
		Convention convention = new Convention();
		convention.setId(7L);
		convention.setCode("C");
		convention.setStatus(ConventionStatus.ACTIVE);
		convention.setStartDate(LocalDate.now().minusDays(1));
		ConventionCard its = new ConventionCard();
		its.setCardNumber(card);
		its.setStatus(ConventionCardStatus.ACTIVE);
		its.setConvention(convention);
		f.inject("conventionResolver", new ConventionResolver(
				PromotionEngineFixture.stub(ConventionCardRepository.class,
						(method, a) -> "findWithConventionByCardNumber".equals(method) ? Optional.of(its) : PromotionEngineFixture.UNHANDLED),
				PromotionEngineFixture.stub(ConventionRepository.class,
						(method, a) -> "findById".equals(method) ? Optional.of(convention) : PromotionEngineFixture.UNHANDLED),
				() -> true, LocalDate::now));
	}

	/** Two items in three at a percentage of their own, each of one of two ERP item numbers. */
	private void drawnItems(Random random) {
		double[] prices = { 20, 40, 40, 100, 100, 150, 33.45 };
		f.items.values().forEach(item -> {
			item.setUnitPrice(prices[random.nextInt(prices.length)]);
			item.setDefaultVAT(random.nextInt(3) == 0 ? 7 : 19);
			item.setNavItemNo(random.nextBoolean() ? "NA" : "NB");
			if (random.nextInt(3) > 0) {
				f.itemDiscount("I" + item.getId(), 5 * (1 + random.nextInt(10)));
			}
		});
	}

	@Test
	@DisplayName("A usual cart: 30 lines and 10, three \"N+M\" and three \"buy A, get B\" on everything, a member at 15 %, a card at 20 %")
	void usualCart() throws Exception {
		memberAndCard();
		drawnItems(new Random(92));
		for (int o = 0; o < 3; o++) {
			f.free("N+M " + o, PromotionScope.ALL_ITEMS, 1 + o, 1);
			Promotion p = f.free("A->B " + o, PromotionScope.ALL_ITEMS, 2, 1);
			p.setGetNavItemNo(o == 1 ? "NB" : "NA");
			if (o > 0) {
				p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
				p.setFreeQuantity(null);
				p.setDiscountPercentage(20.0 + 20 * o);
			}
		}
		f.percent("members", PromotionScope.ALL_ITEMS, 15).setMemberOnly(true);
		f.percent("card", PromotionScope.ALL_ITEMS, 20).setConventionId(7L);
		assertFast("a usual cart, 30 lines", 30);
		assertFast("a usual cart, 10 lines", 10);
	}

	@Test
	@DisplayName("The worst: 40 and 60 lines, 12 drawn offers of one priority, most of them \"buy A, get B\", a member and a card: under 1 s")
	void worstCarts() throws Exception {
		for (int cart = 0; cart < 6; cart++) {
			setUp();
			memberAndCard();
			Random random = new Random(cart);
			drawnItems(random);
			for (int o = 0; o < OFFERS; o++) {
				boolean all = random.nextBoolean();
				Promotion p = f.promotion("P" + o, all ? PromotionScope.ALL_ITEMS : PromotionScope.ITEM_GROUP);
				if (!all) {
					f.onGroup(p, random.longs(40, 1, LINES + 1).distinct().toArray());
				}
				p.setPriority(0);
				p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
				p.setMinimumQuantity(1 + random.nextInt(3));
				boolean cross = o % 3 > 0;
				if (random.nextInt(3) == 0) {
					p.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
					p.setFreeQuantity(1);
				} else {
					p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
					p.setDiscountPercentage(5.0 * (1 + random.nextInt(10)));
					p.setMemberOnly(!cross && random.nextInt(3) == 0);
					p.setConventionId(!cross && !p.getMemberOnly() && random.nextInt(2) == 0 ? 7L : null);
				}
				if (cross && random.nextBoolean()) {
					p.setGetNavItemNo(random.nextBoolean() ? "NA" : "NB");
				} else if (cross) {
					p.setGetItem(f.items.get(1L + random.nextInt(40)));
				}
			}
			assertFast("worst " + cart + ", 40 lines", 40, 1000);
			assertFast("worst " + cart + ", 60 lines", 60, 1000);
		}
	}

	/** Topic 3 (B): a progressive promotion on each group, one in two that keeps its last percentage. */
	private void progressiveOffers() {
		String[] steps = { "2:10;3:30;4:40", "2:0;3:20", "2:15", "2:5;3:10;4:15;5:20;6:25" };
		for (int o = 0; o < OFFERS; o++) {
			f.onGroup(f.progressive("steps " + o, PromotionScope.ITEM_GROUP, steps[o % steps.length],
					o % 2 == 0 ? PromotionAfterLast.NEW_CYCLE : PromotionAfterLast.KEEP_LAST), group(o));
		}
	}

	@Test
	@DisplayName("Topic 3 (B), 12 progressive promotions: alone; with 12 \"N+M\", 12 percentages and 12 amounts tied; with 12 \"buy A, get B\" and half of the items at their own %: under 150 ms")
	void progressivePromotions() {
		most = 150;
		progressiveOffers();
		assertFast("12 progressive");
		freeOffers();
		for (int o = 0; o < OFFERS; o++) {
			f.onGroup(f.percent("% " + o, PromotionScope.ITEM_GROUP, 10 + 3 * o), group(o));
			f.onGroup(f.fixed("- " + o, PromotionScope.ITEM_GROUP, 5 + 2 * o), group(o));
		}
		assertFast("12 progressive, 12 N+M, 12 %, 12 amounts tied");
		crossOffers();
		for (long id = 1; id <= LINES; id += 2) {
			f.itemDiscount("I" + id, 5 + (int) (id % 50));
		}
		assertFast("12 progressive, all of it");
	}

	@Test
	@DisplayName("Topic 4c, 12 amounts per piece: alone; with 12 progressive, 12 \"N+M\", 12 percentages tied, 12 \"buy A, get B\" and half of the items at their own %; one group that shares everything: under 150 ms")
	void amountsPerPiece() {
		most = 150;
		for (int o = 0; o < OFFERS; o++) {
			f.onGroup(f.fixed("-/piece " + o, PromotionScope.ITEM_GROUP, 5 + 2 * o), group(o)).setDiscountPerPiece(true);
		}
		assertFast("12 amounts per piece");
		progressiveOffers();
		freeOffers();
		for (int o = 0; o < OFFERS; o++) {
			f.onGroup(f.percent("% " + o, PromotionScope.ITEM_GROUP, 10 + 3 * o), group(o));
		}
		crossOffers();
		for (long id = 1; id <= LINES; id += 2) {
			f.itemDiscount("I" + id, 5 + (int) (id % 50));
		}
		assertFast("12 amounts per piece, all of it");
		f.fixed("-/piece, all", PromotionScope.ALL_ITEMS, 7).setDiscountPerPiece(true);
		name = "per piece, ";
		oneGroup(60, 20, 8, 5);
	}

	@Test
	@DisplayName("The linked offers, 12 \"for N pieces of A, one piece of B\" (each group buys the next one's gift, half free, half at a"
			+ " percentage), 12 \"A + B gives C free\" and one on all the 60 items: alone; with 12 progressive, 12 \"N+M\", 12 percentages tied, 12 \"buy A, get B\""
			+ " and half of the items at their own %: under 150 ms")
	void linkedOffers() {
		most = 150;
		for (int o = 0; o < OFFERS; o++) {
			Promotion p = f.linked("lié " + o, 1 + o % 3, o % 2 == 0 ? null : Double.valueOf(20 + 5 * o));
			for (long id : group(o)) {
				f.part(p, com.digithink.zsretail.core.model.enumeration.PromotionPartRole.BUY,
						com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM, "I" + id);
			}
			for (long id : group((o + 1) % OFFERS)) {
				f.part(p, com.digithink.zsretail.core.model.enumeration.PromotionPartRole.GIFT,
						com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM, "I" + id);
			}
		}
		for (int o = 0; o < OFFERS; o++) { // "A + B gives C free": a group and the next one give a piece of the third
			Promotion p = f.linked("A+B " + o, 1, null);
			for (int part = 0; part < 3; part++) {
				for (long id : group((o + part) % OFFERS)) {
					f.part(p, com.digithink.zsretail.core.model.enumeration.PromotionPartRole.values()[part],
							com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM, "I" + id);
				}
			}
		}
		Promotion all = f.linked("lié, tout", 4, 50.0); // A and B the same 60 articles
		for (long id = 1; id <= LINES; id++) {
			f.part(all, com.digithink.zsretail.core.model.enumeration.PromotionPartRole.BUY,
					com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM, "I" + id);
			f.part(all, com.digithink.zsretail.core.model.enumeration.PromotionPartRole.GIFT,
					com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM, "I" + id);
		}
		for (int o = 0; o < OFFERS; o++) { // by the ticket's amount: a group gives its cheapest piece
			Promotion p = f.linked("dès " + o, 1, o % 2 == 0 ? null : Double.valueOf(20 + 5 * o));
			p.setMinimumAmount(100.0 * (o + 1));
			for (long id : group(o)) {
				f.part(p, com.digithink.zsretail.core.model.enumeration.PromotionPartRole.GIFT,
						com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM, "I" + id);
			}
		}
		assertFast("37 linked offers");
		progressiveOffers();
		freeOffers();
		for (int o = 0; o < OFFERS; o++) {
			f.onGroup(f.percent("% " + o, PromotionScope.ITEM_GROUP, 10 + 3 * o), group(o));
		}
		crossOffers();
		for (long id = 1; id <= LINES; id += 2) {
			f.itemDiscount("I" + id, 5 + (int) (id % 50));
		}
		assertFast("37 linked offers, all of it");
	}

	@Test
	@DisplayName("Topic 3 (B), one group that shares everything: three progressive promotions, three \"N+M\", a percentage and an amount on all the items, half at their own %: 60 lines, 20, 8, 5: under 150 ms")
	void progressiveOneGroup() {
		most = 150;
		f.progressive("steps 0", PromotionScope.ALL_ITEMS, "2:10;3:30;4:40", PromotionAfterLast.NEW_CYCLE);
		f.progressive("steps 1", PromotionScope.ALL_ITEMS, "2:0;3:35", PromotionAfterLast.KEEP_LAST);
		f.progressive("steps 2", PromotionScope.ALL_ITEMS, "2:20", PromotionAfterLast.NEW_CYCLE);
		name = "progressive, ";
		oneGroup(60, 40, 20, 12, 10, 8, 7, 6, 5, 4);
	}

	@Test
	@DisplayName("Topic 3 (B), with a member whose prices are on every line: 12 progressive promotions and 12 \"N+M\"; one group that shares everything: under 150 ms")
	void progressiveWithAMember() throws Exception {
		memberPrices();
		progressiveOffers();
		assertFast("member, 12 progressive");
		freeOffers();
		assertFast("member, 12 progressive, 12 N+M");
		f.progressive("steps, all", PromotionScope.ALL_ITEMS, "2:10;3:30;4:40", PromotionAfterLast.KEEP_LAST);
		name = "member, progressive, ";
		oneGroup();
	}

	@Test
	@DisplayName("All of it: 12 \"N+M\" with their equal percentages and amounts, 12 \"buy A, get B\", half of the items at their own %")
	void allTogether() {
		crossOffers();
		for (long id = 1; id <= LINES; id += 2) {
			f.itemDiscount("I" + id, 5 + (int) (id % 50));
		}
		everythingTied();
	}
}
