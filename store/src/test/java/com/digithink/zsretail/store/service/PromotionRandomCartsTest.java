package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.service.PromotionStepsRule;
import com.digithink.zsretail.core.utils.PromotionSteps;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.core.support.InMemoryStock;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;

/**
 * 3.12.0 (ZEN, topic 2, step 6): drawn carts. Small ones against a calculator that tries everything (CartCalculator); larger ones,
 * with a member, ERP discounts, two VAT rates and quantities not whole, for what never changes: the total whatever the order of
 * the lines and of the promotions, one discount per piece, "buy N, get M free" and "buy A, get B" never on one line. And the
 * queries: none more for an offer the cart does not use.
 */
class PromotionRandomCartsTest {

	private static final Logger LOG = (Logger) LoggerFactory.getLogger(PromotionCalculationService.class);
	private static Level before;

	private final ItemFamily family = PromotionEngineFixture.family(1, "F1");
	private PromotionEngineFixture f;

	@BeforeAll
	static void logAsInstalled() {
		before = LOG.getLevel();
		LOG.setLevel(Level.INFO);
	}

	@AfterAll
	static void logAsBefore() {
		LOG.setLevel(before);
	}

	private static CartItemDTO line(long id, double quantity) {
		return new CartItemDTO(id, new BigDecimal(String.valueOf(quantity)).stripTrailingZeros(), null);
	}

	private CartCalculateResponseDTO pass(List<CartItemDTO> lines, Long member) {
		return f.engine.calculateCartPromotion(null, lines, codes(), null, null, member);
	}

	private double paid(PriceCalculateResponseDTO answer, CartItemDTO line) {
		return Quantities.roundAmount(PromotionCalculationService.paidTtc(answer, f.items.get(line.getItemId()), line.getQuantity()));
	}

	private double total(CartCalculateResponseDTO cart, List<CartItemDTO> lines) {
		double total = 0;
		for (int i = 0; i < lines.size(); i++) {
			total += paid(cart.getLineResults().get(i), lines.get(i));
		}
		return Quantities.roundAmount(total);
	}

	/** The promotions drawn: all of item groups, at priority 0. */
	private boolean equalOnly;
	/** Two promotions in three are a "buy N, get M free", one in two before the others. */
	private boolean severalFree;
	/** Half of the discounts are the ERP's, and one line in five at an ERP price. */
	private boolean erp;
	/** Promotions for members and of a convention too, the member and the card on the ticket. */
	private boolean others;
	/** One line in three has a discount typed by hand. */
	private boolean typed;
	/** Topic 3: one promotion in three (not a "buy A, get B") is progressive; the carts where one took a line. */
	private boolean progressive;
	private int withSteps;
	/** Topic 4c: one fixed amount in two (not of a "buy A, get B") is taken on each piece; the carts where one prices a line. */
	private boolean perPiece;
	private int withPerPiece;

	/** A promotion drawn on the items 1 to n: "buy N, get M free", a percentage or an amount, or a "buy A, get B". */
	private Promotion draw(Random random, int items, boolean cross) {
		PromotionScope[] scopes = { PromotionScope.ITEM, PromotionScope.ITEM_GROUP, PromotionScope.ITEM_GROUP, PromotionScope.ITEM_FAMILY,
				PromotionScope.ALL_ITEMS };
		PromotionBenefitType[] benefits = { PromotionBenefitType.FREE_QUANTITY, PromotionBenefitType.FREE_QUANTITY,
				PromotionBenefitType.PERCENTAGE_DISCOUNT, PromotionBenefitType.FIXED_DISCOUNT };
		PromotionScope scope = equalOnly ? PromotionScope.ITEM_GROUP : scopes[random.nextInt(5)];
		Promotion p = f.promotion("P" + f.promotions.size(), scope);
		p.setPriority(equalOnly || random.nextInt(severalFree ? 2 : 5) > 0 ? 0 : 1);
		p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		p.setBenefitType(severalFree && random.nextInt(3) > 0 ? PromotionBenefitType.FREE_QUANTITY : benefits[random.nextInt(4)]);
		p.setMinimumQuantity(1 + random.nextInt(3));
		if (p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY) {
			p.setFreeQuantity(1 + random.nextInt(2));
		} else if (p.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT) {
			p.setDiscountPercentage(10.0 * (1 + random.nextInt(6)));
		} else {
			p.setDiscountAmount(10.0 * (1 + random.nextInt(6)));
		}
		if (scope == PromotionScope.ITEM) {
			f.onItem(p, 1 + random.nextInt(items));
		} else if (scope == PromotionScope.ITEM_GROUP) {
			for (long id = 1; id <= items; id++) {
				if (random.nextInt(3) > 0) {
					f.onGroup(p, id);
				}
			}
		} else if (scope == PromotionScope.ITEM_FAMILY) {
			f.onFamily(p, family);
		}
		if (cross && random.nextBoolean()) {
			p.setGetNavItemNo(random.nextBoolean() ? "NA" : "NB");
		} else if (cross) {
			p.setGetItem(f.items.get(1L + random.nextInt(items)));
		} else if (progressive && random.nextInt(3) == 0) {
			steps(p, random);
		}
		if (perPiece && !cross && p.getBenefitType() == PromotionBenefitType.FIXED_DISCOUNT && random.nextBoolean()) {
			p.setDiscountPerPiece(true);
		}
		return p;
	}

