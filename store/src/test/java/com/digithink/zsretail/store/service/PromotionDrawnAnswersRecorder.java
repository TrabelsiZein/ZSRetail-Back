package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;

/**
 * 3.12.0, topic 3, step 1 (the engine split in several files): a tool, not a check of its own. It writes every answer of the
 * promotion engine to a file, for the two recorded data sets (PromotionEngineGoldenTest, PromotionEngineConventionGoldenTest) and
 * for worlds drawn by seed: items of several families, sections, catégories and divisions, three VAT rates, ERP prices and
 * discounts, clearance prices, discounts per item; promotions of every kind, level and priority, "buy A, get B", ticket
 * promotions, promo codes, a remise supplémentaire, promotions for loyalty members and of a convention; carts with typed
 * discounts, quantities not whole and an item on two lines. After each world: how many times each query ran.
 * <p>
 * Run it before a change that must move no amount, run it again after, and compare the two files: byte for byte the same, or
 * the change moved something. It also prints the time of the large worlds' cart pass (TIMED), to compare. Without -Dengine.record=&lt;file&gt; it does nothing. -Dengine.record.worlds=&lt;n&gt;: how many
 * worlds (2,000). No day, hour or date in the drawn promotions: a file recorded today is the one of tomorrow.
 */
class PromotionDrawnAnswersRecorder {

	private static final Logger LOG = (Logger) LoggerFactory.getLogger(PromotionCalculationService.class);
	private static Level before;
	private static final String CARD = "C-1";
	private static final long MEMBER = 1L;
	private static final long CONVENTION = 7L;

	@BeforeAll
	static void logAsInstalled() {
		before = LOG.getLevel();
		LOG.setLevel(Level.INFO);
	}

	@AfterAll
	static void logAsBefore() {
		LOG.setLevel(before);
	}

	/** An answer, or the error it ended with: the same one after the change. */
	private static Object asked(Supplier<Object> call) {
		try {
			return call.get();
		} catch (RuntimeException e) {
			return "ERROR " + e.getClass().getName() + ": " + e.getMessage();
		}
	}

	/** What each line of a cart pays by its answer, VAT included, in millimes (what the customer pays: the comparisons of two recordings read it). */
	private static List<Long> paid(PromotionEngineFixture f, List<CartItemDTO> lines, Object cart) {
		List<Long> paid = new ArrayList<>();
		if (cart instanceof CartCalculateResponseDTO) {
			List<PriceCalculateResponseDTO> answers = ((CartCalculateResponseDTO) cart).getLineResults();
			for (int i = 0; i < lines.size() && i < answers.size(); i++) {
				paid.add(paid(f, lines.get(i), answers.get(i)));
			}
		}
		return paid;
	}

	private static long paid(PromotionEngineFixture f, CartItemDTO line, PriceCalculateResponseDTO answer) {
		return Math.round(Quantities.roundAmount(PromotionCalculationService.paidTtc(answer, f.items.get(line.getItemId()), line.getQuantity())) * 1000);
	}

	private static final Pattern GROUP_IDS = Pattern.compile("\"groupItemIds\" : \\[ ([0-9, ]+) \\]");

	/**
	 * The answers as JSON, the ids of a promotion's group in order: they are a set (Promotion.groupItems), whose order changes from
	 * one run to the next and says nothing.
	 */
	private static String json(Map<String, Object> answers) throws Exception {
		Matcher ids = GROUP_IDS.matcher(PromotionEngineGoldenTest.json(answers));
		StringBuffer out = new StringBuffer();
		while (ids.find()) {
			String sorted = Arrays.stream(ids.group(1).split(", ")).map(Long::valueOf).sorted().map(String::valueOf)
					.collect(Collectors.joining(", "));
			ids.appendReplacement(out, "\"groupItemIds\" : [ " + sorted + " ]");
		}
		ids.appendTail(out);
		return out.toString();
	}

	private static BigDecimal quantity(Random random, boolean whole) {
		if (!whole && random.nextInt(6) == 0) {
			return new BigDecimal(new String[] { "0.5", "1.25", "2.75", "0.333" }[random.nextInt(4)]);
		}
		return BigDecimal.valueOf(1 + random.nextInt(5));
	}

