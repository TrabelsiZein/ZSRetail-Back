package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.controller.PromotionAPI;
import com.digithink.zsretail.core.dto.PromotionExampleDTO;
import com.digithink.zsretail.core.dto.PromotionExampleRequestDTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.11.0: the rows of the promotion form's example, offer by offer, and POST /promotion/example (no service, no repository
 * behind it: it reads nothing). The same totals as the engine: PromotionExampleEngineTest (store).
 */
class PromotionExampleTest {

	private static final ObjectMapper JSON = new ObjectMapper();

	@Test
	@DisplayName("Simple: 1, 2, 3 pieces; a fixed amount once for the line, never more than it")
	void simple() throws Exception {
		assertRows("1:100-30=70 2:200-60=140 3:300-90=210", percent("SIMPLE_DISCOUNT", 30, ""));
		assertRows("1:100-30=70 2:200-30=170 3:300-30=270", fixed("SIMPLE_DISCOUNT", 30, ""));
		assertRows("1:100-100=0 2:200-150=50 3:300-150=150", fixed("SIMPLE_DISCOUNT", 150, ""));
		assertRows("1:100-33.333=66.667 2:200-66.666=133.334 3:300-99.999=200.001", percent("SIMPLE_DISCOUNT", 33.333, ""));
	}

	@Test
	@DisplayName("From N pieces: N-1, N, N+1, N+2, from 1 up; not reached below N")
	void fromPieces() throws Exception {
		assertRows("2:200-0=200! 3:300-60=240 4:400-80=320 5:500-100=400",
				percent("QUANTITY_PROMOTION", 20, ",\"minimumQuantity\":3"));
		assertRows("1:100-20=80 2:200-20=180 3:300-20=280", fixed("QUANTITY_PROMOTION", 20, ",\"minimumQuantity\":1"));
	}

	@Test
	@DisplayName("N bought, M free: N, N+M, 2(N+M); N alone is not reached yet")
	void freePieces() throws Exception {
		assertRows("2:200-0=200! 3:300-100=200(1) 6:600-200=400(2)",
				free("QUANTITY_PROMOTION", ",\"minimumQuantity\":2,\"freeQuantity\":1"));
		assertRows("3:300-0=300! 5:500-200=300(2) 10:1000-400=600(4)",
				free("QUANTITY_PROMOTION", ",\"minimumQuantity\":3,\"freeQuantity\":2"));
	}

	@Test
	@DisplayName("The benefit on another item: N of A alone, with 1 B, with 2 B; one B for each N of A, or M free")
	void otherItem() throws Exception {
		String two = ",\"otherItem\":true,\"minimumQuantity\":2";
		assertRows("2+0:200-0=200! 2+1:250-25=225 2+2:300-25=275", percent("QUANTITY_PROMOTION", 50, two));
		assertRows("2+0:200-0=200! 2+1:250-50=200 2+2:300-50=250", fixed("QUANTITY_PROMOTION", 80, two));
		assertRows("2+0:200-0=200! 2+1:250-50=200(1) 2+2:300-50=250(1)", free("QUANTITY_PROMOTION", two + ",\"freeQuantity\":1"));
		assertRows("2+0:200-0=200! 2+1:250-50=200(1) 2+2:300-100=200(2)", free("QUANTITY_PROMOTION", two + ",\"freeQuantity\":2"));
		assertRows("1:100-50=50 2:200-100=100 3:300-150=150", percent("SIMPLE_DISCOUNT", 50, ",\"otherItem\":true"));
	}

	@Test
	@DisplayName("A ticket: around the minimum (a total of 0 or less left out), 100, 200, 300 without one")
	void ticket() throws Exception {
		assertRows("T450-0=450! T500-50=450 T600-60=540", percent("CART_DISCOUNT", 10, ",\"minimumAmount\":500"));
		assertRows("T100-10=90 T200-20=180 T300-30=270", percent("CART_DISCOUNT", 10, ""));
		assertRows("T100-10=90 T200-20=180 T300-30=270", percent("CART_DISCOUNT", 10, ",\"minimumAmount\":0"));
		assertRows("T100-100=0 T200-150=50 T300-150=150", fixed("CART_DISCOUNT", 150, ""));
		assertRows("T50-5=45 T150-5=145", fixed("CART_DISCOUNT", 5, ",\"minimumAmount\":50"));
	}

