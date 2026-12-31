package com.digithink.zsretail.connector.zen.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpReturnLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketLineDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.13.1, ZEN own stores: promotionNo and conventionNo in the header of salesOrders and salesReturnOrders (the promotion
 * on the whole ticket, the ticket's convention), and the 20 characters Business Central takes, on the lines too.
 */
class ZenHeaderCodesTest {

	private final ZenMapper mapper = new ZenMapper(19);

	/** Two lines, the second with a promotion of its own. */
	private static ErpTicketDTO ticket() {
		ErpTicketDTO ticket = new ErpTicketDTO();
		ticket.setTicketNumber("T0001");
		ticket.setSaleDate(LocalDateTime.of(2026, 12, 8, 15, 30));
		ticket.setTotalAmount(new BigDecimal("120.000"));
		for (String promotion : new String[] { null, "PROMO01" }) {
			ErpTicketLineDTO line = new ErpTicketLineDTO();
			line.setItemExternalId("43ZCTUD00~003");
			line.setQuantity(BigDecimal.ONE);
			line.setUnitPrice(new BigDecimal("50.42017"));
			line.setTotalAmountIncludingVat(new BigDecimal("60.000"));
			line.setPromotionCode(promotion);
			ticket.getLines().add(line);
		}
		return ticket;
	}

	private static ErpReturnDTO ret() {
		ErpReturnDTO ret = new ErpReturnDTO();
		ret.setReturnNumber("RET-202612-000001");
		ret.setReturnDate(LocalDateTime.of(2026, 12, 8, 17, 5));
		ret.setOriginalSalesNumber("T0001");
		ret.setTotalReturnAmount(new BigDecimal("120.000"));
		for (String promotion : new String[] { null, "PROMO01" }) {
			ErpReturnLineDTO line = new ErpReturnLineDTO();
			line.setItemExternalId("43ZCTUD00~003");
			line.setQuantity(BigDecimal.ONE);
			line.setUnitPrice(new BigDecimal("50.42017"));
			line.setLineTotalIncludingVat(new BigDecimal("60.000"));
			line.setPromotionCode(promotion);
			ret.getLines().add(line);
		}
		return ret;
	}

	/** 20 characters, the longest sent; one more is left out. */
	private static final String CODE_20 = "ABCDEFGHIJ1234567890";
	private static final String CODE_21 = CODE_20 + "X";

	@Test
	@DisplayName("3.13.1: the header's promotionNo and conventionNo, 20 characters at most, never on the lines for the"
			+ " convention; without one, or blank, the field is not in the body")
	void headerCodes() throws Exception {
		List<String> warnings = new ArrayList<>();
		ErpTicketDTO ticket = ticket();
		ErpReturnDTO ret = ret();
		for (String none : new String[] { null, " " }) {
			ticket.setPromotionCode(none);
			ticket.setConventionCode(none);
			ret.setPromotionCode(none);
			ret.setConventionCode(none);
			com.fasterxml.jackson.databind.JsonNode order = json(mapper.salesOrder(ticket, "C0001", "MAG01", warnings));
			com.fasterxml.jackson.databind.JsonNode back = json(mapper.salesReturnOrder(ret, "R-1", "C0001", "MAG01", warnings));
			assertTrue(!order.has("promotionNo") && !order.has("conventionNo"), order.toString());
			assertTrue(!back.has("promotionNo") && !back.has("conventionNo"), back.toString());
		}
		ticket.setPromotionCode(" " + CODE_20 + " ");
		ticket.setConventionCode("STEG");
		ret.setPromotionCode("PANIER10");
		ret.setConventionCode(CODE_20);
		com.fasterxml.jackson.databind.JsonNode order = json(mapper.salesOrder(ticket, "C0001", "MAG01", warnings));
		com.fasterxml.jackson.databind.JsonNode back = json(mapper.salesReturnOrder(ret, "R-1", "C0001", "MAG01", warnings));
		assertEquals(CODE_20, order.get("promotionNo").asText());
		assertEquals("STEG", order.get("conventionNo").asText());
		assertEquals("PANIER10", back.get("promotionNo").asText());
		assertEquals(CODE_20, back.get("conventionNo").asText());
		order.get("salesOrderLines").forEach(line -> assertTrue(!line.has("conventionNo"), line.toString()));
		back.get("salesReturnOrderLines").forEach(line -> assertTrue(!line.has("conventionNo"), line.toString()));
		assertEquals("", order.get("salesOrderLines").get(0).get("promotionNo").asText(), "the header's, not on the lines");
		assertEquals(Collections.emptyList(), warnings);
	}

	@Test
	@DisplayName("3.13.1: a code of 21 characters is left out, header and lines (\"\"), never cut, one warning per code"
			+ " naming it; everything else is sent as before")
	void codesTooLong() throws Exception {
		ErpTicketDTO ticket = ticket();
		ErpReturnDTO ret = ret();
		String expectedOrder = noPromotion(json(mapper.salesOrder(ticket, "C0001", "MAG01", null)), "salesOrderLines");
		String expectedReturn = noPromotion(json(mapper.salesReturnOrder(ret, "R-1", "C0001", "MAG01", null)),
				"salesReturnOrderLines");
		ticket.setPromotionCode(CODE_21);
		ticket.setConventionCode("C" + CODE_20);
		ticket.getLines().forEach(line -> line.setPromotionCode(CODE_21));
		ret.setPromotionCode(CODE_21);
		ret.setConventionCode("C" + CODE_20);
		ret.getLines().forEach(line -> line.setPromotionCode(CODE_21));

		List<String> expected = java.util.Arrays.asList(ZenMapper.codeTooLong("promotionNo", CODE_21),
				ZenMapper.codeTooLong("conventionNo", "C" + CODE_20));
		List<String> warnings = new ArrayList<>();
		assertEquals(expectedOrder, json(mapper.salesOrder(ticket, "C0001", "MAG01", warnings)).toString());
		assertEquals(expected, warnings, "once each, the lines' too");
		List<String> returnWarnings = new ArrayList<>();
		assertEquals(expectedReturn, json(mapper.salesReturnOrder(ret, "R-1", "C0001", "MAG01", returnWarnings)).toString());
		assertEquals(expected, returnWarnings);
		assertEquals("promotionNo not sent: the code " + CODE_21 + " has 21 characters, Business Central takes 20; the"
				+ " tickets and returns are sent without it", warnings.get(0));
		assertEquals(expectedOrder, json(mapper.salesOrder(ticket, "C0001", "MAG01", null)).toString(), "no list: no error");
	}

	private static com.fasterxml.jackson.databind.JsonNode json(Object body) {
		return new ObjectMapper().valueToTree(body);
	}

	/** The same body with promotionNo "" on every line. */
	private static String noPromotion(com.fasterxml.jackson.databind.JsonNode body, String lines) {
		body.get(lines).forEach(line -> ((com.fasterxml.jackson.databind.node.ObjectNode) line).put("promotionNo", ""));
		return body.toString();
	}
}
