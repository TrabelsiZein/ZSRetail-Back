package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.link.dto.ConventionUsageAnswerDTO;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.store.controller.ConventionTillAPI;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ConventionLimitDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.service.ConventionNetworkCounts;
import com.digithink.zsretail.store.holink.service.ConventionRequiresOnline;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;

/**
 * 3.6.0, conventions step 6, part S1 (decision 11): the store's "online only" switch. On, a convention with a limit
 * gives its price only with a current answer of the head office on the card (an answered question, its 30 s reuse
 * included, whatever its age in the day); any mark of N2, nothing kept, or the link not ONLINE: public prices, the
 * limit code HEAD_OFFICE_UNREACHABLE, never an error. Off: N2 unchanged. A convention without a limit and a store
 * owning its conventions are not affected; the save keeps the price the ticket was made with (its recount on the
 * kept figures, as N2). The engine is the real one (PromotionEngineFixture); the head office client is a mock.
 */
class ConventionOnlineOnlyTest {

	private static final LocalDate TODAY = LocalDate.now();
	private static final String CARD = "MS-0001";
	private static final long CARD_ID = 901L;

	private PromotionEngineFixture f;
	private ItemFamily f1;
	private Convention ms;
	private ConventionLimitsPriceTest.ScriptedUsage usage;
	private final HeadOfficeClient client = mock(HeadOfficeClient.class);
	private final HeadOfficeLinkStatus link = new HeadOfficeLinkStatus();
	private final ConventionRequiresOnline requires = mock(ConventionRequiresOnline.class);
	private ConventionNetworkCounts counts;
	private ConventionCardRepository cards;

