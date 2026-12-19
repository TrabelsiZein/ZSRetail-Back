package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.service.ConventionLimitsPriceTest.ScriptedUsage;

/**
 * 3.10.0, promotions for loyalty members: the engine's answers to a ticket WITH a convention card, recorded before the
 * member run (step B3) was written (promotion-engine-convention-golden.json, with -Dgolden.write=true), as
 * PromotionEngineGoldenTest does for a ticket without one: the same 10 items and 13 public promotions, plus promotions
 * reserved to a convention (item, family, "from 3 pieces", a promo code, two ticket discounts); without a limit, within
 * one, with less left than the convention gives (the proportional cap) and with the limit reached.
 */
class PromotionEngineConventionGoldenTest {

	static final Path GOLDEN = Paths.get("src/test/resources/promotion-engine-convention-golden.json");
	static final String CARD = "MS-0001";

	private static final LocalDate TODAY = LocalDate.now();

	/** The engine's three calls, so that the same scenarios run with other arguments. */
	interface Calls {

		Object price(long itemId, int quantity, List<String> codes, List<CartItemDTO> cart, String card);

		Object cart(double total, List<CartItemDTO> cart, List<String> codes, String card);

		Object promoCode(String code, String card);
	}

	static Calls calls(PromotionCalculationService engine) {
		return new Calls() {
			@Override
			public Object price(long itemId, int quantity, List<String> codes, List<CartItemDTO> cart, String card) {
				return engine.calculateItemPrice(itemId, BigDecimal.valueOf(quantity), null, codes, cart, card);
			}

			@Override
			public Object cart(double total, List<CartItemDTO> cart, List<String> codes, String card) {
				return engine.calculateCartPromotion(total, cart, codes, null, card);
			}

			@Override
			public Object promoCode(String code, String card) {
				return engine.validatePromoCode(code, card);
			}
		};
	}

	/** The data set of PromotionEngineGoldenTest, the convention's promotions and its card's limit state. */
	static final class Data {

		final PromotionEngineFixture f;
		final Convention convention = new Convention();
		final ScriptedUsage usage = new ScriptedUsage();

		Data() throws Exception {
			f = PromotionEngineGoldenTest.fixture();
			convention.setId(1L);
			convention.setCode("MIN-SANTE");
			convention.setName("Convention MIN-SANTE");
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
							(method, a) -> "findById".equals(method) ? Optional.of(convention)
									: PromotionEngineFixture.UNHANDLED),
					() -> true, () -> TODAY));
			f.inject("conventionUsage", usage);
			reserve(f.onItem(f.percent("R-A8", PromotionScope.ITEM, 8), 1)); // less than the public 10 %
			reserve(f.onItem(f.percent("R-D15", PromotionScope.ITEM, 15), 4));
			reserve(f.onFamily(f.percent("R-F1-7", PromotionScope.ITEM_FAMILY, 7), f.items.get(2L).getItemFamily()));
			Promotion from3 = reserve(f.onFamily(f.percent("R-F3-20", PromotionScope.ITEM_FAMILY, 20),
					f.items.get(6L).getItemFamily()));
			from3.setPromotionType(PromotionType.QUANTITY_PROMOTION);
			from3.setMinimumQuantity(3);
			reserve(f.onItem(f.percent("R-H30", PromotionScope.ITEM, 30), 8)).setRequiresCode(true);
			reserve(f.percent("R-CART6", PromotionScope.CART, 6)).setMinimumAmount(400.0);
			reserve(f.fixed("R-CART30", PromotionScope.CART, 30)).setRequiresCode(true);
		}

		private static Promotion reserve(Promotion p) {
			p.setConventionId(1L);
			return p;
		}
	}

	/** Every scenario, its name first: the card's limit states, the calls of PromotionEngineGoldenTest. */
	static Map<String, Object> answers(Data data, Calls calls) {
		Map<String, Object> out = new LinkedHashMap<>();
		pass(out, "no-limit/", calls);
		data.convention.setMaxAmountPerMonth(1000.0);
		pass(out, "within/", calls);
		data.usage.amountThisMonth = 900.0;
		pass(out, "capped/", calls);
		data.usage.amountThisMonth = 1000.0;
		pass(out, "reached/", calls);
		data.convention.setMaxAmountPerMonth(null);
		data.usage.amountThisMonth = 0.0;
		return out;
	}

	private static void pass(Map<String, Object> out, String name, Calls calls) {
		for (long id = 1; id <= 10; id++) {
			for (int quantity : new int[] { 1, 3 }) {
				out.put(name + "alone/" + id + "x" + quantity, calls.price(id, quantity, codes(), null, CARD));
				out.put(name + "alone-codes/" + id + "x" + quantity,
						calls.price(id, quantity, codes("H20", "R-H30"), null, CARD));
			}
			out.put(name + "in-cart/" + id, calls.price(id, 2, codes(), PromotionEngineGoldenTest.CART, CARD));
			out.put(name + "in-free-cart/" + id, calls.price(id, 1, codes(), PromotionEngineGoldenTest.CART_FREE, CARD));
		}
		out.put(name + "cart", calls.cart(495.0, PromotionEngineGoldenTest.CART, codes(), CARD));
		out.put(name + "cart-codes", calls.cart(495.0, PromotionEngineGoldenTest.CART, codes("CART8", "R-H30", "R-CART30"),
				CARD));
		out.put(name + "cart-free", calls.cart(450.0, PromotionEngineGoldenTest.CART_FREE, codes(), CARD));
		out.put(name + "cart-one-item", calls.cart(300.0, Arrays.asList(line(4, 3, 20)), codes(), CARD));
		for (String code : new String[] { "H20", "R-H30", "CART8", "P-A10", "NOPE" }) {
			out.put(name + "promo-code/" + code, calls.promoCode(code, CARD));
		}
		out.put(name + "promo-code-no-card/R-H30", calls.promoCode("R-H30", null));
	}

	static String recorded() throws Exception {
		return new String(Files.readAllBytes(GOLDEN), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	@Test
	@DisplayName("A ticket with a convention card, every limit state: the recorded answers (JSON, every field)")
	void sameAnswers() throws Exception {
		Data data = new Data();
		String now = PromotionEngineGoldenTest.json(answers(data, calls(data.f.engine)));
		if (Boolean.getBoolean("golden.write")) {
			Files.write(GOLDEN, now.getBytes(StandardCharsets.UTF_8));
		}
		assertEquals(recorded(), now);
	}
}
