package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.service.PromotionCalculationService.Cart;
import com.digithink.zsretail.store.service.PromotionCalculationService.CartLine;
import com.digithink.zsretail.store.service.PromotionCalculationService.ConventionRun;
import com.digithink.zsretail.store.service.PromotionCalculationService.OtherRuns;
import com.digithink.zsretail.store.service.PromotionCalculationService.Others;
import com.digithink.zsretail.store.service.PromotionLinePrice.ItemPromotions;
import com.digithink.zsretail.store.service.PromotionReads.Reads;

/**
 * 3.12.0, topic 3 (A2): the member's and the convention's runs without the lines a free promotion keeps. The search asks them
 * for many sets of lines; most are answered from the runs with every line in them (OtherRuns.sameWithout). Drawn carts: what
 * is answered that way is what the runs themselves find, line by line.
 */
class PromotionOtherRunsTest {

	private final ItemFamily family = PromotionEngineFixture.family(1, "F1");

	@Test
	@DisplayName("The runs without some lines, answered from the runs with every line: the same promotions as the runs themselves, on 400 drawn carts")
	void sameAsTheRunsThemselves() throws Exception {
		Random random = new Random(71);
		double[] prices = { 20, 40, 100, 100, 150 };
		PromotionScope[] scopes = { PromotionScope.ITEM, PromotionScope.ITEM_GROUP, PromotionScope.ITEM_GROUP, PromotionScope.ITEM_FAMILY,
				PromotionScope.ALL_ITEMS };
		int answered = 0, run = 0;
		for (int n = 0; n < 400; n++) {
			PromotionEngineFixture f = new PromotionEngineFixture();
			int items = 3 + random.nextInt(6);
			for (long id = 1; id <= items; id++) {
				Item item = f.item(id, family, prices[random.nextInt(5)]);
				item.setDefaultVAT(0);
				item.setNavItemNo(random.nextBoolean() ? "NA" : "NB");
			}
			memberAndCard(f);
			for (int p = 2 + random.nextInt(4); p > 0; p--) {
				PromotionScope scope = scopes[random.nextInt(5)];
				Promotion drawn = random.nextBoolean() ? f.percent("P" + p, scope, 10.0 * (1 + random.nextInt(6)))
						: f.fixed("P" + p, scope, 10.0 * (1 + random.nextInt(6)));
				drawn.setPriority(random.nextInt(4) > 0 ? 0 : 1);
				drawn.setPromotionType(PromotionType.QUANTITY_PROMOTION);
				drawn.setMinimumQuantity(1 + random.nextInt(5));
				if (scope == PromotionScope.ITEM) {
					f.onItem(drawn, 1 + random.nextInt(items));
				} else if (scope == PromotionScope.ITEM_GROUP) {
					for (long id = 1; id <= items; id++) {
						if (random.nextInt(3) > 0) {
							f.onGroup(drawn, id);
						}
					}
				} else if (scope == PromotionScope.ITEM_FAMILY) {
					f.onFamily(drawn, family);
				}
				if (random.nextInt(3) > 0) {
					drawn.setMemberOnly(true);
				} else {
					drawn.setConventionId(9L);
				}
			}
			List<CartItemDTO> sent = new ArrayList<>();
			for (long id = 1; id <= items; id++) {
				sent.add(new CartItemDTO(id, BigDecimal.valueOf(1 + random.nextInt(3)), null));
			}
			if (random.nextInt(3) == 0) {
				sent.add(new CartItemDTO(1L + random.nextInt(items), BigDecimal.valueOf(1 + random.nextInt(3)), null));
			}
			PromotionCalculationService engine = f.engine;
			Reads reads = engine.reading.reads(() -> engine.reading.resolveCustomer(null));
			List<CartLine> lines = engine.cartLines(sent, null, null, reads);
			Predicate<Promotion> member = engine.memberPoolOf(1L, reads.today);
			ConventionRun convention = engine.conventionOf("C-9", reads.today).withoutLimit();
			Cart cart = new Cart(lines, codes(), PromotionRules.PUBLIC, reads, List.of(), new Others(member, convention));
			Map<Set<CartLine>, OtherRuns> known = new HashMap<>();
			for (int k = 0; k < 8; k++) {
				Set<CartLine> kept = lines.stream().filter(line -> random.nextInt(3) == 0).collect(Collectors.toSet());
				if (kept.isEmpty() || known.containsKey(kept)) {
					continue;
				}
				OtherRuns asked = engine.otherRuns(cart, kept, member, convention, known, false);
				OtherRuns itself = engine.otherRuns(cart, kept, member, convention, new HashMap<>(), true);
				assertEquals(said(itself, lines), said(asked, lines), "cart " + n + ", without the lines "
						+ kept.stream().map(lines::indexOf).sorted().collect(Collectors.toList()) + " of " + sent.stream()
								.map(l -> l.getQuantity() + " x I" + l.getItemId()).collect(Collectors.joining(", "))
						+ "; " + f.promotions.stream().map(p -> p.getId() + " " + p.getScope() + " pr" + p.getPriority() + " from "
								+ p.getMinimumQuantity() + (Promotion.isForMembers(p) ? " MEMBER" : " CONVENTION")
								+ p.getGroupItems().stream().map(i -> " I" + i.getId()).sorted().collect(Collectors.joining())
								+ (p.getItem() != null ? " I" + p.getItem().getId() : "")).collect(Collectors.joining("; ")));
				if (asked.same) {
					answered++;
				} else {
					run++;
				}
			}
		}
		System.out.println("OTHER RUNS answered from the runs with every line " + answered + ", run again " + run);
		assertTrue(answered > 500 && run > 200, answered + ", " + run);
	}

