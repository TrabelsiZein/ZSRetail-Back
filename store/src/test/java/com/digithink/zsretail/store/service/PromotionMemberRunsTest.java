package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.service.LoyaltyEligibility;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ConventionLimitDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.service.ConventionLimitsPriceTest.ScriptedUsage;

/**
 * 3.10.0, promotions for loyalty members, step B3 (docs/modules/promotion.md, "For loyalty members"): the engine's member
 * run and its merge with the public and the convention's: the best price, public then member then convention on a tie;
 * which member matches (active, its level); a convention's limit; "from N pieces"; the promo code; the points rule; and
 * the proof that a ticket without a member, or without a promotion for members, gets the answers recorded before.
 * Items priced excluding VAT, 19 %: item 1 is 119.000 TTC, item 2 59.500, item 3 47.600.
 */
class PromotionMemberRunsTest {

	private static final LocalDate TODAY = LocalDate.now();
	private static final String CARD = "MS-0001";
	private static final long GOLD = 1;
	private static final long SILVER = 2;
	private static final long NO_LEVEL = 3;
	private static final long INACTIVE = 4;
	private static final long UNKNOWN = 99;

	private final Map<Long, LoyaltyMember> members = new HashMap<>();
	private int membersRead;
	private boolean loyaltyOn = true;
	private LoyaltyProgram program;

	private PromotionEngineFixture f;
	private ItemFamily f1;
	private Convention ms;
	private ScriptedUsage usage;

