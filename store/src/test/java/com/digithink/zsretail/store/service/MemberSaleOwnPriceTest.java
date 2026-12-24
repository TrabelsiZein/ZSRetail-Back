package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO.SaleLineDTO;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;

/**
 * 3.12.0 (ZEN, topic 2, from the review): the engine's own price of a drawn cart, sent as the till sends it with the promo codes
 * typed, is never refused by the check of the member prices: at a sale and on hold, the line totals rounded or not.
 */
class MemberSaleOwnPriceTest {

	private final ItemFamily family = PromotionEngineFixture.family(1, "F1");
	private PromotionEngineFixture f;
	private MemberSaleCheck check;

	private void fixture() throws Exception {
		f = new PromotionEngineFixture();
		LoyaltyMember m = new LoyaltyMember();
		m.setId(1L);
		m.setActive(true);
		MemberPromotions members = new MemberPromotions(id -> m, LoyaltyProgram::new, () -> true);
		f.inject("memberPromotions", members);
		check = new MemberSaleCheck(PromotionEngineFixture.stub(PromotionRepository.class,
				(method, a) -> "findById".equals(method) ? f.promotions.stream().filter(p -> p.getId().equals(a[0])).findFirst()
						: PromotionEngineFixture.UNHANDLED),
				members, f.engine, PromotionEngineFixture.stub(SalesLineRepository.class, (method, a) -> PromotionEngineFixture.UNHANDLED));
	}

	private static CartItemDTO line(long id, double quantity) {
		return new CartItemDTO(id, new BigDecimal(String.valueOf(quantity)).stripTrailingZeros(), null);
	}

