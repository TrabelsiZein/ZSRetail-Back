package com.digithink.zsretail.store.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.PriceCalculateRequestDTO;
import com.digithink.zsretail.store.dto.PricingFailureDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** 3.12.0: a calculation that fails and blocks the payment is in the back end's log, with the error and the cart. */
class PricingFailureLogTest {

	private final PriceCalculateController api = new PriceCalculateController();
	private final Logger logger = (Logger) LoggerFactory.getLogger(PriceCalculateController.class);
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

	@BeforeEach
	void start() throws Exception {
		Field stamp = PriceCalculateController.class.getDeclaredField("taxStampRule");
		stamp.setAccessible(true);
		stamp.set(api, new TaxStampRule() {
			@Override
			public double amount() {
				throw new IllegalStateException("the database is gone");
			}
		});
		logs.start();
		logger.addAppender(logs);
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("192.168.1.11");
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("amira", null, new ArrayList<>()));
	}

	@AfterEach
	void stop() {
		logger.detachAppender(logs);
		RequestContextHolder.resetRequestAttributes();
		SecurityContextHolder.clearContext();
	}

	private ILoggingEvent error() {
		List<ILoggingEvent> errors = new ArrayList<>(logs.list);
		errors.removeIf(e -> e.getLevel() != Level.ERROR);
		assertEquals(1, errors.size());
		return errors.get(0);
	}

	private static CartCalculateRequestDTO cart() {
		CartCalculateRequestDTO cart = new CartCalculateRequestDTO();
		cart.setCartTotal(300.0);
		cart.setCustomerId(3L);
		cart.setLoyaltyMemberId(8L);
		cart.setConventionCardNumber("CNV-0001-7788");
		cart.setAppliedCodes(Arrays.asList("L10"));
		cart.setCartItems(Arrays.asList(new CartItemDTO(12L, new BigDecimal("2"), 100.0), new CartItemDTO(14L, new BigDecimal("0.5"), 200.0, true)));
		return cart;
	}

	private static final String CART = "Total 300.0, customer 3, member 8, card …7788, codes [L10], 2 line(s): item 12";

	@Test
	@DisplayName("The cart's calculation fails in the back end: 500, and one ERROR line with the error, its trace, the user, the POS and the cart")
	void cartPassFails() {
		assertEquals(500, api.calculateCartPromotion(cart()).getStatusCodeValue());
		ILoggingEvent said = error();
		String text = said.getFormattedMessage();
		assertTrue(text.contains("the database is gone. User amira, POS 192.168.1.11. " + CART
				+ " x 2 at 100.0; item 14 x 0.5 at 200.0 (manual discount)"), text);
		assertFalse(text.contains("CNV-0001"), "the card by its last 4 characters");
		assertNotNull(said.getThrowableProxy(), "the trace");
	}

	@Test
	@DisplayName("One item's price fails: the item, the ticket and the cart's lines are in the line")
	void itemPriceFails() {
		PriceCalculateRequestDTO request = new PriceCalculateRequestDTO();
		request.setItemId(12L);
		request.setQuantity(BigDecimal.ONE);
		request.setCartLines(cart().getCartItems());
		assertEquals(500, api.calculateItemPrice(request).getStatusCodeValue()); // no engine here
		String text = error().getFormattedMessage();
		assertTrue(text.contains("User amira, POS 192.168.1.11. Item 12 x 1, customer null, member null, card none, codes []"), text);
		assertTrue(text.contains("cart of 2 line(s): item 12 x 2 at 100.0; item 14"), text);
	}

	@Test
	@DisplayName("A failure that never reached the back end, sent by the page: one ERROR line, the time of the POS, the cart's id, the held ticket, the item codes")
	void saidByThePage() throws Exception {
		PricingFailureDTO failure = new PricingFailureDTO();
		failure.setPlace("PAYMENT");
		failure.setError("Network Error");
		failure.setAt("24/12/2026 à 20:10");
		failure.setCartId("5f3c");
		failure.setHeldTicket("T00012");
		failure.setCart(cart());
		failure.setItemCodes(Arrays.asList("CHEM-01", "PANT-02"));
		String json = new ObjectMapper().writeValueAsString(failure);
		assertEquals(204, api.calculationFailed(new ObjectMapper().readValue(json, PricingFailureDTO.class)).getStatusCodeValue());
		String text = error().getFormattedMessage();
		assertTrue(text.contains("Payment blocked at the POS, the cart's calculation failed (PAYMENT, 24/12/2026 à 20:10): Network Error"
				+ " (no answer from the back end). User amira, POS 192.168.1.11, cart 5f3c, held ticket T00012. " + CART
				+ " CHEM-01 x 2 at 100.0; item 14 PANT-02 x 0.5 at 200.0 (manual discount)"), text);
	}

	@Test
	@DisplayName("Whatever the page sends: one line, no more than what is useful, never an exception")
	void anyBody() {
		PricingFailureDTO failure = new PricingFailureDTO();
		assertEquals(204, api.calculationFailed(failure).getStatusCodeValue());
		assertTrue(error().getFormattedMessage().contains("Cart not sent"));
		logs.list.clear();
		StringBuilder longText = new StringBuilder("a\r\n2026-12-24 ERROR made up {} ");
		for (int i = 0; i < 1000; i++) {
			longText.append('x');
		}
		failure.setError(longText.toString());
		failure.setStatus(502);
		CartCalculateRequestDTO cart = new CartCalculateRequestDTO();
		cart.setAppliedCodes(null);
		List<CartItemDTO> many = new ArrayList<>();
		many.add(null);
		for (int i = 1; i < 5000; i++) {
			many.add(new CartItemDTO((long) i, BigDecimal.ONE, 1.0));
		}
		cart.setCartItems(many);
		failure.setCart(cart);
		failure.setItemCodes(null);
		assertEquals(204, api.calculationFailed(failure).getStatusCodeValue());
		String text = error().getFormattedMessage();
		assertFalse(text.contains("\n") || text.contains("\r"), "one line");
		assertTrue(text.contains("(HTTP 502)") && text.contains("5000 line(s)") && text.endsWith("; …"), text);
		assertTrue(text.length() < 10000, "length " + text.length());
	}
}