	/** A world: its items, its promotions, a member and a card of a convention. */
	private static PromotionEngineFixture world(Random random, int items) throws Exception {
		PromotionEngineFixture f = new PromotionEngineFixture();
		ItemFamily[] families = { PromotionEngineFixture.family(1, "F1"), PromotionEngineFixture.family(2, "F2"),
				PromotionEngineFixture.family(3, "F3"), null };
		families[1].setCategoryCode("CAT-B");
		double[] prices = { 20, 40, 40, 100, 100, 150, 33.45, 12.5, 269.7 };
		int[] vat = { 19, 19, 7, 0 };
		for (long id = 1; id <= items; id++) {
			Item item = f.item(id, families[random.nextInt(4)], prices[random.nextInt(prices.length)]);
			item.setDefaultVAT(vat[random.nextInt(4)]);
			item.setNavItemNo(new String[] { "NA", "NB", "NC", null }[random.nextInt(4)]);
			item.setSectionCode(new String[] { "S1", "S2", null }[random.nextInt(3)]);
			item.setCategoryCode(new String[] { "CAT-A", null, null }[random.nextInt(3)]);
			item.setDivisionCode(new String[] { "HOMME", "FEMME", null }[random.nextInt(3)]);
			int kind = random.nextInt(12);
			if (kind == 0) {
				f.salesPrice.put(id, item.getUnitPrice() * 0.9);
			} else if (kind == 1) {
				f.clearance.put(id, item.getUnitPrice() * 0.75);
			}
			if (kind == 2 || kind == 0 && random.nextBoolean()) {
				f.erpDiscount.put(id, 5.0 * (1 + random.nextInt(8)));
			} else if (kind >= 9 && item.getNavItemNo() != null && random.nextBoolean()) {
				f.itemDiscount(item.getNavItemNo(), 5 * (1 + random.nextInt(8)));
			} else if (kind >= 9) {
				f.itemDiscount("I" + id, 5 * (1 + random.nextInt(10)));
			}
		}
		LoyaltyMember member = new LoyaltyMember();
		member.setId(MEMBER);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> id == MEMBER ? member : null, LoyaltyProgram::new, () -> true));
		Convention convention = new Convention();
		convention.setId(CONVENTION);
		convention.setCode("C");
		convention.setName("Convention C");
		convention.setStatus(ConventionStatus.ACTIVE);
		convention.setStartDate(LocalDate.of(2026, 1, 1));
		ConventionCard card = new ConventionCard();
		card.setId(1L);
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(convention);
		f.inject("conventionResolver", new ConventionResolver(
				PromotionEngineFixture.stub(ConventionCardRepository.class,
						(method, a) -> "findWithConventionByCardNumber".equals(method)
								? Optional.ofNullable(CARD.equals(a[0]) ? card : null) : PromotionEngineFixture.UNHANDLED),
				PromotionEngineFixture.stub(ConventionRepository.class,
						(method, a) -> "findById".equals(method) ? Optional.of(convention) : PromotionEngineFixture.UNHANDLED),
				() -> true, () -> LocalDate.of(2026, 6, 1)));
		ConventionLimitsPriceTest.ScriptedUsage usage = new ConventionLimitsPriceTest.ScriptedUsage();
		f.inject("conventionUsage", usage);
		if (random.nextInt(6) == 0) {
			convention.setMaxAmountPerMonth(1000.0);
			usage.amountThisMonth = new double[] { 0, 900, 1000 }[random.nextInt(3)];
		}
		for (int p = 1 + random.nextInt(8); p > 0; p--) {
			draw(f, random, items, families);
		}
		return f;
	}

	private static void draw(PromotionEngineFixture f, Random random, int items, ItemFamily[] families) {
		PromotionScope[] scopes = { PromotionScope.ITEM, PromotionScope.ITEM, PromotionScope.ITEM_GROUP, PromotionScope.ITEM_GROUP,
				PromotionScope.ITEM_FAMILY, PromotionScope.ITEM_FAMILY, PromotionScope.ALL_ITEMS, PromotionScope.ALL_ITEMS,
				PromotionScope.SECTION, PromotionScope.CATEGORY, PromotionScope.DIVISION, PromotionScope.CART, PromotionScope.CART };
		PromotionScope scope = scopes[random.nextInt(scopes.length)];
		Promotion p = f.promotion("P" + f.promotions.size(), scope);
		p.setPriority(random.nextInt(4) == 0 ? 1 + random.nextInt(2) : 0);
		p.setRequiresCode(random.nextInt(8) == 0);
		if (scope == PromotionScope.CART) {
			p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
			if (random.nextBoolean()) {
				p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
				p.setDiscountPercentage(2.0 + random.nextInt(10));
			} else {
				p.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
				p.setDiscountAmount(5.0 * (1 + random.nextInt(6)));
			}
			if (random.nextBoolean()) {
				p.setMinimumAmount(100.0 * (1 + random.nextInt(4)));
			}
			reserve(p, random);
			return;
		}
		int benefit = random.nextInt(5);
		boolean quantity = benefit < 2 || random.nextInt(3) == 0;
		p.setPromotionType(quantity ? PromotionType.QUANTITY_PROMOTION : PromotionType.SIMPLE_DISCOUNT);
		if (quantity) {
			p.setMinimumQuantity(1 + random.nextInt(3));
		}
		if (benefit < 2) {
			p.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
			p.setFreeQuantity(1 + random.nextInt(2));
		} else if (benefit < 4) {
			p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
			p.setDiscountPercentage(new double[] { 10, 20, 30, 40, 50, 60, 12.5, 100 }[random.nextInt(8)]);
		} else {
			p.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
			p.setDiscountAmount(new double[] { 5, 10, 20, 30, 60, 7.5, 200 }[random.nextInt(7)]);
		}
		if (scope == PromotionScope.ITEM && random.nextInt(4) == 0) {
			p.setNavItemNo(new String[] { "NA", "NB", "NC" }[random.nextInt(3)]);
		} else if (scope == PromotionScope.ITEM) {
			f.onItem(p, 1 + random.nextInt(items));
		} else if (scope == PromotionScope.ITEM_GROUP) {
			for (long id = 1; id <= items; id++) {
				if (random.nextInt(3) > 0) {
					f.onGroup(p, id);
				}
			}
			if (random.nextInt(5) == 0) {
				p.getGroupNavItemNos().add(random.nextBoolean() ? "NA" : "NC");
			}
		} else if (scope == PromotionScope.ITEM_FAMILY && random.nextInt(3) == 0) {
			PromotionSeveralTargetsTest.on(p, "F1", random.nextBoolean() ? "F2" : "F3");
		} else if (scope == PromotionScope.ITEM_FAMILY) {
			f.onFamily(p, families[random.nextInt(3)]);
		} else if (scope == PromotionScope.SECTION) {
			PromotionSeveralTargetsTest.on(p, random.nextBoolean() ? new String[] { "S1" } : new String[] { "S1", "S2" });
		} else if (scope == PromotionScope.CATEGORY) {
			PromotionSeveralTargetsTest.on(p, random.nextBoolean() ? "CAT-A" : "CAT-B");
		} else if (scope == PromotionScope.DIVISION) {
			PromotionSeveralTargetsTest.on(p, random.nextBoolean() ? "HOMME" : "FEMME");
		}
		int cross = quantity ? random.nextInt(8) : 9;
		if (cross == 0) {
			p.setGetNavItemNo(random.nextBoolean() ? "NA" : "NB");
		} else if (cross == 1 || cross == 2) {
			p.setGetItem(f.items.get(1L + random.nextInt(items)));
		}
		if (random.nextInt(7) == 0) {
			p.setClearanceCondition(random.nextBoolean() ? PromotionClearance.CLEARANCE_ONLY : PromotionClearance.NOT_CLEARANCE);
		}
		if (cross > 2 && p.getBenefitType() != PromotionBenefitType.FREE_QUANTITY && random.nextInt(6) == 0) {
			p.setExtraDiscountPercentage(5.0 * (1 + random.nextInt(4)));
			p.setExtraStartDate(LocalDate.of(2026, 1, 1));
		}
		if (cross > 2) {
			reserve(p, random);
		}
	}

	/** One promotion in six for the loyalty members, one in six for the convention. */
	private static void reserve(Promotion p, Random random) {
		int to = random.nextInt(6);
		if (to == 0) {
			p.setMemberOnly(true);
		} else if (to == 1) {
			p.setConventionId(CONVENTION);
		}
	}

	private static List<CartItemDTO> cart(Random random, int items) {
		List<CartItemDTO> lines = new ArrayList<>();
		for (long id = 1; id <= items; id++) {
			if (random.nextInt(5) > 0) {
				lines.add(new CartItemDTO(id, quantity(random, false), null, random.nextInt(9) == 0));
			}
		}
		if (lines.isEmpty() || random.nextInt(3) == 0) {
			lines.add(new CartItemDTO(1L + random.nextInt(items), quantity(random, true), null));
		}
		java.util.Collections.shuffle(lines, random);
		return lines;
	}

	/** Every call of the engine on one world and one cart, with nobody, a member, a card, both. */
	private static Map<String, Object> answers(PromotionEngineFixture f, List<CartItemDTO> lines, Random random) {
		PromotionCalculationService engine = f.engine;
		Map<String, Object> out = new LinkedHashMap<>();
		List<String> withCodes = new ArrayList<>();
		f.promotions.stream().filter(p -> Boolean.TRUE.equals(p.getRequiresCode())).forEach(p -> withCodes.add(p.getCode()));
		double total = 0;
		for (CartItemDTO line : lines) {
			total += f.items.get(line.getItemId()).getUnitPrice() * line.getQuantity().doubleValue();
		}
		double cartTotal = total;
		String[] cards = { null, null, CARD, CARD };
		Long[] members = { null, MEMBER, null, MEMBER };
		for (int who = 0; who < 4; who++) {
			String card = cards[who];
			Long member = members[who];
			String name = (card == null ? "" : "card ") + (member == null ? "" : "member ");
			for (List<String> given : Arrays.asList(codes(), withCodes)) {
				if (given.isEmpty() && given == withCodes) {
					continue;
				}
				String with = name + (given.isEmpty() ? "" : "codes ");
				Object cart = asked(() -> engine.calculateCartPromotion(cartTotal, lines, new ArrayList<>(given), null, card, member));
				out.put(with + "cart", cart);
				out.put(with + "paid of the cart", paid(f, lines, cart));
				out.put(with + "queries of the cart", new TreeMap<>(f.calls) + " item discounts " + f.itemDiscountQueries);
				for (int i = 0; i < lines.size(); i++) {
					CartItemDTO line = lines.get(i);
					out.put(with + "line " + i + " in the cart", asked(() -> engine.calculateItemPrice(line.getItemId(), line.getQuantity(),
							null, new ArrayList<>(given), lines, card, member)));
					Object alone = asked(() -> engine.calculateItemPrice(line.getItemId(), line.getQuantity(), null,
							new ArrayList<>(given), null, card, member));
					out.put(with + "line " + i + " alone", alone);
					out.put(with + "paid of line " + i + " alone", alone instanceof PriceCalculateResponseDTO
							? paid(f, line, (PriceCalculateResponseDTO) alone) : -1);
				}
				int explained = random.nextInt(lines.size());
				CartItemDTO line = lines.get(explained);
				out.put(with + "line " + explained + " explained", asked(() -> engine.explainItemPromotions(line.getItemId(),
						line.getQuantity(), null, new ArrayList<>(given), lines, card, member)));
				out.put(with + "line " + explained + " explained alone", asked(() -> engine.explainItemPromotions(line.getItemId(),
						line.getQuantity(), null, new ArrayList<>(given), null, card, member)));
			}
			for (String code : withCodes) {
				out.put(name + "promo code " + code, asked(() -> engine.validatePromoCode(code, card, member)));
			}
		}
		out.put("cart of before", asked(() -> engine.calculateCartPromotion(cartTotal, lines, codes())));
		out.put("cart with a customer", asked(() -> engine.calculateCartPromotion(cartTotal, lines, codes(), null)));
		out.put("promo code unknown", asked(() -> engine.validatePromoCode("NOPE")));
		out.put("queries", new TreeMap<>(f.calls) + " item discounts " + f.itemDiscountQueries);
		return out;
	}

	@Test
	@DisplayName("With -Dengine.record=<file>: every answer of the two recorded data sets and of the drawn worlds, written to the file")
	void record() throws Exception {
		String file = System.getProperty("engine.record");
		assumeTrue(file != null && !file.isEmpty(), "a tool: nothing without -Dengine.record=<file>");
		int worlds = Integer.getInteger("engine.record.worlds", 2000);
		Path out = Paths.get(file);
		MessageDigest digest = MessageDigest.getInstance("SHA-256");
		long start = System.nanoTime();
		int carts = 0, errors = 0;
		try (BufferedWriter writer = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
			List<String> parts = new ArrayList<>();
			parts.add("=== recorded data set\n" + json(PromotionEngineGoldenTest.answers(PromotionEngineGoldenTest.fixture())));
			PromotionEngineConventionGoldenTest.Data data = new PromotionEngineConventionGoldenTest.Data();
			parts.add("=== recorded data set with a convention\n" + json(PromotionEngineConventionGoldenTest.answers(data, PromotionEngineConventionGoldenTest.calls(data.f.engine))));
			for (String part : parts) {
				writer.write(part + "\n");
				digest.update(part.getBytes(StandardCharsets.UTF_8));
			}
			for (int seed = 1; seed <= worlds; seed++) {
				Random random = new Random(seed);
				// one world in eight is large: up to 30 items; the others 2 to 9
				int items = seed % 8 == 0 ? 12 + random.nextInt(19) : 2 + random.nextInt(8);
				PromotionEngineFixture f = world(random, items);
				List<CartItemDTO> lines = cart(random, items);
				String part = "=== world " + seed + "\n" + json(answers(f, lines, random));
				carts++;
				errors += part.split("\"ERROR ", -1).length - 1;
				writer.write(part + "\n");
				digest.update(part.getBytes(StandardCharsets.UTF_8));
			}
		}
		// the time, the JVM warm by now: the cart pass of the large worlds, with nobody then with a member and a card, nine rounds
		List<PromotionEngineFixture> large = new ArrayList<>();
		List<List<CartItemDTO>> theirCarts = new ArrayList<>();
		for (int seed = 8; seed <= worlds; seed += 8) {
			Random random = new Random(seed);
			int items = 12 + random.nextInt(19);
			large.add(world(random, items));
			theirCarts.add(cart(random, items));
		}
		List<Long> rounds = new ArrayList<>();
		for (int round = 0; round < 9; round++) {
			long from = System.nanoTime();
			for (int i = 0; i < large.size(); i++) {
				large.get(i).engine.calculateCartPromotion(1000.0, theirCarts.get(i), codes(), null, null, null);
				large.get(i).engine.calculateCartPromotion(1000.0, theirCarts.get(i), codes(), null, CARD, MEMBER);
			}
			rounds.add((System.nanoTime() - from) / 1_000_000);
		}
		java.util.Collections.sort(rounds);
		System.out.println("TIMED " + large.size() + " large carts, twice each, nine rounds: " + rounds + " ms");
		StringBuilder hash = new StringBuilder();
		for (byte b : digest.digest()) {
			hash.append(String.format("%02x", b));
		}
		System.out.println("RECORDED " + carts + " worlds, " + errors + " answers that are an error, " + Files.size(out) + " bytes, "
				+ (System.nanoTime() - start) / 1_000_000 + " ms, SHA-256 " + hash + " in " + out.toAbsolutePath());
		assertTrue(Files.size(out) > 0);
	}
}