	@Test
	@DisplayName("8 lines of 8 families in a \"2+1\" on their group, the members' 15 % then 40 % on every item: the queries of before, 19")
	void noQueryMore() throws Exception {
		PromotionEngineFixture f = new PromotionEngineFixture();
		memberAndCard(f);
		Promotion free = f.free("2+1", PromotionScope.ITEM_GROUP, 2, 1);
		List<CartItemDTO> sent = new ArrayList<>();
		for (long id = 1; id <= 8; id++) {
			f.item(id, PromotionEngineFixture.family(id, "F" + id), 100).setDefaultVAT(0);
			f.onGroup(free, id);
			sent.add(new CartItemDTO(id, BigDecimal.valueOf(3), null));
		}
		Promotion members = f.percent("members", PromotionScope.ALL_ITEMS, 15);
		members.setMemberOnly(true);
		for (double percentage : new double[] { 15, 40 }) { // 15 %: the "2+1" stays (200 a line against 255); 40 %: every line leaves it (180)
			members.setDiscountPercentage(percentage);
			f.calls.clear();
			List<com.digithink.zsretail.store.dto.PriceCalculateResponseDTO> lines = f.engine
					.calculateCartPromotion(2400.0, sent, codes(), null, null, 1L).getLineResults();
			for (com.digithink.zsretail.store.dto.PriceCalculateResponseDTO line : lines) {
				assertEquals(percentage == 15 ? free.getId() : members.getId(), line.getPromotionId(), "at " + percentage + " %");
			}
			assertEquals(19, f.calls.values().stream().mapToInt(Integer::intValue).sum(), "at " + percentage + " %: " + new java.util.TreeMap<>(f.calls));
		}
	}

	/** Per line, in each run: its promotion, those tied with it and the others of its level; "-" for a line the run does not hold. */
	private static String said(OtherRuns runs, List<CartLine> lines) {
		StringBuilder said = new StringBuilder();
		for (Map<CartLine, ItemPromotions> run : List.of(runs.member, runs.convention)) {
			for (CartLine line : lines) {
				ItemPromotions found = run.get(line);
				said.append(found == null ? "-" : (found.applied == null ? "none" : found.applied.getId()) + " tied " + ids(found.tied)
						+ " others " + ids(found.others) + " left " + ids(found.left) + (found.freeHint == null ? "" : " hint")).append("; ");
			}
			said.append(" | ");
		}
		return said.toString();
	}

	private static List<Long> ids(List<Promotion> promotions) {
		return promotions.stream().map(Promotion::getId).sorted().collect(Collectors.toList());
	}

	/** The member 1 and the card C-9 of a convention without limits. */
	private static void memberAndCard(PromotionEngineFixture f) throws Exception {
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
}