	@BeforeEach
	void setUp() throws Exception {
		program = new LoyaltyProgram();
		program.setLevelsEnabled(true);
		program.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Bronze", 0, "K-BRONZE"),
				new LoyaltyProgramLevel("Silver", 500, "K-SILVER"), new LoyaltyProgramLevel("Gold", 1000, "K-GOLD"))));
		member(GOLD, "Gold", 1500, true);
		member(SILVER, "Silver", 600, true);
		member(NO_LEVEL, null, 0, true);
		member(INACTIVE, "Gold", 1500, false);

		f = new PromotionEngineFixture();
		f1 = PromotionEngineFixture.family(1, "F1");
		f.item(1, f1, 100.0);
		f.item(2, f1, 50.0);
		f.item(3, PromotionEngineFixture.family(2, "F2"), 40.0);
		f.inject("memberPromotions", memberPromotions());

		ms = new Convention();
		ms.setId(1L);
		ms.setCode("MIN-SANTE");
		ms.setName("Convention MIN-SANTE");
		ms.setStatus(ConventionStatus.ACTIVE);
		ms.setStartDate(TODAY.minusDays(10));
		ConventionCard card = new ConventionCard();
		card.setId(1L);
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(ms);
		f.inject("conventionResolver", new ConventionResolver(
				PromotionEngineFixture.stub(ConventionCardRepository.class,
						(method, a) -> "findWithConventionByCardNumber".equals(method)
								? Optional.ofNullable(CARD.equals(a[0]) ? card : null) : PromotionEngineFixture.UNHANDLED),
				PromotionEngineFixture.stub(ConventionRepository.class,
						(method, a) -> "findById".equals(method) ? Optional.of(ms) : PromotionEngineFixture.UNHANDLED),
				() -> true, () -> TODAY));
		usage = new ScriptedUsage();
		f.inject("conventionUsage", usage);
	}

	// ─── The best price ──────────────────────────────────────────

	@Test
	@DisplayName("Public, member and convention on one line: the best of the three, each in turn, alone and in the cart")
	void bestOfThree() {
		Promotion pub = f.onItem(f.percent("PUB", PromotionScope.ITEM, 30), 1);
		Promotion mem = forMembers(f.onItem(f.percent("MEM", PromotionScope.ITEM, 20), 1));
		Promotion con = reserved(f.onItem(f.percent("CON", PromotionScope.ITEM, 10), 1));
		assertWinner(pub, false);
		pub.setDiscountPercentage(15.0);
		assertWinner(mem, false);
		con.setDiscountPercentage(25.0);
		assertWinner(con, true);
	}

	@Test
	@DisplayName("One discount per line, the line says its promotion as any other: id, code, name, percentage, PROMOTION")
	void answerOfAMemberPrice() {
		f.onItem(f.percent("PUB", PromotionScope.ITEM, 10), 1);
		Promotion mem = forMembers(f.onFamily(f.percent("MEM", PromotionScope.ITEM_FAMILY, 20), f1));
		mem.setName("Offre membres");
		PriceCalculateResponseDTO answer = price(1, 1, GOLD, null);
		assertEquals(mem.getId(), answer.getPromotionId());
		assertEquals("Offre membres", answer.getPromotionName());
		assertEquals("PROMOTION", answer.getSource());
		assertEquals(20.0, answer.getDiscountPercentage());
		assertNull(answer.getConventionId());
		assertNull(answer.getConvention());
		// F2: said a member price; everybody's price says nothing
		assertEquals(Boolean.TRUE, answer.getMemberPrice());
		assertEquals(Boolean.TRUE, only(cart(119.0, codes(), GOLD, null, line(1, 1, 100))).getMemberPrice());
		assertNull(price(1, 1, null, null).getMemberPrice());
	}

	@Test
	@DisplayName("Ties with both cards: public before member, member before convention, public before convention; money, not %")
	void ties() {
		Promotion pub = f.onItem(f.percent("PUB", PromotionScope.ITEM, 10), 1);
		Promotion mem = forMembers(f.onItem(f.percent("MEM", PromotionScope.ITEM, 10), 1));
		Promotion con = reserved(f.onItem(f.fixed("CON", PromotionScope.ITEM, 11.9), 1)); // 11.900, as 10 % of 119
		assertWinner(pub, false);
		pub.setActive(false);
		assertWinner(mem, false);
		mem.setActive(false);
		assertWinner(con, true);
		pub.setActive(true);
		assertWinner(pub, false);
	}

	@Test
	@DisplayName("The ticket discount: the same order and the same ties")
	void ticketDiscount() {
		Promotion pub = f.percent("PUB", PromotionScope.CART, 10);
		Promotion mem = forMembers(f.fixed("MEM", PromotionScope.CART, 20));
		Promotion con = reserved(f.fixed("CON", PromotionScope.CART, 20));
		CartCalculateResponseDTO cart = cart(119.0, codes(), GOLD, CARD, line(1, 1, 100));
		assertEquals(mem.getId(), cart.getPromotionId(), "member 20 = convention 20 > public 11.900");
		assertEquals(20.0, cart.getCartDiscountAmount());
		assertNull(cart.getConventionId());
		assertEquals(Boolean.TRUE, cart.getMemberPrice(), "F2");
		pub.setDiscountPercentage(null);
		pub.setBenefitType(mem.getBenefitType());
		pub.setDiscountAmount(20.0);
		assertEquals(pub.getId(), cart(119.0, codes(), GOLD, CARD, line(1, 1, 100)).getPromotionId(), "a tie of three");
		con.setDiscountAmount(21.0);
		cart = cart(119.0, codes(), GOLD, CARD, line(1, 1, 100));
		assertEquals(con.getId(), cart.getPromotionId());
		assertEquals(1L, cart.getConventionId());
		assertNull(cart.getMemberPrice());
		assertEquals(pub.getId(), cart(119.0, codes(), null, null, line(1, 1, 100)).getPromotionId());
	}

	// ─── Which member ────────────────────────────────────────────

	@Test
	@DisplayName("A promotion for Gold and Silver: those members; not a member without it, nor no member")
	void levelMatch() {
		Promotion mem = forMembers(f.onItem(f.percent("MEM", PromotionScope.ITEM, 20), 1), "K-GOLD", "K-SILVER");
		assertEquals(mem.getId(), price(1, 1, GOLD, null).getPromotionId());
		assertEquals(mem.getId(), price(1, 1, SILVER, null).getPromotionId());
		assertNull(price(1, 1, NO_LEVEL, null).getPromotionId(), "a member of balance 0 is at Bronze");
		assertNull(price(1, 1, null, null).getPromotionId());
		mem.setMemberLevelKeys("K-GOLD");
		assertNull(price(1, 1, SILVER, null).getPromotionId());
		mem.setMemberLevelKeys(null);
		assertEquals(mem.getId(), price(1, 1, NO_LEVEL, null).getPromotionId(), "every member");
	}

	@Test
	@DisplayName("The level named by the promotion deleted: nobody, never everybody; its other levels still match")
	void deletedLevel() {
		Promotion mem = forMembers(f.onItem(f.percent("MEM", PromotionScope.ITEM, 20), 1), "K-GOLD");
		program.getLevels().removeIf(level -> "K-GOLD".equals(level.getLevelKey()));
		for (Long id : new Long[] { GOLD, SILVER, NO_LEVEL, null }) {
			assertNull(price(1, 1, id, null).getPromotionId(), "member " + id);
			assertNull(only(cart(119.0, codes(), id, null, line(1, 1, 100))).getPromotionId(), "member " + id);
		}
		mem.setMemberLevelKeys("K-GOLD,K-SILVER");
		assertEquals(mem.getId(), price(1, 1, SILVER, null).getPromotionId());
		// a level created again with the same name has another key: not the one the promotion names
		program.getLevels().add(new LoyaltyProgramLevel("Gold", 1000, "K-GOLD-2"));
		assertNull(price(1, 1, GOLD, null).getPromotionId());
	}

	@Test
	@DisplayName("Levels switched off, or no programme: a promotion naming levels for nobody, one for every member as before")
	void levelsOff() {
		Promotion named = forMembers(f.onItem(f.percent("NAMED", PromotionScope.ITEM, 20), 1), "K-GOLD");
		Promotion every = forMembers(f.onItem(f.percent("EVERY", PromotionScope.ITEM, 20), 2));
		assertEquals(named.getId(), price(1, 1, GOLD, null).getPromotionId());
		program.setLevelsEnabled(false);
		assertNull(price(1, 1, GOLD, null).getPromotionId());
		assertEquals(every.getId(), price(2, 1, GOLD, null).getPromotionId());
		program = null;
		assertNull(price(1, 1, GOLD, null).getPromotionId());
		assertEquals(every.getId(), price(2, 1, GOLD, null).getPromotionId());
	}

	@Test
	@DisplayName("An inactive or unknown member, or the loyalty switched off: priced as without a member")
	void noMember() {
		f.onItem(f.percent("PUB", PromotionScope.ITEM, 5), 1);
		Promotion mem = forMembers(f.onItem(f.percent("MEM", PromotionScope.ITEM, 20), 1));
		String without = name(price(1, 1, null, null));
		assertEquals("PUB", without);
		assertEquals(without, name(price(1, 1, INACTIVE, null)));
		assertEquals(without, name(price(1, 1, UNKNOWN, null)));
		assertEquals(mem.getCode(), name(price(1, 1, GOLD, null)));
		loyaltyOn = false;
		assertEquals(without, name(price(1, 1, GOLD, null)));
	}

	@Test
	@DisplayName("A level renamed, its members still under the old name: the level of their balance, the promotion goes on")
	void renamedLevel() {
		Promotion mem = forMembers(f.onItem(f.percent("MEM", PromotionScope.ITEM, 20), 1), "K-GOLD");
		program.getLevels().get(2).setName("Or");
		assertEquals(mem.getId(), price(1, 1, GOLD, null).getPromotionId());
		assertNull(price(1, 1, SILVER, null).getPromotionId());
	}

	// ─── A convention's limit ────────────────────────────────────

	@Test
	@DisplayName("The convention's limit reached: the better of public and member, not the full price nor the public one")
	void limitReached() {
		Promotion pub = f.onItem(f.percent("PUB", PromotionScope.ITEM, 5), 1);
		Promotion mem = forMembers(f.onItem(f.percent("MEM", PromotionScope.ITEM, 10), 1));
		Promotion con = reserved(f.onItem(f.percent("CON", PromotionScope.ITEM, 30), 1));
		Promotion memCart = forMembers(f.fixed("MEM-CART", PromotionScope.CART, 10));
		reserved(f.fixed("CON-CART", PromotionScope.CART, 30));
		ms.setMaxUsesPerDay(1);
		assertWinner(con, true);
		usage.usesToday = 1;
		assertEquals(mem.getId(), price(1, 1, GOLD, CARD).getPromotionId());
		CartCalculateResponseDTO cart = cart(107.1, codes(), GOLD, CARD, line(1, 1, 100));
		assertEquals(ConventionLimitDTO.USES_PER_DAY_REACHED, cart.getConventionLimit().getCode());
		assertEquals(mem.getId(), only(cart).getPromotionId());
		assertEquals(memCart.getId(), cart.getPromotionId());
		assertEquals(10.0, cart.getCartDiscountAmount());
		assertNull(cart.getConventionId());
		pub.setDiscountPercentage(12.0);
		assertEquals(pub.getId(), price(1, 1, GOLD, CARD).getPromotionId());
	}

	@Test
	@DisplayName("Half of the convention's amount left: half way from the member's discount to the convention's, line and ticket")
	void limitCapped() {
		f.onItem(f.percent("PUB", PromotionScope.ITEM, 5), 1);
		forMembers(f.onItem(f.percent("MEM", PromotionScope.ITEM, 10), 1));
		reserved(f.onItem(f.percent("CON", PromotionScope.ITEM, 30), 1));
		ms.setMaxAmountPerMonth(1000.0);
		usage.amountThisMonth = 1000.0 - 83.3 / 2; // the convention price is 83.300
		CartCalculateResponseDTO cart = cart(119.0, codes(), GOLD, CARD, line(1, 1, 100));
		assertEquals(ConventionLimitDTO.AMOUNT_CAPPED, cart.getConventionLimit().getCode());
		assertEquals(23.8, only(cart).getDiscountAmount(), 0.0011, "11.900 + (35.700 - 11.900) / 2");

		f.promotions.clear();
		forMembers(f.fixed("MEM-CART", PromotionScope.CART, 10));
		reserved(f.fixed("CON-CART", PromotionScope.CART, 30));
		usage.amountThisMonth = 1000.0 - 89.0 / 2;
		cart = cart(119.0, codes(), GOLD, CARD, line(1, 1, 100));
		assertEquals(20.0, cart.getCartDiscountAmount(), 0.0011, "10 + (30 - 10) / 2");
	}

	// ─── Quantities, free pieces ─────────────────────────────────

	@Test
	@DisplayName("\"From 3 pieces\" for members: counted across the cart's lines as the public ones; the same two answers")
	void fromThreePieces() {
		Promotion mem = forMembers(f.onFamily(f.percent("MEM-3", PromotionScope.ITEM_FAMILY, 20), f1));
		mem.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		mem.setMinimumQuantity(3);
		CartItemDTO[] three = { line(1, 1, 100), line(2, 2, 50), line(3, 1, 40) };
		String asMember = f1Lines(cart(285.6, codes(), GOLD, null, three));
		assertEquals("1:MEM-3:true 2:MEM-3:true 3:null:false", asMember);
		PriceCalculateResponseDTO one = f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, codes(), Arrays.asList(three),
				null, GOLD);
		assertEquals(mem.getId(), one.getPromotionId());
		assertTrue(one.getAcrossLines());
		assertEquals("1:null:false 2:null:false 3:null:false",
				f1Lines(cart(226.1, codes(), GOLD, null, line(1, 1, 100), line(2, 1, 50), line(3, 1, 40))), "2 pieces");
		mem.setMemberOnly(null);
		assertEquals(asMember, f1Lines(cart(285.6, codes(), null, null, three)), "the same promotion for everybody");
	}

	@Test
	@DisplayName("A line a public free promotion takes, or \"buy A, get B\" reaches, keeps it: never the member price on top; 3.12.0 (A2): it leaves the free promotion for the member price when the cart then pays less")
	void freePiecesKept() {
		Promotion free = f.onItem(f.free("PUB-21", PromotionScope.ITEM, 2, 1), 1);
		Promotion cross = f.onItem(f.free("PUB-X", PromotionScope.ITEM, 1, 1), 2);
		cross.setGetItem(f.items.get(3L));
		Promotion mem = forMembers(f.percent("MEM", PromotionScope.ALL_ITEMS, 30));
		// 3 x 100 at "2+1": 200 to pay; the members' 30 % would leave 210
		CartCalculateResponseDTO cart = cart(464.1, codes(), GOLD, null, line(1, 3, 100), line(2, 1, 50), line(3, 1, 40));
		assertEquals(1, cart.getCrossProductAdjustments().size());
		assertEquals(free.getId(), cart.getLineResults().get(0).getPromotionId());
		assertEquals(1, cart.getLineResults().get(0).getFreeQuantity());
		assertEquals("MEM", name(cart.getLineResults().get(1)));
		assertEquals(cross.getId(), cart.getLineResults().get(2).getPromotionId());
		assertEquals(1, cart.getLineResults().get(2).getFreeQuantity());
		assertNull(cart.getLineResults().get(2).getDiscountPercentage());

		mem.setDiscountPercentage(50.0); // 50 % leaves 150: less than 200, the line leaves the "2+1"
		cart = cart(464.1, codes(), GOLD, null, line(1, 3, 100), line(2, 1, 50), line(3, 1, 40));
		assertEquals("MEM", name(cart.getLineResults().get(0)));
		assertEquals(50.0, cart.getLineResults().get(0).getDiscountPercentage());
		assertEquals(Boolean.TRUE, cart.getLineResults().get(0).getMemberPrice());
		assertTrue(cart.getLineResults().get(0).getFreeQuantity() == null || cart.getLineResults().get(0).getFreeQuantity() == 0);
		assertEquals(cross.getId(), cart.getLineResults().get(2).getPromotionId(), "the piece a \"buy A, get B\" gives stays free");
		assertEquals(1, cart.getLineResults().get(2).getFreeQuantity());
		cart = cart(464.1, codes(), null, null, line(1, 3, 100), line(2, 1, 50), line(3, 1, 40));
		assertEquals(free.getId(), cart.getLineResults().get(0).getPromotionId(), "without the member: the \"2+1\", as before");
		PriceCalculateResponseDTO alone = f.engine.calculateItemPrice(1L, BigDecimal.valueOf(3), null, codes(), null, null, GOLD);
		assertEquals("MEM", name(alone), "the line priced alone: the same rule");
	}

	@Test
	@DisplayName("A free-piece or \"buy A, get B\" promotion for members found in the data (refused at the save): given to nobody")
	void refusedKindsIgnored() {
		forMembers(f.onItem(f.free("MEM-21", PromotionScope.ITEM, 2, 1), 1));
		Promotion cross = forMembers(f.onItem(f.percent("MEM-X", PromotionScope.ITEM, 50), 2));
		cross.setGetItem(f.items.get(3L));
		CartCalculateResponseDTO cart = cart(464.1, codes(), GOLD, null, line(1, 3, 100), line(2, 1, 50), line(3, 1, 40));
		assertTrue(cart.getCrossProductAdjustments().isEmpty());
		assertTrue(cart.getLineResults().stream().allMatch(l -> l.getPromotionId() == null));
	}

	// ─── The promo code ──────────────────────────────────────────

	@Test
	@DisplayName("A members' promo code: valid with a member it is for; else RESERVED_TO_MEMBERS or RESERVED_TO_MEMBER_LEVELS")
	void promoCode() {
		Promotion mem = forMembers(f.onItem(f.percent("VIP", PromotionScope.ITEM, 20), 1), "K-GOLD");
		mem.setRequiresCode(true);
		Map<String, Object> valid = f.engine.validatePromoCode("VIP", null, GOLD);
		assertEquals(true, valid.get("valid"));
		assertNull(valid.get("reason"));
		assertEquals("RESERVED_TO_MEMBER_LEVELS", refusal("VIP", SILVER));
		for (Long id : new Long[] { null, INACTIVE, UNKNOWN }) {
			assertEquals("RESERVED_TO_MEMBERS", refusal("VIP", id), "member " + id);
		}
		program.setLevelsEnabled(false);
		assertEquals("RESERVED_TO_MEMBER_LEVELS", refusal("VIP", GOLD), "levels off");
		program.setLevelsEnabled(true);
		loyaltyOn = false;
		assertEquals("RESERVED_TO_MEMBERS", refusal("VIP", GOLD), "loyalty off");
		loyaltyOn = true;
		mem.setActive(false);
		assertEquals("INACTIVE", refusal("VIP", GOLD), "the reasons of before first");
	}

	@Test
	@DisplayName("The code typed and the member: the price; the code alone, or the member alone: nothing")
	void promoCodePrice() {
		Promotion mem = forMembers(f.onItem(f.percent("VIP", PromotionScope.ITEM, 20), 1));
		mem.setRequiresCode(true);
		assertEquals(mem.getId(), only(cart(119.0, codes("VIP"), GOLD, null, line(1, 1, 100))).getPromotionId());
		assertNull(only(cart(119.0, codes("VIP"), null, null, line(1, 1, 100))).getPromotionId());
		assertNull(only(cart(119.0, codes(), GOLD, null, line(1, 1, 100))).getPromotionId());
	}

	// ─── The points ──────────────────────────────────────────────

	@Test
	@DisplayName("\"No points on promoted items\": a line at a member price earns nothing; a member ticket discount, the whole ticket")
	void pointsRule() {
		forMembers(f.onItem(f.percent("MEM", PromotionScope.ITEM, 20), 1));
		CartCalculateResponseDTO cart = cart(178.5, codes(), GOLD, null, line(1, 1, 100), line(2, 1, 50));
		List<SalesLine> lines = new ArrayList<>();
		for (PriceCalculateResponseDTO answer : cart.getLineResults()) { // as the till saves them
			SalesLine line = new SalesLine();
			line.setItem(f.items.get(answer.getItemId()));
			line.setDiscountSource(answer.getSource());
			line.setDiscountPercentage(answer.getDiscountPercentage());
			line.setLineTotalIncludingVat(50.0);
			lines.add(line);
		}
		program.setPromotionLinesEarnPoints(false);
		LoyaltyEligibility.Result result = LoyaltyEligibility.mark(program, new SalesHeader(), lines);
		assertEquals(Arrays.asList(lines.get(0)), result.marked());
		assertEquals(0.5, result.ratio());

		forMembers(f.fixed("MEM-CART", PromotionScope.CART, 10));
		SalesHeader header = new SalesHeader();
		header.setDiscountAmount(cart(178.5, codes(), GOLD, null, line(1, 1, 100), line(2, 1, 50)).getCartDiscountAmount());
		assertEquals(0.0, LoyaltyEligibility.mark(program, header, lines).ratio());
	}

	// ─── Identical to before ─────────────────────────────────────

	@Test
	@DisplayName("Proof: no member on the ticket, promotions for members in the data: every recorded answer, no member read")
	void identicalWithoutMember() throws Exception {
		assertIdentical(true, null, "no member");
		assertEquals(0, membersRead);
	}

	@Test
	@DisplayName("Proof: a member on the ticket, no promotion for members (or only inactive, ended, to come): every recorded answer")
	void identicalWithoutMemberPromotion() throws Exception {
		assertIdentical(false, GOLD, "a member, no active promotion for members");
		assertEquals(0, membersRead, "one count, the member not read");
	}

	@Test
	@DisplayName("Proof: promotions for members in the data, the member inactive, unknown, or the loyalty off: every recorded answer")
	void identicalForNoActiveMember() throws Exception {
		assertIdentical(true, INACTIVE, "inactive");
		assertIdentical(true, UNKNOWN, "unknown");
		loyaltyOn = false;
		assertIdentical(true, GOLD, "loyalty off");
		loyaltyOn = true;
		// the data is not at fault: the same promotions do change an active member's answers
		PromotionEngineFixture g = PromotionEngineGoldenTest.fixture();
		g.inject("memberPromotions", memberPromotions());
		promotionsForMembers(g, true);
		assertNotEquals(recorded(), PromotionEngineGoldenTest.json(publicAnswers(g, GOLD)));
	}

	/** The two recorded sets (a ticket without a card, then with one at each limit state), this member sent. */
	private void assertIdentical(boolean active, Long memberId, String why) throws Exception {
		PromotionEngineFixture g = PromotionEngineGoldenTest.fixture();
		g.inject("memberPromotions", memberPromotions());
		promotionsForMembers(g, active);
		assertEquals(recorded(), PromotionEngineGoldenTest.json(publicAnswers(g, memberId)), why);

		PromotionEngineConventionGoldenTest.Data data = new PromotionEngineConventionGoldenTest.Data();
		data.f.inject("memberPromotions", memberPromotions());
		promotionsForMembers(data.f, active);
		PromotionCalculationService engine = data.f.engine;
		PromotionEngineConventionGoldenTest.Calls calls = new PromotionEngineConventionGoldenTest.Calls() {
			@Override
			public Object price(long itemId, int quantity, List<String> codes, List<CartItemDTO> cart, String card) {
				return engine.calculateItemPrice(itemId, BigDecimal.valueOf(quantity), null, codes, cart, card, memberId);
			}

			@Override
			public Object cart(double total, List<CartItemDTO> cart, List<String> codes, String card) {
				return engine.calculateCartPromotion(total, cart, codes, null, card, memberId);
			}

			@Override
			public Object promoCode(String code, String card) {
				return engine.validatePromoCode(code, card, memberId);
			}
		};
		assertEquals(PromotionEngineConventionGoldenTest.recorded(),
				PromotionEngineGoldenTest.json(PromotionEngineConventionGoldenTest.answers(data, calls)), why + ", a card");
	}

	/** Strong promotions for members at every scope; active: they apply today, else inactive, ended or to come. */
	private static void promotionsForMembers(PromotionEngineFixture g, boolean active) {
		List<Promotion> added = Arrays.asList(forMembers(g.onItem(g.percent("M-A90", PromotionScope.ITEM, 90), 1)),
				forMembers(g.percent("M-ALL70", PromotionScope.ALL_ITEMS, 70)),
				forMembers(g.fixed("M-CART99", PromotionScope.CART, 99)),
				forMembers(g.onItem(g.percent("M-GOLD80", PromotionScope.ITEM, 80), 2), "K-GOLD"));
		for (int i = 0; i < added.size(); i++) {
			added.get(i).setPriority(99);
			if (!active && i % 3 == 0) {
				added.get(i).setActive(false);
			} else if (!active && i % 3 == 1) {
				added.get(i).setEndDate(TODAY.minusDays(1));
			} else if (!active) {
				added.get(i).setStartDate(TODAY.plusDays(1));
			}
		}
	}

	/** The calls of PromotionEngineGoldenTest.answers, the same names and order, with a member. */
	private static Map<String, Object> publicAnswers(PromotionEngineFixture g, Long member) {
		PromotionCalculationService engine = g.engine;
		List<CartItemDTO> cart = PromotionEngineGoldenTest.CART;
		List<CartItemDTO> free = PromotionEngineGoldenTest.CART_FREE;
		Map<String, Object> out = new LinkedHashMap<>();
		for (long id = 1; id <= 10; id++) {
			for (int qty : new int[] { 1, 3 }) {
				BigDecimal quantity = BigDecimal.valueOf(qty);
				out.put("alone/" + id + "x" + qty, engine.calculateItemPrice(id, quantity, null, codes(), null, null, member));
				out.put("alone-codes/" + id + "x" + qty,
						engine.calculateItemPrice(id, quantity, null, codes("H20", "CART8"), null, null, member));
			}
			out.put("in-cart/" + id, engine.calculateItemPrice(id, BigDecimal.valueOf(2), null, codes(), cart, null, member));
			out.put("in-free-cart/" + id, engine.calculateItemPrice(id, BigDecimal.ONE, null, codes(), free, null, member));
		}
		out.put("cart", engine.calculateCartPromotion(495.0, cart, codes(), null, null, member));
		out.put("cart-codes", engine.calculateCartPromotion(495.0, cart, codes("CART8", "H20"), null, null, member));
		out.put("cart-free", engine.calculateCartPromotion(450.0, free, codes(), null, null, member));
		out.put("cart-small", engine.calculateCartPromotion(60.0, Arrays.asList(line(2, 1, 50), line(7, 1, 10)), codes(), null,
				null, member));
		out.put("cart-one-item", engine.calculateCartPromotion(300.0, Arrays.asList(line(3, 3, 30)), codes(), null, null,
				member));
		out.put("cart-only-pass", engine.calculateCartPromotion(495.0, cart, codes()));
		for (String code : new String[] { "H20", "CART8", "P-A10", "NOPE", " " }) {
			out.put("promo-code/" + code, engine.validatePromoCode(code, null, member));
		}
		return out;
	}

	private static String recorded() throws Exception {
		return new String(Files.readAllBytes(PromotionEngineGoldenTest.GOLDEN), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	// ─── Helpers ─────────────────────────────────────────────────

	private void member(long id, String level, int points, boolean active) {
		LoyaltyMember member = new LoyaltyMember();
		member.setId(id);
		member.setLevelName(level);
		member.setLoyaltyPoints(points);
		member.setActive(active);
		members.put(id, member);
	}

	private MemberPromotions memberPromotions() {
		return new MemberPromotions(id -> {
			membersRead++;
			return members.get(id);
		}, () -> program, () -> loyaltyOn);
	}

	private static Promotion forMembers(Promotion p, String... levelKeys) {
		p.setMemberOnly(true);
		p.setMemberLevelKeys(levelKeys.length == 0 ? null : String.join(",", levelKeys));
		return p;
	}

	private static Promotion reserved(Promotion p) {
		p.setConventionId(1L);
		return p;
	}

	private PriceCalculateResponseDTO price(long itemId, int quantity, Long member, String card) {
		return f.engine.calculateItemPrice(itemId, BigDecimal.valueOf(quantity), null, codes(), null, card, member);
	}

	private CartCalculateResponseDTO cart(double total, List<String> codes, Long member, String card, CartItemDTO... lines) {
		return f.engine.calculateCartPromotion(total, Arrays.asList(lines), codes, null, card, member);
	}

	private static PriceCalculateResponseDTO only(CartCalculateResponseDTO cart) {
		assertEquals(1, cart.getLineResults().size());
		return cart.getLineResults().get(0);
	}

	/** Item 1 with the Gold member and the card: priced alone, in a cart of one item and in one of two. */
	private void assertWinner(Promotion winner, boolean convention) {
		PriceCalculateResponseDTO[] answers = { price(1, 1, GOLD, CARD),
				only(cart(119.0, codes(), GOLD, CARD, line(1, 1, 100))),
				cart(166.6, codes(), GOLD, CARD, line(1, 1, 100), line(3, 1, 40)).getLineResults().get(0),
				f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, codes(),
						Arrays.asList(line(1, 1, 100), line(3, 1, 40)), CARD, GOLD) };
		for (PriceCalculateResponseDTO answer : answers) {
			assertEquals(winner.getId(), answer.getPromotionId(), winner.getCode());
			assertEquals(convention ? Long.valueOf(1) : null, answer.getConventionId());
			assertFalse(Boolean.TRUE.equals(answer.getAcrossLines()));
		}
	}

	private static String name(PriceCalculateResponseDTO answer) {
		return answer.getPromotionName();
	}

	private static String f1Lines(CartCalculateResponseDTO cart) {
		StringBuilder out = new StringBuilder();
		cart.getLineResults().forEach(l -> out.append(out.length() == 0 ? "" : " ").append(l.getItemId()).append(':')
				.append(l.getPromotionName()).append(':').append(l.getAcrossLines()));
		return out.toString();
	}

	private Object refusal(String code, Long member) {
		Map<String, Object> answer = f.engine.validatePromoCode(code, null, member);
		assertEquals(false, answer.get("valid"));
		return answer.get("reason");
	}
}