	private Promotion draw(Random random, int items, boolean cross, boolean withCodes) {
		PromotionScope[] scopes = { PromotionScope.ITEM, PromotionScope.ITEM_GROUP, PromotionScope.ITEM_GROUP, PromotionScope.ITEM_FAMILY,
				PromotionScope.ALL_ITEMS };
		PromotionBenefitType[] benefits = { PromotionBenefitType.FREE_QUANTITY, PromotionBenefitType.FREE_QUANTITY,
				PromotionBenefitType.PERCENTAGE_DISCOUNT, PromotionBenefitType.FIXED_DISCOUNT };
		PromotionScope scope = scopes[random.nextInt(5)];
		Promotion p = f.promotion("P" + f.promotions.size(), scope);
		p.setPriority(random.nextInt(5) == 0 ? 1 : 0);
		p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		p.setBenefitType(benefits[random.nextInt(4)]);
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
		}
		if (withCodes && random.nextInt(3) == 0) {
			p.setRequiresCode(true);
		}
		return p;
	}

	private String cart(List<CartItemDTO> lines) {
		return lines.stream().map(l -> l.getQuantity().toPlainString() + " x I" + l.getItemId() + " at "
				+ f.items.get(l.getItemId()).getUnitPrice() + " vat " + f.items.get(l.getItemId()).getDefaultVAT() + " "
				+ f.items.get(l.getItemId()).getNavItemNo()
				+ f.itemDiscounts.stream().filter(d -> d.getCode().equals("I" + l.getItemId()))
						.map(d -> " own " + d.getPercentage()).collect(Collectors.joining())
				+ (f.erpDiscount.containsKey(l.getItemId()) ? " erp " + f.erpDiscount.get(l.getItemId()) : ""))
				.collect(Collectors.joining(", ")) + "; "
				+ f.promotions.stream().map(p -> p.getId() + " " + p.getScope() + " pr" + p.getPriority() + " "
						+ (Boolean.TRUE.equals(p.getMemberOnly()) ? "MEMBER " : "") + (Boolean.TRUE.equals(p.getRequiresCode()) ? "CODE " : "")
						+ p.getMinimumQuantity() + "->" + (p.getFreeQuantity() != null ? p.getFreeQuantity() + " free"
								: p.getDiscountPercentage() != null ? p.getDiscountPercentage() + " %" : p.getDiscountAmount() + " off")
						+ (p.getMinimumAmount() != null ? " from " + p.getMinimumAmount() : "")
						+ (p.getItem() != null ? " I" + p.getItem().getId() : "")
						+ p.getGroupItems().stream().map(i -> " I" + i.getId()).sorted().collect(Collectors.joining())
						+ (p.getGetItem() != null ? " gives I" + p.getGetItem().getId() : "")
						+ (p.getGetNavItemNo() != null ? " gives " + p.getGetNavItemNo() : "")).collect(Collectors.joining("; "));
	}

	/** The request as the till builds it from the cart pass: paying, the free pieces apart; on hold, in the quantity. */
	private ProcessSaleRequestDTO request(CartCalculateResponseDTO answer, List<CartItemDTO> lines, List<String> codes,
			boolean paying, boolean rounded) {
		ProcessSaleRequestDTO request = new ProcessSaleRequestDTO();
		request.setLoyaltyMemberId(1L);
		request.setAppliedCodes(codes);
		List<SaleLineDTO> sent = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			PriceCalculateResponseDTO r = answer.getLineResults().get(i);
			Item item = f.items.get(lines.get(i).getItemId());
			int free = r.getFreeQuantity() != null ? r.getFreeQuantity() : 0;
			BigDecimal quantity = lines.get(i).getQuantity();
			SaleLineDTO line = new SaleLineDTO();
			line.setItemId(item.getId());
			line.setQuantity(paying ? quantity.subtract(BigDecimal.valueOf(free)) : quantity);
			line.setUnitPrice(r.getUnitPrice());
			line.setVatPercent(item.getDefaultVAT());
			line.setDiscountPercentage(r.getDiscountPercentage());
			line.setDiscountAmount(r.getDiscountAmount());
			line.setFreeQuantity(free > 0 ? free : null);
			boolean has = r.getDiscountPercentage() != null && r.getDiscountPercentage() > 0
					|| r.getDiscountAmount() != null && r.getDiscountAmount() > 0 || free > 0;
			line.setDiscountSource(has ? r.getSource() : null);
			line.setPromotionId(r.getPromotionId());
			double total = PromotionCalculationService.paidTtc(r, item, quantity);
			line.setLineTotalIncludingVat(rounded ? Quantities.roundAmount(total) : total);
			sent.add(line);
		}
		request.setLines(sent);
		if (answer.getPromotionId() != null && answer.getCartDiscountAmount() != null && answer.getCartDiscountAmount() > 0) {
			request.setDiscountSource("PROMOTION");
			request.setPromotionId(answer.getPromotionId());
			request.setDiscountAmount(answer.getCartDiscountAmount());
			request.setDiscountPercentage(answer.getDiscountPercentage());
		}
		return request;
	}

	/** The carts with a member price. */
	private int run(long seed, int carts, boolean withCodes, boolean erpDiscounts, List<String> refused) throws Exception {
		Random random = new Random(seed);
		double[] prices = { 20, 40, 40, 100, 150, 33.45 };
		int memberTickets = 0;
		for (int n = 0; n < carts; n++) {
			fixture();
			int items = 3 + random.nextInt(5);
			for (long id = 1; id <= items; id++) {
				Item item = f.item(id, family, prices[random.nextInt(6)]);
				item.setDefaultVAT(random.nextInt(3) == 0 ? 7 : 19);
				item.setNavItemNo(random.nextBoolean() ? "NA" : "NB");
				int own = random.nextInt(6);
				if (own < 2) {
					if (erpDiscounts) {
						f.erpDiscount.put(id, 15.0);
					} else {
						f.itemDiscount("I" + id, 5 * (1 + random.nextInt(12)));
					}
				}
			}
			for (int p = 2 + random.nextInt(6); p > 0; p--) {
				Promotion drawn = draw(random, items, random.nextInt(3) == 0, withCodes);
				if (random.nextInt(3) == 0 && drawn.getGetItem() == null && drawn.getGetNavItemNo() == null
						&& drawn.getBenefitType() != PromotionBenefitType.FREE_QUANTITY) {
					drawn.setMemberOnly(true);
				}
			}
			for (int p = random.nextInt(3); p > 0; p--) { // ticket promotions, some for members
				Promotion ticket = f.promotion("T" + f.promotions.size(), PromotionScope.CART);
				ticket.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
				if (random.nextBoolean()) {
					ticket.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
					ticket.setDiscountPercentage(5.0 * (1 + random.nextInt(6)));
				} else {
					ticket.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
					ticket.setDiscountAmount(10.0 * (1 + random.nextInt(4)));
				}
				if (random.nextBoolean()) {
					ticket.setMinimumAmount(100.0 * (1 + random.nextInt(3)));
				}
				ticket.setMemberOnly(random.nextBoolean());
				if (withCodes && random.nextInt(3) == 0) {
					ticket.setRequiresCode(true);
				}
			}
			List<CartItemDTO> lines = new ArrayList<>();
			for (long id = 1; id <= items; id++) {
				lines.add(line(id, random.nextInt(8) == 0 ? 0.5 : 1 + random.nextInt(4)));
			}
			for (int twice = random.nextInt(2); twice > 0; twice--) {
				lines.add(line(1 + random.nextInt(items), 1 + random.nextInt(4)));
			}
			Collections.shuffle(lines, random);
			List<String> codes = f.promotions.stream().filter(p -> Boolean.TRUE.equals(p.getRequiresCode())).map(Promotion::getCode)
					.collect(Collectors.toList());
			// the till: the lines first, then the ticket promotion on their total (the stamp taken out by the controller)
			CartCalculateResponseDTO first = f.engine.calculateCartPromotion(null, lines, codes, null, null, 1L);
			double goods = 0;
			for (int i = 0; i < lines.size(); i++) {
				goods += PromotionCalculationService.paidTtc(first.getLineResults().get(i), f.items.get(lines.get(i).getItemId()),
						lines.get(i).getQuantity());
			}
			CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(Quantities.roundAmount(goods), lines, codes, null, null, 1L);
			boolean member = answer.getLineResults().stream().anyMatch(r -> Boolean.TRUE.equals(r.getMemberPrice()))
					|| Boolean.TRUE.equals(answer.getMemberPrice());
			memberTickets += member ? 1 : 0;
			for (int shape = 0; shape < 4; shape++) {
				boolean paying = shape < 2;
				ProcessSaleRequestDTO request = request(answer, lines, codes, paying, shape % 2 == 0);
				try {
					check.check(request, paying, null, null);
				} catch (RuntimeException e) {
					refused.add((paying ? "pay" : "hold") + " cart " + n + ": " + e.getMessage() + " | codes " + codes + " | "
							+ cart(lines));
					break;
				}
			}
		}
		return memberTickets;
	}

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

	@Test
	@DisplayName("1,200 drawn carts with a member, half with promo codes, some with ERP discounts: their own price is never refused")
	void ownPriceNeverRefused() throws Exception {
		List<String> refused = new ArrayList<>();
		int members = run(21, 350, false, false, refused) + run(22, 250, false, true, refused) + run(23, 600, true, false, refused);
		assertTrue(members > 400, "carts with a member price: " + members);
		assertEquals("", refused.stream().sorted(Comparator.comparingInt(String::length)).limit(3).collect(Collectors.joining("\n")),
				refused.size() + " refused");
	}
}