	/** Topic 3: the promotion drawn becomes progressive: 1 to 3 steps of 0 to 60 %, one above 0, then a new cycle or the last one kept. */
	private static void steps(Promotion p, Random random) {
		int last = 2 + random.nextInt(3);
		StringBuilder steps = new StringBuilder();
		boolean some = false;
		for (int piece = 2; piece <= last; piece++) {
			int percentage = 10 * random.nextInt(7);
			percentage = piece == last && !some && percentage == 0 ? 30 : percentage;
			some |= percentage > 0;
			steps.append(piece > 2 ? ";" : "").append(piece).append(':').append(percentage);
		}
		p.setBenefitType(PromotionBenefitType.PROGRESSIVE_DISCOUNT);
		p.setProgressiveSteps(steps.toString());
		p.setProgressiveAfterLast(random.nextBoolean() ? PromotionAfterLast.NEW_CYCLE : PromotionAfterLast.KEEP_LAST);
		PromotionStepsRule.apply(p);
	}

	private CartCalculator.Offer offer(Promotion p) {
		boolean cross = p.getGetItem() != null || p.getGetNavItemNo() != null;
		Set<Integer> on = new HashSet<>(), gives = new HashSet<>();
		for (Item item : f.items.values()) {
			int id = item.getId().intValue();
			if (p.getScope() == PromotionScope.ITEM ? p.getItem().getId() == id
					: p.getScope() != PromotionScope.ITEM_GROUP || p.getGroupItems().contains(item)) {
				on.add(id);
			}
			if (p.getGetItem() != null ? p.getGetItem().getId() == id : item.getNavItemNo().equals(p.getGetNavItemNo())) {
				gives.add(id);
			}
		}
		List<PromotionScope> levels = Arrays.asList(PromotionScope.ITEM, PromotionScope.ITEM_GROUP, PromotionScope.ITEM_FAMILY,
				PromotionScope.ALL_ITEMS);
		PromotionSteps steps = PromotionSteps.of(p);
		CartCalculator.Kind kind = steps != null ? CartCalculator.Kind.STEPS
				: p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY ? CartCalculator.Kind.FREE
				: p.getBenefitType() == PromotionBenefitType.PERCENTAGE_DISCOUNT ? CartCalculator.Kind.PERCENT : CartCalculator.Kind.AMOUNT;
		long value = steps != null ? 0 : kind == CartCalculator.Kind.FREE ? p.getFreeQuantity()
				: kind == CartCalculator.Kind.PERCENT ? p.getDiscountPercentage().longValue() : Math.round(p.getDiscountAmount() * 1000);
		CartCalculator.Offer offer = new CartCalculator.Offer(levels.indexOf(p.getScope()), p.getPriority(), kind, p.getMinimumQuantity(),
				value, on, cross ? gives : null);
		offer.run = Promotion.isForMembers(p) ? 1 : p.getConventionId() != null ? 2 : 0;
		offer.perPiece = Promotion.isPerPiece(p);
		if (steps != null) {
			offer.steps = Arrays.stream(steps.percentages()).mapToInt(percentage -> (int) percentage).toArray();
			offer.keepLast = steps.keepsLast();
		}
		return offer;
	}

	private String cart(List<CartItemDTO> lines) {
		return lines.stream().map(l -> (l.isManualDiscount() ? "typed " : "") + l.getQuantity().toPlainString() + " x I" + l.getItemId() + " at "
				+ f.items.get(l.getItemId()).getUnitPrice() + f.itemDiscounts.stream().filter(d -> d.getCode().equals("I" + l.getItemId()))
						.map(d -> " own " + d.getPercentage()).collect(Collectors.joining())
				+ (f.salesPrice.containsKey(l.getItemId()) ? " ERP price" : "")
				+ (f.erpDiscount.containsKey(l.getItemId()) ? " ERP " + f.erpDiscount.get(l.getItemId()) : ""))
				.collect(Collectors.joining(", ")) + "; "
				+ f.promotions.stream().map(p -> p.getId() + " " + p.getScope() + " pr" + p.getPriority() + " "
						+ (Promotion.isForMembers(p) ? "MEMBER " : p.getConventionId() != null ? "CONVENTION " : "")
						+ p.getMinimumQuantity() + "->" + (p.getProgressiveSteps() != null ? p.getProgressiveSteps() + " " + p.getProgressiveAfterLast()
								: p.getFreeQuantity() != null ? p.getFreeQuantity() + " free"
								: p.getDiscountPercentage() != null ? p.getDiscountPercentage() + " %"
								: p.getDiscountAmount() + " off" + (Promotion.isPerPiece(p) ? " per piece" : ""))
						+ (p.getItem() != null ? " I" + p.getItem().getId() : "")
						+ p.getGroupItems().stream().map(i -> " I" + i.getId()).sorted().collect(Collectors.joining())
						+ (p.getGetItem() != null ? " gives I" + p.getGetItem().getId() : "")
						+ (p.getGetNavItemNo() != null ? " gives " + p.getGetNavItemNo() : "")).collect(Collectors.joining("; "));
	}