	@Test
	@DisplayName("With an extra: one more row, the first quantity that gets the promotion; none where an extra is refused or has"
			+ " nothing left to take")
	void withExtra() throws Exception {
		String extra = ",\"extraDiscountPercentage\":20";
		assertRows("1:100-50=50 2:200-100=100 3:300-150=150 1:100-60=40+", percent("SIMPLE_DISCOUNT", 50, extra));
		assertRows("1:100-30=70 2:200-30=170 3:300-30=270 1:100-44=56+", fixed("SIMPLE_DISCOUNT", 30, extra));
		assertRows("1:100-0=100! 2:200-30=170 3:300-30=270 4:400-30=370 2:200-64=136+",
				fixed("QUANTITY_PROMOTION", 30, ",\"minimumQuantity\":2" + extra));
		assertEquals(3, rows(percent("SIMPLE_DISCOUNT", 100, extra)).size());
		assertEquals(3, rows(fixed("SIMPLE_DISCOUNT", 100, extra)).size());
		assertEquals(3, rows(percent("CART_DISCOUNT", 10, extra)).size());
		assertEquals(3, rows(free("QUANTITY_PROMOTION", ",\"minimumQuantity\":2,\"freeQuantity\":1" + extra)).size());
		assertEquals(3, rows(percent("QUANTITY_PROMOTION", 50, ",\"otherItem\":true,\"minimumQuantity\":2" + extra)).size());
		for (String none : new String[] { "null", "0", "-5", "100", "150" }) {
			assertEquals(3, rows(percent("SIMPLE_DISCOUNT", 50, ",\"extraDiscountPercentage\":" + none)).size(), none);
		}
	}

	@Test
	@DisplayName("3.12.0, topic 4c, an amount per piece: on each piece of the line, never more than it; from N pieces; with an extra;"
			+ " not read on a ticket nor on another item")
	void perPiece() throws Exception {
		String perPiece = ",\"discountPerPiece\":true";
		assertRows("1:100-30=70 2:200-60=140 3:300-90=210", fixed("SIMPLE_DISCOUNT", 30, perPiece));
		assertRows("1:100-100=0 2:200-200=0 3:300-300=0", fixed("SIMPLE_DISCOUNT", 150, perPiece));
		assertRows("2:200-0=200! 3:300-60=240 4:400-80=320 5:500-100=400",
				fixed("QUANTITY_PROMOTION", 20, ",\"minimumQuantity\":3" + perPiece));
		assertRows("1:100-0=100! 2:200-60=140 3:300-90=210 4:400-120=280 2:200-88=112+",
				fixed("QUANTITY_PROMOTION", 30, ",\"minimumQuantity\":2,\"extraDiscountPercentage\":20" + perPiece));
		assertRows("1:100-30=70 2:200-30=170 3:300-30=270", fixed("SIMPLE_DISCOUNT", 30, ",\"discountPerPiece\":false"));
		assertRows("T100-100=0 T200-150=50 T300-150=150", fixed("CART_DISCOUNT", 150, perPiece));
		assertRows("2+0:200-0=200! 2+1:250-50=200 2+2:300-50=250",
				fixed("QUANTITY_PROMOTION", 80, ",\"otherItem\":true,\"minimumQuantity\":2" + perPiece));
	}