	private static <T> ObjectProvider<T> provider(Class<T> type, T bean) {
		return new StaticListableBeanFactory(Collections.singletonMap("bean", bean)).getBeanProvider(type);
	}

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		f1 = PromotionEngineFixture.family(1, "F1");
		f.item(1, f1, 100.0);
		ms = new Convention();
		ms.setId(1L);
		ms.setCode("MIN-SANTE");
		ms.setName("Convention MIN-SANTE");
		ms.setStatus(ConventionStatus.ACTIVE);
		ms.setStartDate(TODAY.minusDays(10));
		ms.setMaxUsesPerDay(2);
		f.inject("conventionResolver", resolver());
		online();
		counts = new ConventionNetworkCounts(provider(HeadOfficeClient.class, client),
				provider(HeadOfficeLinkStatus.class, link));
		Field field = ConventionNetworkCounts.class.getDeclaredField("requiresOnline");
		field.setAccessible(true);
		field.set(counts, requires);
		usage = new ConventionLimitsPriceTest.ScriptedUsage();
		usage.setNetwork(counts);
		f.inject("conventionUsage", usage);
		f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1).setConventionId(1L);
	}

	private void online() {
		link.record(HeadOfficeCallResult.online("2026-12-02T10:00:00+01:00"), LocalDateTime.now());
	}

	private void offline() {
		link.record(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "head office unreachable"),
				LocalDateTime.now());
	}

	private void switchOn(boolean on) {
		when(requires.on()).thenReturn(on);
	}

	private void headOfficeAnswers() {
		ConventionUsageAnswerDTO a = new ConventionUsageAnswerDTO();
		a.setFound(true);
		a.setUsesToday(0L);
		a.setUsesThisMonth(0L);
		a.setAmountThisMonth(0.0);
		a.setCardStatus("ACTIVE");
		a.setConventionStatus("ACTIVE");
		when(client.conventionUsage(anyString(), anyString(), any())).thenReturn(LiveAnswer.ok(a));
	}

	private void headOfficeStopped() {
		when(client.conventionUsage(anyString(), anyString(), any())).thenReturn(LiveAnswer.notAnswered(
				HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "head office unreachable (Connection refused)")));
	}

	/** The card window's question (or reuse), at this time. */
	private ConventionNetworkCounts.Kept cardWindow(LocalDateTime at) {
		return counts.ask(CARD_ID, "MIN-SANTE", CARD, new ConventionResolver.Limits(2, null, null), at);
	}

	private PriceCalculateResponseDTO price() {
		return f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, PromotionEngineFixture.codes(), null, CARD);
	}

	private CartCalculateResponseDTO cart() {
		CartCalculateRequestDTO.CartItemDTO line = PromotionEngineFixture.line(1, 1, 100);
		return f.engine.calculateCartPromotion(119.0, Arrays.asList(line), PromotionEngineFixture.codes(), null, CARD);
	}

	private static void conventionPrice(PriceCalculateResponseDTO item) {
		assertEquals(1L, item.getConventionId(), "the convention's price");
		assertEquals(30.0, item.getDiscountPercentage());
	}

	private static void publicPrice(PriceCalculateResponseDTO item, String code) {
		assertNull(item.getConventionId(), "public price");
		assertNull(item.getDiscountPercentage());
		assertNotNull(item.getConvention(), "the card is kept");
		assertNull(item.getConventionRefusal(), "never a refusal");
		assertEquals(code, item.getConventionLimit().getCode());
	}

	@Test
	@DisplayName("Off: N2 unchanged (the head office down, nothing received: the own count, the convention's price)")
	void offIsN2() {
		switchOn(false);
		headOfficeStopped();
		cardWindow(LocalDateTime.now());
		PriceCalculateResponseDTO item = price();
		conventionPrice(item);
		assertNull(item.getConventionLimit().getCode());
		assertFalse(counts.kept(CARD_ID, TODAY).answered); // no answer kept, the switch off: no effect
	}

	@Test
	@DisplayName("On with an answer: the convention's price, also on a price call minutes after it (no age in the day)")
	void onWithAnswer() {
		switchOn(true);
		headOfficeAnswers();
		cardWindow(LocalDateTime.now().minusMinutes(5));
		conventionPrice(price());
		CartCalculateResponseDTO cart = cart();
		assertNull(cart.getConventionLimit().getCode());
	}

	@Test
	@DisplayName("On, \"not answered now, no answer today\": public prices, HEAD_OFFICE_UNREACHABLE, the card kept")
	void onNoAnswerToday() {
		switchOn(true);
		headOfficeStopped();
		assertEquals(ConventionNetworkCounts.NOT_ANSWERED_TODAY, cardWindow(LocalDateTime.now()).note());
		publicPrice(price(), ConventionLimitDTO.HEAD_OFFICE_UNREACHABLE);
		CartCalculateResponseDTO cart = cart();
		assertEquals(ConventionLimitDTO.HEAD_OFFICE_UNREACHABLE, cart.getConventionLimit().getCode());
		assertNull(cart.getLineResults().get(0).getConventionId());
		assertNull(cart.getLineResults().get(0).getConventionAmount(), "nothing counted");
	}

	@Test
	@DisplayName("On, \"not answered now, last answer at ...\": public prices, HEAD_OFFICE_UNREACHABLE")
	void onLastAnswerEarlier() {
		switchOn(true);
		headOfficeAnswers();
		cardWindow(LocalDateTime.now().minusMinutes(2));
		headOfficeStopped();
		assertTrue(cardWindow(LocalDateTime.now()).note().startsWith(ConventionNetworkCounts.NOT_ANSWERED_SINCE));
		publicPrice(price(), ConventionLimitDTO.HEAD_OFFICE_UNREACHABLE);
	}

	@Test
	@DisplayName("On and the link not ONLINE after an answer: the price calls after it are public")
	void onLinkNotOnline() {
		switchOn(true);
		headOfficeAnswers();
		cardWindow(LocalDateTime.now());
		conventionPrice(price());
		offline();
		publicPrice(price(), ConventionLimitDTO.HEAD_OFFICE_UNREACHABLE);
		online();
		conventionPrice(price()); // the kept answer is current again with the link
	}

	@Test
	@DisplayName("On and nothing kept for the card today (no card window): public, HEAD_OFFICE_UNREACHABLE")
	void onNothingKept() {
		switchOn(true);
		publicPrice(price(), ConventionLimitDTO.HEAD_OFFICE_UNREACHABLE);
		verify(client, never()).conventionUsage(anyString(), anyString(), any()); // a price call never asks
	}

	@Test
	@DisplayName("On: a limit reached comes first (its own code); within the limits, HEAD_OFFICE_UNREACHABLE")
	void reachedFirst() {
		switchOn(true);
		usage.usesToday = 2;
		publicPrice(price(), ConventionLimitDTO.USES_PER_DAY_REACHED);
	}

	@Test
	@DisplayName("On: a convention without a limit is not affected (its price, no limit, no question)")
	void onWithoutLimit() {
		switchOn(true);
		ms.setMaxUsesPerDay(null);
		PriceCalculateResponseDTO item = price();
		conventionPrice(item);
		assertNull(item.getConventionLimit());
		verify(client, never()).conventionUsage(anyString(), anyString(), any());
	}

	@Test
	@DisplayName("A store owning its conventions (no ConventionNetworkCounts): never HEAD_OFFICE_UNREACHABLE")
	void storeOwningItsConventions() {
		switchOn(true);
		usage.setNetwork(null);
		PriceCalculateResponseDTO item = price();
		conventionPrice(item);
		assertNull(item.getConventionLimit().getCode());
	}

	@Test
	@DisplayName("On, no answer: the promo code reserved to the convention is not valid, its reason said")
	void promoCode() {
		switchOn(true);
		Promotion code = f.onItem(f.percent("R-CODE", PromotionScope.ITEM, 25), 1);
		code.setConventionId(1L);
		code.setRequiresCode(true);
		Map<String, Object> answer = f.engine.validatePromoCode("R-CODE", CARD);
		assertEquals(false, answer.get("valid"));
		assertEquals(ConventionLimitDTO.HEAD_OFFICE_UNREACHABLE, answer.get("reason"));
	}

	@Test
	@DisplayName("On, the head office stopped: the card window answers 200, the card accepted, the reason in its limit")
	@SuppressWarnings("unchecked")
	void cardWindowNeverAnError() throws Exception {
		switchOn(true);
		headOfficeStopped();
		ConventionTillAPI api = new ConventionTillAPI(resolver());
		for (String name : new String[] { "usage", "network" }) {
			Field field = ConventionTillAPI.class.getDeclaredField(name);
			field.setAccessible(true);
			field.set(api, "usage".equals(name) ? usage : counts);
		}
		Map<String, Object> body = (Map<String, Object>) api.tillCard(CARD).getBody();
		assertEquals(true, body.get("accepted"));
		assertEquals(ConventionLimitDTO.HEAD_OFFICE_UNREACHABLE, ((ConventionLimitDTO) body.get("limit")).getCode());
	}

	@Test
	@DisplayName("On: a ticket priced with the convention while answered, the head office stopped before the payment:"
			+ " the save keeps its price (no refusal), its recount on the kept figures, never a call")
	void saveKeepsThePrice() {
		switchOn(true);
		headOfficeAnswers();
		cardWindow(LocalDateTime.now());
		conventionPrice(price());
		offline();
		headOfficeStopped();
		ConventionCard card = new ConventionCard();
		card.setId(CARD_ID);
		when(cards.lockById(CARD_ID)).thenReturn(Optional.of(card));
		ConventionSaleLimit save = new ConventionSaleLimit(cards, usage, LocalDateTime::now);
		ConventionSaleCheck.Result result = new ConventionSaleCheck.Result(1L, CARD_ID,
				new ConventionResolver.Limits(2, null, null), Collections.emptySet(), false);
		assertFalse(save.check(result, Arrays.asList(new ConventionSaleLimit.Line(83.3, true, null)), 1.0, () -> true,
				null));
		verify(client, org.mockito.Mockito.times(1)).conventionUsage(anyString(), anyString(), any());
	}

	private ConventionResolver resolver() {
		ConventionCard card = new ConventionCard();
		card.setId(CARD_ID);
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(ms);
		cards = mock(ConventionCardRepository.class);
		when(cards.findWithConventionByCardNumber(CARD)).thenReturn(Optional.of(card));
		ConventionRepository conventions = mock(ConventionRepository.class);
		when(conventions.findById(1L)).thenReturn(Optional.of(ms));
		return new ConventionResolver(cards, conventions, () -> true, () -> TODAY);
	}
}