	@Test
	@DisplayName("Small carts: the lowest total the rules allow, as the calculator that tries everything finds it")
	void smallCarts() throws Exception {
		int[] with = againstCalculator(12, 5000, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(with[0] > 1000 && with[1] > 1000, with[0] + ", " + with[1]);
	}

	@Test
	@DisplayName("750 carts of 5 lines and 5 to 7 equal promotions (all of ZEN's are at priority 0): the lowest total too")
	void manyEqualPromotions() throws Exception {
		equalOnly = true;
		for (int seed = 1; seed <= 3; seed++) {
			int[] with = againstCalculator(seed, 250, random -> 5, random -> 5 + random.nextInt(3));
			assertTrue(with[0] > 100 && with[1] > 100, with[0] + ", " + with[1]);
		}
	}

	@Test
	@DisplayName("Several \"buy N, get M free\" of different priorities: a line one of them loses is counted by the other, the lowest total")
	void severalFreeOffers() throws Exception {
		severalFree = true;
		int[] with = againstCalculator(41, 2500, random -> 2 + random.nextInt(3), random -> 3 + random.nextInt(3));
		assertTrue(with[0] > 1000, with[0] + "");
	}

	@Test
	@DisplayName("Carts of 6 to 8 lines: the lowest total too")
	void sixToEightLines() throws Exception {
		int[] with = againstCalculator(2, 60, random -> 6 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(with[0] > 15 && with[1] > 15, with[0] + ", " + with[1]);
	}

	@Test
	@DisplayName("With lines at a discount typed by hand: nothing on them, the lowest total for the others")
	void typedDiscounts() throws Exception {
		typed = true;
		int[] with = againstCalculator(31, 1500, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(with[0] > 200 && with[1] > 200, with[0] + ", " + with[1]);
	}

	@Test
	@DisplayName("With lines at an ERP price or discount: the promotions chosen as on any line, the lowest total")
	void erpLines() throws Exception {
		erp = true;
		int[] with = againstCalculator(51, 2500, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(with[0] > 500 && with[1] > 500, with[0] + ", " + with[1]);
		equalOnly = true;
		againstCalculator(52, 150, random -> 5, random -> 5 + random.nextInt(2));
	}

	@Test
	@DisplayName("With promotions for members and of a convention: a line leaves a \"buy N, get M free\" for them when the cart pays less, the"
			+ " lowest total")
	void memberAndConvention() throws Exception {
		others = true;
		int[] with = againstCalculator(61, 2000, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(with[0] > 300 && with[1] > 300 && with[2] > 300, with[0] + ", " + with[1] + ", " + with[2]);
		equalOnly = true;
		againstCalculator(62, 150, random -> 5, random -> 4 + random.nextInt(2));
	}

	@Test
	@DisplayName("Topic 3 (A2), carts too large for every way to be tried: with a member and a card never more than without them, and the"
			+ " same when their promotions price no line")
	void neverMoreWithAMember() throws Exception {
		Random random = new Random(8);
		double[] prices = { 20, 40, 40, 100, 150, 33.45, 269.7 };
		severalFree = true;
		int less = 0, nothing = 0;
		for (int n = 0; n < 240; n++) {
			f = new PromotionEngineFixture();
			memberAndCard();
			int items = 14 + random.nextInt(14);
			for (long id = 1; id <= items; id++) {
				Item item = f.item(id, family, prices[random.nextInt(7)]);
				item.setDefaultVAT(random.nextInt(3) == 0 ? 7 : 19);
				item.setNavItemNo(random.nextBoolean() ? "NA" : "NB");
				int own = random.nextInt(6);
				if (own < 2) {
					f.itemDiscount("I" + id, 5 * (1 + random.nextInt(12)));
				} else if (own == 2) {
					f.erpDiscount.put(id, 15.0);
				}
			}
			for (int p = 5 + random.nextInt(5); p > 0; p--) {
				draw(random, items, random.nextInt(3) == 0);
			}
			boolean none = n % 4 == 0; // one cart in four: their promotions on an item that is not in the cart
			if (none) {
				Item away = f.item(99, family, 10);
				away.setNavItemNo("NZ");
				f.onItem(f.percent("M-away", PromotionScope.ITEM, 50), 99).setMemberOnly(true);
				f.onItem(f.percent("C-away", PromotionScope.ITEM, 50), 99).setConventionId(9L);
			} else {
				drawOthers(random, items);
			}
			List<CartItemDTO> lines = new ArrayList<>();
			for (long id = 1; id <= items; id++) {
				lines.add(line(id, random.nextInt(8) == 0 ? 0.5 : 1 + random.nextInt(5)));
			}
			Collections.shuffle(lines, random);
			double without = total(f.engine.calculateCartPromotion(null, lines, codes(), null, null, null), lines);
			double with = total(f.engine.calculateCartPromotion(null, lines, codes(), null, "C-9", 1L), lines);
			if (none ? Math.abs(with - without) > 0.0001 : with > without + 0.0001) {
				throw new AssertionError("cart " + n + ": " + without + " without them, " + with + " with the member and the card: " + cart(lines));
			}
			less += with < without - 0.0001 ? 1 : 0;
			nothing += none ? 1 : 0;
		}
		System.out.println("NEVER MORE: with the member and the card less on " + less + " carts of 240, their promotions on no line on " + nothing);
		assertTrue(less > 100, less + " carts pay less");
	}

	@Test
	@DisplayName("ERP prices and discounts with a member and a card: the member's or the convention's price takes a line out of an \"N+M\" with an"
			+ " ERP discount as good or better too, the ERP's alone never: the total of the calculator that tries everything")
	void erpLinesWithAMemberAndACard() throws Exception {
		erp = true;
		others = true;
		againstCalculator(91, 2500, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		severalFree = true;
		againstCalculator(92, 1000, random -> 2 + random.nextInt(3), random -> 2 + random.nextInt(3));
		severalFree = false;
		progressive = true;
		againstCalculator(93, 1500, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
	}

	@Test
	@DisplayName("Topic 3, progressive promotions among the others: the lowest total the rules allow, as the calculator that tries"
			+ " everything finds it; with ERP prices and discounts; with a member and a card; all of the same level and priority")
	void progressivePromotions() throws Exception {
		progressive = true;
		againstCalculator(71, 2500, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(withSteps > 400, withSteps + " carts with a progressive promotion");
		severalFree = true;
		againstCalculator(72, 1500, random -> 2 + random.nextInt(3), random -> 3 + random.nextInt(3));
		severalFree = false;
		erp = true;
		int before = withSteps;
		againstCalculator(73, 2000, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(withSteps - before > 300, withSteps - before + " carts with a progressive promotion and ERP lines");
		erp = false;
		others = true;
		before = withSteps;
		againstCalculator(74, 1500, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(withSteps - before > 100, withSteps - before + " carts with a progressive promotion, a member and a card");
		others = false;
		typed = true;
		againstCalculator(75, 1000, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		typed = false;
		equalOnly = true;
		againstCalculator(76, 250, random -> 5, random -> 5 + random.nextInt(2));
		againstCalculator(77, 40, random -> 6 + random.nextInt(3), random -> 1 + random.nextInt(4));
	}

	@Test
	@DisplayName("Topic 4c, amounts per piece among the others: the lowest total the rules allow, as the calculator that tries"
			+ " everything finds it; with ERP prices and discounts; with a member and a card; typed discounts; progressive promotions; all"
			+ " of the same level and priority")
	void amountsPerPiece() throws Exception {
		perPiece = true;
		againstCalculator(81, 2500, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(withPerPiece > 300, withPerPiece + " carts with an amount per piece");
		erp = true;
		int before = withPerPiece;
		againstCalculator(82, 2000, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(withPerPiece - before > 150, withPerPiece - before + " carts with an amount per piece and ERP lines");
		erp = false;
		others = true;
		before = withPerPiece;
		againstCalculator(83, 1500, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		assertTrue(withPerPiece - before > 150, withPerPiece - before + " carts with an amount per piece, a member and a card");
		others = false;
		typed = true;
		againstCalculator(84, 1000, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		typed = false;
		progressive = true;
		againstCalculator(85, 1000, random -> 2 + random.nextInt(3), random -> 1 + random.nextInt(4));
		progressive = false;
		equalOnly = true;
		againstCalculator(86, 250, random -> 5, random -> 5 + random.nextInt(2));
		System.out.println("PER PIECE: " + withPerPiece + " carts where an amount per piece prices a line");
	}

	@Test
	@DisplayName("Topic 3, larger carts with progressive promotions, a member one time in two: one total whatever the order of the"
			+ " lines and of the promotions; the explanation's price is the cart's")
	void progressiveLargerCarts() throws Exception {
		progressive = true;
		Random random = new Random(78);
		double[] prices = { 20, 40, 40, 100, 150, 33.45 };
		int with = 0;
		for (int n = 0; n < 800; n++) {
			f = new PromotionEngineFixture();
			LoyaltyMember m = new LoyaltyMember();
			m.setId(1L);
			m.setActive(true);
			f.inject("memberPromotions", new MemberPromotions(id -> m, LoyaltyProgram::new, () -> true));
			int items = 4 + random.nextInt(5);
			for (long id = 1; id <= items; id++) {
				Item item = f.item(id, family, prices[random.nextInt(6)]);
				item.setDefaultVAT(random.nextInt(3) == 0 ? 7 : 19);
				item.setNavItemNo(random.nextBoolean() ? "NA" : "NB");
				int own = random.nextInt(6);
				if (own < 2) {
					f.itemDiscount("I" + id, 5 * (1 + random.nextInt(12)));
				} else if (own == 2) {
					f.erpDiscount.put(id, 15.0);
				}
			}
			for (int p = 2 + random.nextInt(6); p > 0; p--) {
				Promotion drawn = draw(random, items, random.nextInt(3) == 0);
				if (random.nextInt(4) == 0 && drawn.getGetItem() == null && drawn.getGetNavItemNo() == null
						&& drawn.getProgressiveSteps() == null) {
					drawn.setMemberOnly(true);
				}
			}
			List<CartItemDTO> lines = new ArrayList<>();
			for (long id = 1; id <= items; id++) {
				lines.add(line(id, random.nextInt(8) == 0 ? 0.5 : 1 + random.nextInt(4)));
			}
			for (int twice = random.nextInt(3); twice > 0; twice--) {
				lines.add(line(1 + random.nextInt(items), 1 + random.nextInt(4)));
			}
			Long member = random.nextBoolean() ? 1L : null;
			double total = -1;
			CartCalculateResponseDTO answer = null;
			for (int order = 0; order < 4; order++) {
				Collections.shuffle(lines, random);
				Collections.shuffle(f.promotions, random);
				answer = pass(lines, member);
				double now = total(answer, lines);
				if (order > 0 && Math.abs(total - now) > 0.0001) {
					throw new AssertionError("cart " + n + ", member " + member + ": " + total + " then " + now + ": " + cart(lines));
				}
				total = now;
				for (int i = 0; i < lines.size(); i++) {
					PriceCalculateResponseDTO r = answer.getLineResults().get(i);
					if (r.getPromotionSteps() != null) { // one amount at most, its pieces all said, nothing else on the line
						assertNull(r.getDiscountPercentage(), cart(lines));
						assertTrue(pieces(r) == 0 && r.getPromotionExtraPercentage() == null, cart(lines));
						assertEquals(lines.get(i).getQuantity().intValue(), r.getPromotionSteps().stream().mapToInt(s -> s.getPieces()).sum(),
								cart(lines));
					}
				}
			}
			int asked = random.nextInt(lines.size());
			CartItemDTO one = lines.get(asked);
			if (lines.stream().filter(l -> l.getItemId().equals(one.getItemId())).count() == 1) {
				PriceCalculateResponseDTO said = f.engine.explainItemPromotions(one.getItemId(), one.getQuantity(), null, codes(), lines,
						null, member).getPrice();
				assertEquals(paid(answer.getLineResults().get(asked), one), paid(said, one), "the explanation, cart " + n + ": " + cart(lines));
			}
			with += answer.getLineResults().stream().anyMatch(r -> r.getPromotionSteps() != null) ? 1 : 0;
		}
		System.out.println("LARGER with a progressive promotion " + with);
		assertTrue(with > 200, with + " carts with a progressive promotion");
	}

	/** One to three promotions for members or of the convention; they count pieces when no "buy A, get B" is in the cart. */
	private void drawOthers(Random random, int items) {
		boolean cross = f.promotions.stream().anyMatch(p -> p.getGetItem() != null || p.getGetNavItemNo() != null);
		boolean steps = progressive;
		for (int p = 1 + random.nextInt(3); p > 0; p--) {
			progressive = false; // never for members nor of a convention (refused at the save)
			Promotion drawn = draw(random, items, false);
			progressive = steps;
			if (drawn.getBenefitType() == PromotionBenefitType.FREE_QUANTITY) {
				drawn.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
				drawn.setFreeQuantity(null);
				drawn.setDiscountPercentage(10.0 * (2 + random.nextInt(5)));
			}
			if (cross) {
				drawn.setMinimumQuantity(1);
			}
			if (random.nextInt(3) > 0) {
				drawn.setMemberOnly(true);
			} else {
				drawn.setConventionId(9L);
			}
		}
	}

	/** The member 1 and the card C-9 of a convention without limits. */
	private void memberAndCard() throws Exception {
		LoyaltyMember member = new LoyaltyMember();
		member.setId(1L);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> member, LoyaltyProgram::new, () -> true));
		Convention convention = new Convention();
		convention.setId(9L);
		convention.setCode("C");
		convention.setStatus(ConventionStatus.ACTIVE);
		convention.setStartDate(LocalDate.now());
		ConventionCard card = new ConventionCard();
		card.setCardNumber("C-9");
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(convention);
		f.inject("conventionResolver", new ConventionResolver(PromotionEngineFixture.stub(ConventionCardRepository.class,
				(method, a) -> Optional.of(card)), PromotionEngineFixture.stub(ConventionRepository.class,
						(method, a) -> Optional.of(convention)), () -> true, LocalDate::now));
	}

	/** So many drawn carts, each at the calculator's total; how many have an "N+M", a "buy A, get B", a member's or a convention's price. */
	private int[] againstCalculator(long seed, int count, ToIntFunction<Random> itemsOf, ToIntFunction<Random> promotionsOf)
			throws Exception {
		Random random = new Random(seed);
		double[] prices = { 20, 40, 100, 100, 150 };
		int free = 0, cross = 0, carts = 0, other = 0;
		List<String> wrong = new ArrayList<>();
		for (int n = 0; n < count; n++) {
			f = new PromotionEngineFixture();
			int items = itemsOf.applyAsInt(random);
			for (long id = 1; id <= items; id++) {
				Item item = f.item(id, family, prices[random.nextInt(5)]);
				item.setDefaultVAT(0);
				item.setNavItemNo(random.nextBoolean() ? "NA" : "NB");
				if (erp && random.nextInt(5) == 0) {
					f.salesPrice.put(id, item.getUnitPrice());
				}
				if (erp && random.nextInt(3) == 0) {
					f.erpDiscount.put(id, 10.0 * (1 + random.nextInt(6)));
				} else if (random.nextInt(3) == 0 && !f.salesPrice.containsKey(id)) {
					f.itemDiscount("I" + id, 10 * (1 + random.nextInt(6)));
				}
			}
			for (int p = promotionsOf.applyAsInt(random); p > 0; p--) {
				draw(random, items, random.nextInt(5) < 2);
			}
			if (others) {
				memberAndCard();
				drawOthers(random, items);
			}
			List<CartItemDTO> lines = new ArrayList<>();
			for (long id = 1; id <= items; id++) {
				lines.add(line(id, 1 + random.nextInt(4)));
			}
			if (items < 4 && random.nextInt(3) == 0) {
				lines.add(line(1 + random.nextInt(items), 1 + random.nextInt(4)));
			}
			if (typed) {
				lines.forEach(l -> l.setManualDiscount(random.nextInt(3) == 0));
			}
			Collections.shuffle(lines, random);
			CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(null, lines, codes(), null, others ? "C-9" : null,
					others ? 1L : null);
			for (int i = 0; i < lines.size(); i++) {
				PriceCalculateResponseDTO r = answer.getLineResults().get(i);
				assertTrue(!lines.get(i).isManualDiscount() || r.getPromotionId() == null && r.getFreePromotionId() == null && pieces(r) == 0
						&& r.getDiscountAmount() == null, "a promotion on a line with a typed discount, cart " + n);
			}
			if (!erp) {
				assertSaved(answer, lines, "cart " + n + ": " + cart(lines));
			}
			java.util.TreeSet<Long> expected = CartCalculator.paid(lines.stream().map(l -> {
				int id = l.getItemId().intValue();
				return new CartCalculator.Line(id, l.getQuantity().intValue(), Math.round(f.items.get(l.getItemId()).getUnitPrice() * 1000),
						f.erpDiscount.containsKey(l.getItemId()) ? f.erpDiscount.get(l.getItemId()).intValue() : f.itemDiscounts.stream()
								.filter(d -> d.getCode().equals("I" + id)).mapToInt(d -> d.getPercentage().intValue()).sum(),
						l.isManualDiscount(), f.erpDiscount.containsKey(l.getItemId()) || f.salesPrice.containsKey(l.getItemId()));
			}).collect(Collectors.toList()), f.promotions.stream().map(this::offer).collect(Collectors.toList()));
			double total = total(answer, lines);
			if (!expected.contains(Math.round(total * 1000))) {
				wrong.add("cart " + n + ": " + total + ", the calculator " + expected + ": " + cart(lines));
			}
			carts++;
			free += answer.getLineResults().stream().anyMatch(r -> freeOffer(r.getPromotionId())) ? 1 : 0;
			cross += answer.getLineResults().stream().anyMatch(this::hasCross) ? 1 : 0;
			other += answer.getLineResults().stream().anyMatch(r -> Boolean.TRUE.equals(r.getMemberPrice()) || r.getConventionId() != null) ? 1 : 0;
			withSteps += answer.getLineResults().stream().anyMatch(r -> r.getPromotionSteps() != null) ? 1 : 0;
			withPerPiece += answer.getLineResults().stream().anyMatch(r -> r.getDiscountAmountPerPiece() != null) ? 1 : 0;
		}
		System.out.println("CARTS " + carts + ", with N+M " + free + ", with buy A, get B " + cross + ", with a member's or a convention's price "
				+ other + (progressive ? ", with a progressive promotion so far " + withSteps : "") + ", wrong " + wrong.size());
		wrong.stream().sorted(java.util.Comparator.comparingInt(String::length)).limit(6).forEach(System.out::println);
		assertEquals(0, wrong.size(), () -> wrong.get(0));
		return new int[] { free, cross, other };
	}

	private static int pieces(PriceCalculateResponseDTO r) {
		return r.getFreeQuantity() != null ? r.getFreeQuantity() : 0;
	}

	private boolean hasCross(PriceCalculateResponseDTO r) {
		return crossId(r.getFreePromotionId()) || crossId(r.getPromotionId());
	}

	private boolean crossId(Long id) {
		return f.promotions.stream().anyMatch(p -> p.getId().equals(id) && (p.getGetItem() != null || p.getGetNavItemNo() != null));
	}

	/** The promotion is a "buy N, get M free". */
	private boolean freeOffer(Long id) {
		return f.promotions.stream().anyMatch(p -> p.getId().equals(id) && p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY)
				&& !crossId(id);
	}

	/**
	 * 3.12.0: the lines as the till sends them with these prices (Payment.vue, a sale and a hold) pass the check of the items' own
	 * discounts: a price the engine has just given is never refused, neither above nor below.
	 */
	private void assertSaved(CartCalculateResponseDTO answer, List<CartItemDTO> lines, String cart) {
		for (boolean hold : new boolean[] { false, true }) {
			ProcessSaleRequestDTO sale = new ProcessSaleRequestDTO();
			sale.setLines(new ArrayList<>());
			for (int i = 0; i < lines.size(); i++) {
				PriceCalculateResponseDTO r = answer.getLineResults().get(i);
				if (lines.get(i).isManualDiscount()) {
					continue;
				}
				ProcessSaleRequestDTO.SaleLineDTO line = new ProcessSaleRequestDTO.SaleLineDTO();
				BigDecimal paid = lines.get(i).getQuantity().subtract(BigDecimal.valueOf(pieces(r)));
				int vat = f.items.get(lines.get(i).getItemId()).getDefaultVAT();
				double gross = r.getUnitPrice() * paid.doubleValue() * (1 + vat / 100.0);
				Double percentage = r.getDiscountPercentage() == null || r.getDiscountPercentage() == 0 ? null : r.getDiscountPercentage();
				double amount = percentage != null ? gross * percentage / 100 : r.getDiscountAmount() == null ? 0
						: Math.min(r.getDiscountAmount(), gross);
				line.setItemId(lines.get(i).getItemId());
				line.setQuantity(hold ? lines.get(i).getQuantity() : paid);
				line.setUnitPrice(r.getUnitPrice());
				line.setVatPercent(vat);
				line.setDiscountPercentage(percentage);
				line.setDiscountAmount(amount == 0 ? null : amount);
				line.setDiscountSource(percentage != null || amount != 0 || pieces(r) > 0 ? r.getSource() : null);
				line.setPromotionId(r.getPromotionId());
				line.setFreeQuantity(pieces(r) == 0 ? null : pieces(r));
				line.setFreePromotionId(pieces(r) == 0 ? null : r.getFreePromotionId());
				sale.getLines().add(line);
			}
			try {
				TillRightsGuard guard = new TillRightsGuard();
				InMemoryStock.set(guard, TillRightsGuard.class, "pricingService", f.pricing);
				InMemoryStock.set(guard, TillRightsGuard.class, "itemRepository", f.itemRepository());
				InMemoryStock.set(guard, TillRightsGuard.class, "promotionRepository", PromotionEngineFixture.stub(
						com.digithink.zsretail.core.repository.PromotionRepository.class, (method, a) -> "findById".equals(method)
								? f.promotions.stream().filter(p -> p.getId().equals(a[0])).findFirst() : PromotionEngineFixture.UNHANDLED));
				InMemoryStock.set(guard, TillRightsGuard.class, "customerService", new com.digithink.zsretail.core.service.CustomerService() {
					@Override
					public com.digithink.zsretail.core.model.Customer getDefaultCustomer() {
						return null;
					}
				});
				guard.checkSale(sale, null, null, null, "SALE");
			} catch (com.digithink.zsretail.store.exception.ItemDiscountChangedRefusal refusal) {
				throw new AssertionError("refused " + refusal.getParams() + (hold ? ", on hold" : "") + ": " + cart);
			}
		}
	}

	/** One discount per piece: what the line takes off is one discount on its paid pieces, never two; never two offers on it. */
	private void assertOneDiscount(PriceCalculateResponseDTO r, CartItemDTO line, String cart) {
		Item item = f.items.get(line.getItemId());
		double unit = r.getUnitPrice() * (1 + item.getDefaultVAT() / 100.0);
		BigDecimal paidPieces = line.getQuantity().subtract(BigDecimal.valueOf(pieces(r)));
		double gross = Quantities.lineAmount(unit, paidPieces);
		assertTrue(paidPieces.signum() >= 0, cart);
		assertTrue(r.getDiscountPercentage() == null || r.getDiscountAmount() == null, cart);
		if (freeOffer(r.getPromotionId())) {
			assertTrue(pieces(r) == 0 || r.getPromotionId().equals(r.getFreePromotionId()), "two offers on a line: " + cart);
			assertNull(r.getDiscountPercentage(), "a discount in a free promotion: " + cart);
			assertNull(r.getDiscountAmount(), "a discount in a free promotion: " + cart);
		} else if (pieces(r) > 0) {
			assertTrue(crossId(r.getFreePromotionId()), cart);
		}
		// the discounts there are for one piece, each alone
		List<Double> off = new ArrayList<>(Arrays.asList(0.0));
		if (r.getPromotionId() == null) {
			f.itemDiscounts.stream().filter(d -> d.getCode().equals(item.getItemCode()))
					.forEach(d -> off.add(gross * d.getPercentage().doubleValue() / 100));
			off.add(gross * f.erpDiscount.getOrDefault(item.getId(), 0.0) / 100);
		}
		for (Promotion p : f.promotions) {
			if (p.getId().equals(r.getPromotionId()) && p.getBenefitType() != PromotionBenefitType.FREE_QUANTITY) {
				if (!crossId(p.getId())) { // once for the line
					off.add(p.getDiscountPercentage() != null ? gross * p.getDiscountPercentage() / 100 : Math.min(p.getDiscountAmount(), gross));
					continue;
				}
				for (int n = 1; n <= paidPieces.intValue(); n++) { // B: so many pieces, the others at one other discount
					double given = p.getDiscountPercentage() != null ? unit * n * p.getDiscountPercentage() / 100
							: n * Math.min(p.getDiscountAmount(), unit), rest = Math.max(0, gross - unit * n);
					off.add(given);
					f.itemDiscounts.stream().filter(d -> d.getCode().equals(item.getItemCode()))
							.forEach(d -> off.add(given + rest * d.getPercentage().doubleValue() / 100));
					off.add(given + rest * f.erpDiscount.getOrDefault(item.getId(), 0.0) / 100);
					f.promotions.stream().filter(o -> !crossId(o.getId()) && o.getBenefitType() != PromotionBenefitType.FREE_QUANTITY)
							.forEach(o -> off.add(given + (o.getDiscountPercentage() != null ? rest * o.getDiscountPercentage() / 100
									: Math.min(o.getDiscountAmount(), rest))));
				}
			}
		}
		if (crossId(r.getPromotionId()) && pieces(r) > 0) { // the offer's name only: the paid pieces have the item's own, or nothing
			f.itemDiscounts.stream().filter(d -> d.getCode().equals(item.getItemCode()))
					.forEach(d -> off.add(gross * d.getPercentage().doubleValue() / 100));
			off.add(gross * f.erpDiscount.getOrDefault(item.getId(), 0.0) / 100);
		}
		double money = gross - paid(r, line);
		assertTrue(off.stream().anyMatch(o -> Math.abs(o - money) < 0.0021), "off " + money + ", one of " + off + ": " + cart);
	}

	@Test
	@DisplayName("Larger carts: one total and the same hints whatever the order, one discount per piece, never both offers on a line, the explanation the same")
	void largerCarts() throws Exception {
		Random random = new Random(4);
		double[] prices = { 20, 40, 40, 100, 150, 33.45 };
		int free = 0, cross = 0, memberPrices = 0, hinted = 0;
		for (int n = 0; n < 1200; n++) {
			f = new PromotionEngineFixture();
			LoyaltyMember m = new LoyaltyMember();
			m.setId(1L);
			m.setActive(true);
			f.inject("memberPromotions", new MemberPromotions(id -> m, LoyaltyProgram::new, () -> true));
			int items = 4 + random.nextInt(5);
			for (long id = 1; id <= items; id++) {
				Item item = f.item(id, family, prices[random.nextInt(6)]);
				item.setDefaultVAT(random.nextInt(3) == 0 ? 7 : 19);
				item.setNavItemNo(random.nextBoolean() ? "NA" : "NB");
				int own = random.nextInt(6);
				if (own < 2) {
					f.itemDiscount("I" + id, 5 * (1 + random.nextInt(12)));
				} else if (own == 2) {
					f.erpDiscount.put(id, 15.0);
				}
			}
			for (int p = 2 + random.nextInt(6); p > 0; p--) {
				Promotion drawn = draw(random, items, random.nextInt(3) == 0);
				if (random.nextInt(4) == 0 && drawn.getGetItem() == null && drawn.getGetNavItemNo() == null) {
					drawn.setMemberOnly(true);
				}
			}
			List<CartItemDTO> lines = new ArrayList<>();
			for (long id = 1; id <= items; id++) {
				lines.add(line(id, random.nextInt(8) == 0 ? 0.5 : 1 + random.nextInt(4)));
			}
			for (int twice = random.nextInt(3); twice > 0; twice--) {
				lines.add(line(1 + random.nextInt(items), 1 + random.nextInt(4)));
			}
			Long member = random.nextBoolean() ? 1L : null;
			double total = -1;
			CartCalculateResponseDTO answer = null;
			List<String> hints = null;
			for (int order = 0; order < 4; order++) {
				Collections.shuffle(lines, random);
				Collections.shuffle(f.promotions, random);
				answer = pass(lines, member);
				double now = total(answer, lines);
				if (order > 0 && Math.abs(total - now) > 0.0001) {
					throw new AssertionError("cart " + n + ", member " + member + ": " + total + " then " + now + ": " + cart(lines));
				}
				total = now;
				List<String> said = new ArrayList<>();
				for (int i = 0; i < lines.size(); i++) {
					PriceCalculateResponseDTO r = answer.getLineResults().get(i);
					if (r.getFreeQuantityAvailable() != null && r.getFreeQuantityAvailable() > 0) {
						said.add(lines.get(i).getQuantity() + " x I" + lines.get(i).getItemId() + " +" + r.getFreeQuantityAvailable());
					}
				}
				Collections.sort(said);
				if (hints != null && !hints.equals(said)) {
					throw new AssertionError("hints " + hints + " then " + said + ", cart " + n + ": " + cart(lines));
				}
				hints = said;
				hinted += said.isEmpty() ? 0 : 1;
				for (int i = 0; i < lines.size(); i++) {
					assertOneDiscount(answer.getLineResults().get(i), lines.get(i), "cart " + n + ", line " + i + ": " + cart(lines));
				}
			}
			assertSaved(answer, lines, "cart " + n + ": " + cart(lines));
			int asked = random.nextInt(lines.size());
			CartItemDTO one = lines.get(asked);
			if (lines.stream().filter(l -> l.getItemId().equals(one.getItemId())).count() == 1) {
				PriceCalculateResponseDTO said = f.engine.explainItemPromotions(one.getItemId(), one.getQuantity(), null, codes(), lines,
						null, member).getPrice();
				assertEquals(paid(answer.getLineResults().get(asked), one), paid(said, one), "the explanation, cart " + n + ": " + cart(lines));
			}
			free += answer.getLineResults().stream().anyMatch(r -> freeOffer(r.getPromotionId())) ? 1 : 0;
			cross += answer.getLineResults().stream().anyMatch(this::hasCross) ? 1 : 0;
			memberPrices += answer.getLineResults().stream().anyMatch(r -> Boolean.TRUE.equals(r.getMemberPrice())) ? 1 : 0;
		}
		System.out.println("LARGER with N+M " + free + ", with buy A, get B " + cross + ", with a member's price " + memberPrices);
		assertTrue(free > 400 && cross > 400 && memberPrices > 60 && hinted > 400, free + ", " + cross + ", " + memberPrices + ", " + hinted);
	}

	@Test
	@DisplayName("No query more: a cart, a scan, with offers it does not use, as without them; each promotion list read once")
	void queries() throws Exception {
		Map<String, Integer> without = null;
		for (int offers = 0; offers < 3; offers++) {
			f = new PromotionEngineFixture();
			for (long id = 1; id <= 6; id++) {
				f.item(id, family, 100);
			}
			f.onItem(f.percent("P", PromotionScope.ITEM, 10), 3);
			if (offers > 0) { // on an item that is not in the cart, then one it holds without enough pieces
				Promotion cross = f.onItem(f.free("A->B", PromotionScope.ITEM, 5, 1), offers == 1 ? 6 : 1);
				cross.setGetItem(f.items.get(2L));
				f.onItem(f.free("4+1", PromotionScope.ITEM, 4, 1), offers == 1 ? 6 : 1);
			}
			List<CartItemDTO> lines = Arrays.asList(line(1, 1), line(2, 2), line(3, 1));
			pass(lines, null);
			Map<String, Integer> cart = new HashMap<>(f.calls);
			assertEquals(1, cart.get("findActiveCrossProductPromotions"));
			assertEquals(3, cart.get("findActiveByItemId"));
			assertEquals(1, cart.get("findActiveByItemFamilyId"));
			f.calls.clear();
			f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, codes(), lines);
			assertNull(f.calls.get("findActiveCrossProductPromotions"), "the scan");
			f.calls.forEach((method, times) -> cart.merge("scan " + method, times, Integer::sum));
			without = without == null ? cart : without;
			assertEquals(without, cart, "offers " + offers);
		}
	}
}