	@Test
	@DisplayName("A draft not finished, or a value that means nothing: no row, never an error")
	void incomplete() throws Exception {
		String[] drafts = { "{}", "{\"promotionType\":\"SIMPLE_DISCOUNT\"}", "{\"promotionType\":\"\",\"benefitType\":\"\"}",
				"{\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":10}",
				"{\"promotionType\":\"OTHER\",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":10}",
				"{\"promotionType\":\"SIMPLE_DISCOUNT\",\"benefitType\":\"PERCENTAGE_DISCOUNT\",\"discountPercentage\":\"\"}",
				percent("SIMPLE_DISCOUNT", 0, ""), percent("SIMPLE_DISCOUNT", -10, ""), percent("SIMPLE_DISCOUNT", 101, ""),
				percent("CART_DISCOUNT", 101, ""), fixed("SIMPLE_DISCOUNT", 0, ""), percent("QUANTITY_PROMOTION", 10, ""),
				percent("QUANTITY_PROMOTION", 10, ",\"minimumQuantity\":0"),
				percent("QUANTITY_PROMOTION", 10, ",\"minimumQuantity\":1.5"),
				percent("QUANTITY_PROMOTION", 10, ",\"minimumQuantity\":2000000000"),
				free("QUANTITY_PROMOTION", ",\"minimumQuantity\":2"), free("QUANTITY_PROMOTION", ",\"freeQuantity\":1"),
				free("QUANTITY_PROMOTION", ",\"otherItem\":true,\"minimumQuantity\":2"), free("SIMPLE_DISCOUNT", ""),
				free("CART_DISCOUNT", ",\"minimumQuantity\":2,\"freeQuantity\":1"),
				// 3.12.0: a linked offer without its number of pieces, with an amount; "A + B gives C" at a percentage
				free("LINKED_OFFER", ""), percent("LINKED_OFFER", 50, ""), percent("LINKED_OFFER", 0, ",\"minimumQuantity\":2"),
				fixed("LINKED_OFFER", 10, ",\"minimumQuantity\":2"), percent("LINKED_OFFER", 50, ",\"secondCondition\":true") };
		for (String draft : drafts) {
			assertTrue(rows(draft).isEmpty(), draft);
		}
		assertTrue(PromotionExample.of(null).getRows().isEmpty());
	}

	@Test
	@DisplayName("3.12.0, a linked offer: N pieces of A at 100 alone, with one piece of B at 50, twice both: each piece's price and its"
			+ " part; free or at a percentage; \"A + B gives C free\": B at 80, one gift per ticket; no list above 50 pieces")
	void linked() throws Exception {
		assertRows("L2+0:200-0=200! L2+1:250-50=200(1) L4+2:500-100=400(2)", free("LINKED_OFFER", ",\"minimumQuantity\":2"));
		assertRows("L2+0:200-0=200! L2+1:250-25=225 L4+2:500-50=450", percent("LINKED_OFFER", 50, ",\"minimumQuantity\":2"));
		assertRows("L1+0:100-0=100! L1+1:150-16.665=133.335 L2+2:300-33.33=266.67",
				percent("LINKED_OFFER", 33.33, ",\"minimumQuantity\":1"));
		assertRows("L1+0:180-0=180! L1+1:230-50=180(1) L1+2:280-50=230(1)", free("LINKED_OFFER", ",\"secondCondition\":true"));
		assertEquals("[100.0, 100.0, 0.0] [BUY, BUY, GIFT]", pieces(free("LINKED_OFFER", ",\"minimumQuantity\":2"), 1));
		assertEquals("[100.0, 100.0, 100.0, 100.0, 25.0, 25.0] [BUY, BUY, BUY, BUY, GIFT, GIFT]",
				pieces(percent("LINKED_OFFER", 50, ",\"minimumQuantity\":2"), 2));
		assertEquals("[100.0, 80.0, 0.0, 50.0] [BUY, BUY_2, GIFT, GIFT]", pieces(free("LINKED_OFFER", ",\"secondCondition\":true"), 2));
		assertEquals("null null", pieces(free("LINKED_OFFER", ",\"minimumQuantity\":60"), 1));
		String json = JSON.writeValueAsString(PromotionExample.of(JSON.readValue(free("LINKED_OFFER", ",\"minimumQuantity\":2"),
				PromotionExampleRequestDTO.class)));
		assertTrue(!json.contains("secondUnitPrice") && json.contains("\"kind\":\"LINKED\""), json);
		assertEquals(80.0, PromotionExample.of(JSON.readValue(free("LINKED_OFFER", ",\"secondCondition\":true"),
				PromotionExampleRequestDTO.class)).getSecondUnitPrice());
	}

	@Test
	@DisplayName("3.12.0, a linked offer by the ticket's amount: 200 alone, 180 with a piece of B at 50 (20 missing), 200 with it")
	void linkedByAmount() throws Exception {
		String amount = ",\"minimumAmount\":200";
		assertRows("Lnull+0:200-0=200! Lnull+1:230-0=230! Lnull+1:250-50=200(1)", free("LINKED_OFFER", amount));
		assertRows("Lnull+0:200-0=200! Lnull+1:230-0=230! Lnull+1:250-25=225", percent("LINKED_OFFER", 50, amount));
		assertEquals("[180.0, 50.0] [TICKET, GIFT]", pieces(free("LINKED_OFFER", amount), 1));
		assertEquals("[200.0, 0.0] [TICKET, GIFT]", pieces(free("LINKED_OFFER", amount), 2));
		assertEquals("null 20.0 null", rows(free("LINKED_OFFER", amount)).stream().map(r -> String.valueOf(r.getMissingAmount()))
				.collect(Collectors.joining(" ")));
		assertRows("Lnull+0:30-0=30! Lnull+1:65-0=65! Lnull+1:80-50=30(1)", free("LINKED_OFFER", ",\"minimumAmount\":30"));
		assertEquals(15.0, rows(free("LINKED_OFFER", ",\"minimumAmount\":30")).get(1).getMissingAmount());
		assertTrue(rows(fixed("LINKED_OFFER", 10, amount)).isEmpty());
	}

	private static String pieces(String draft, int row) throws Exception {
		return rows(draft).get(row).getPiecePrices() + " " + rows(draft).get(row).getPieceParts();
	}

	@Test
	@DisplayName("3.12.0, a progressive promotion: from 1 piece to two past the last step, each piece's price; then a new cycle,"
			+ " or the last percentage kept; no row for steps that cannot be read")
	void progressive() throws Exception {
		String steps = ",\"progressiveSteps\":\"2:10;3:30;4:40\"";
		assertRows("1:100-0=100! 2:200-10=190 3:300-40=260 4:400-80=320 5:500-80=420 6:600-90=510",
				offer("QUANTITY_PROMOTION", "PROGRESSIVE_DISCOUNT", steps));
		assertRows("1:100-0=100! 2:200-10=190 3:300-40=260 4:400-80=320 5:500-120=380 6:600-160=440",
				offer("QUANTITY_PROMOTION", "PROGRESSIVE_DISCOUNT", steps + ",\"progressiveAfterLast\":\"KEEP_LAST\""));
		assertEquals(java.util.Arrays.asList(100.0, 90.0, 70.0, 60.0),
				rows(offer("QUANTITY_PROMOTION", "PROGRESSIVE_DISCOUNT", steps)).get(3).getPiecePrices());
		assertRows("1:100-0=100! 2:200-0=200! 3:300-20=280 4:400-20=380 5:500-20=480",
				offer("QUANTITY_PROMOTION", "PROGRESSIVE_DISCOUNT", ",\"progressiveSteps\":\"2:0;3:20\""));
		for (String draft : new String[] { offer("QUANTITY_PROMOTION", "PROGRESSIVE_DISCOUNT", ""),
				offer("QUANTITY_PROMOTION", "PROGRESSIVE_DISCOUNT", ",\"progressiveSteps\":\"2:10;4:40\""),
				offer("SIMPLE_DISCOUNT", "PROGRESSIVE_DISCOUNT", steps), offer("CART_DISCOUNT", "PROGRESSIVE_DISCOUNT", steps),
				offer("QUANTITY_PROMOTION", "PROGRESSIVE_DISCOUNT", steps + ",\"otherItem\":true") }) {
			assertTrue(rows(draft).isEmpty(), draft);
		}
		assertTrue(JSON.writeValueAsString(rows(percent("SIMPLE_DISCOUNT", 30, "")).get(0)).indexOf("piecePrices") < 0,
				"any other row is the row of before");
	}

	@Test
	@DisplayName("POST /promotion/example: 200, the keys of a row, the sample prices; an empty draft or no body: 200, []")
	void endpoint() throws Exception {
		MockMvc mvc = MockMvcBuilders.standaloneSetup(new PromotionAPI()).build(); // nothing behind it
		JsonNode answer = post(mvc, percent("SIMPLE_DISCOUNT", 50, ",\"extraDiscountPercentage\":20,\"name\":\"unknown key\""));
		assertEquals(100.0, answer.get("unitPrice").asDouble());
		assertEquals(50.0, answer.get("otherUnitPrice").asDouble());
		assertEquals("{\"kind\":\"PIECES\",\"pieces\":1,\"otherPieces\":null,\"gross\":100.0,\"discount\":60.0,\"freePieces\":0,"
				+ "\"total\":40.0,\"reached\":true,\"withExtra\":true}", answer.get("rows").get(3).toString());
		assertEquals("[]", post(mvc, "{}").get("rows").toString());
		assertEquals("[]", post(mvc, "").get("rows").toString());
	}

	private static JsonNode post(MockMvc mvc, String body) throws Exception {
		org.springframework.mock.web.MockHttpServletResponse response = mvc.perform(MockMvcRequestBuilders
				.post("/promotion/example").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
				.content(body)).andReturn().getResponse();
		assertEquals(200, response.getStatus());
		return JSON.readTree(response.getContentAsString());
	}

	private static String percent(String type, double percentage, String more) {
		return offer(type, "PERCENTAGE_DISCOUNT", ",\"discountPercentage\":" + percentage + ",\"discountAmount\":7" + more);
	}

	private static String fixed(String type, double amount, String more) {
		return offer(type, "FIXED_DISCOUNT", ",\"discountAmount\":" + amount + ",\"discountPercentage\":7" + more);
	}

	private static String free(String type, String more) {
		return offer(type, "FREE_QUANTITY", more);
	}

	private static String offer(String type, String benefit, String more) {
		return "{\"promotionType\":\"" + type + "\",\"benefitType\":\"" + benefit + "\"" + more + "}";
	}

	private static java.util.List<PromotionExampleDTO.Row> rows(String draft) throws Exception {
		return PromotionExample.of(JSON.readValue(draft, PromotionExampleRequestDTO.class)).getRows();
	}

	/** Each row as pieces:gross-discount=total, "!" not reached, "(1)" free pieces, "+" with the extra, "T" a ticket. */
	private static void assertRows(String expected, String draft) throws Exception {
		assertEquals(expected, rows(draft).stream().map(r -> {
			assertEquals(r.getGross() - r.getDiscount(), r.getTotal(), 1e-9);
			if (r.getPiecePrices() != null) {
				assertEquals(r.getTotal(), r.getPiecePrices().stream().mapToDouble(Double::doubleValue).sum(), 1e-9);
			}
			String cart = r.getKind() == PromotionExampleDTO.Kind.TICKET ? "T"
					: r.getKind() == PromotionExampleDTO.Kind.LINKED ? "L" + r.getPieces() + "+" + r.getOtherPieces() + ":"
					: r.getKind() == PromotionExampleDTO.Kind.OTHER_ITEM ? r.getPieces() + "+" + r.getOtherPieces() + ":"
							: r.getPieces() + ":";
			return cart + text(r.getGross()) + "-" + text(r.getDiscount()) + "=" + text(r.getTotal())
					+ (r.isReached() ? "" : "!") + (r.getFreePieces() > 0 ? "(" + r.getFreePieces() + ")" : "")
					+ (r.isWithExtra() ? "+" : "");
		}).collect(Collectors.joining(" ")), draft);
	}

	private static String text(double amount) {
		return java.math.BigDecimal.valueOf(amount).stripTrailingZeros().toPlainString();
	}
}
