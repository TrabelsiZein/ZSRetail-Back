package com.digithink.zsretail.store.holink.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.link.dto.ForeignVoucherDTO;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;

/**
 * 3.7.0, exchange step 3, parts 3d + 3e: the three live calls of the vouchers between stores on the wire (part 3c's
 * endpoints): the voucher by its number, its hold {salesNumber, amount} and its release {salesNumber}, with the store's
 * code and key; a refusal read with its code and params; no answer never thrown.
 */
class HeadOfficeClientVouchersTest {

	private static final String BASE = "http://localhost:888/zsretail/api";

	private MockRestServiceServer server;
	private HeadOfficeClient client;

	@BeforeEach
	void setUp() {
		RestTemplate restTemplate = new RestTemplate();
		server = MockRestServiceServer.bindTo(restTemplate).build();
		GeneralSetupService generalSetup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return "STORE-B";
			}
		};
		client = new HeadOfficeClient(restTemplate, generalSetup, BASE, "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_abcde",
				"3.7.0");
	}

	@Test
	@DisplayName("GET /ho/vouchers/{number}: the voucher and its rest, with the store's code and key")
	void voucher() {
		server.expect(requestTo(BASE + "/ho/vouchers/VOU-STORE-D-202612-000001")).andExpect(method(HttpMethod.GET))
				.andExpect(header("X-Store-Code", "STORE-B"))
				.andRespond(withSuccess("{\"voucherNumber\":\"VOU-STORE-D-202612-000001\",\"storeCode\":\"STORE-D\","
						+ "\"rest\":17.5,\"expiryDate\":\"2027-01-12\"}", MediaType.APPLICATION_JSON));
		LiveAnswer<ForeignVoucherDTO> answer = client.foreignVoucher("VOU-STORE-D-202612-000001");
		server.verify();
		assertTrue(answer.isOk());
		assertEquals("STORE-D", answer.getBody().getStoreCode());
		assertEquals(17.5, answer.getBody().getRest());
	}

	@Test
	@DisplayName("POST .../hold sends {salesNumber, amount}; a refusal is read with its code and params")
	void hold() {
		server.expect(requestTo(BASE + "/ho/vouchers/VOU-202612-000001/hold")).andExpect(method(HttpMethod.POST))
				.andExpect(content().json("{\"salesNumber\":\"STORE-B261213001\",\"amount\":12.5}", true))
				.andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":\"known in 2 stores\",\"code\":\"FOREIGN_VOUCHER_AMBIGUOUS\","
								+ "\"params\":{\"stores\":[\"STORE-B\",\"STORE-D\"]}}"));
		LiveAnswer<ForeignVoucherDTO> answer = client.holdVoucher("VOU-202612-000001", "STORE-B261213001", 12.5);
		server.verify();
		assertTrue(answer.isAnswered());
		assertFalse(answer.isOk());
		assertEquals(409, answer.getStatus());
		assertEquals("FOREIGN_VOUCHER_AMBIGUOUS", answer.getCode());
		assertEquals("known in 2 stores", answer.getError());
		assertTrue(answer.getParams().get("stores").toString().contains("STORE-D"));
	}

	@Test
	@DisplayName("POST .../release sends {salesNumber} only; a server error is no answer, never thrown")
	void release() {
		server.expect(requestTo(BASE + "/ho/vouchers/VOU-STORE-D-202612-000001/release")).andExpect(method(HttpMethod.POST))
				.andExpect(content().json("{\"salesNumber\":\"STORE-B261213001\"}", true))
				.andRespond(withSuccess("{\"voucherNumber\":\"VOU-STORE-D-202612-000001\",\"useStatus\":\"RELEASED\"}",
						MediaType.APPLICATION_JSON));
		assertEquals("RELEASED",
				client.releaseVoucher("VOU-STORE-D-202612-000001", "STORE-B261213001").getBody().getUseStatus());
		server.verify();

		server.reset();
		server.expect(requestTo(BASE + "/ho/vouchers/VOU-STORE-D-202612-000001/release"))
				.andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
		assertFalse(client.releaseVoucher("VOU-STORE-D-202612-000001", "STORE-B261213001").isAnswered());
	}
}
