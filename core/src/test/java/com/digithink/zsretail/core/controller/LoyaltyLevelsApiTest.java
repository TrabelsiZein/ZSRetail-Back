package com.digithink.zsretail.core.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.exception.LoyaltyLevelRefusal;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.service.LoyaltyMemberNetwork;
import com.digithink.zsretail.core.support.InMemoryLoyalty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.8.0, loyalty member levels, step B1: what the programme's API answers about the levels. A level's starting points
 * or the validity that is not a whole number is refused while the JSON is read (Jackson would cut 10.5 to 10 without a
 * word); each refusal is 400 {error, code, params}; a store whose loyalty the head office owns keeps the programme
 * read-only (409, as before).
 */
class LoyaltyLevelsApiTest {

	private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
	private InMemoryLoyalty db;
	private LoyaltyAPI api;
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		db = new InMemoryLoyalty(100);
		api = new LoyaltyAPI();
		InMemoryLoyalty.inject(api, "loyaltyService", db.loyaltyService(null));
		mvc = MockMvcBuilders.standaloneSetup(api).build();
	}

	// ─── The JSON reading ────────────────────────────────────────

	@Test
	@DisplayName("Reading: whole numbers pass (1000, 1000.0, \"12\"); an empty validity is 0; an empty start is no start")
	void wholeNumbersRead() throws Exception {
		LoyaltyProgram p = json.readValue("{\"levelValidityMonths\": \"\", \"levels\": [{\"name\": \"A\", \"minPoints\": 1000.0},"
				+ " {\"name\": \"B\", \"minPoints\": \" 12 \"}, {\"name\": \"C\", \"minPoints\": \"\"}]}", LoyaltyProgram.class);
		assertEquals(0, p.getLevelValidityMonths());
		assertEquals(1000, p.getLevels().get(0).getMinPoints());
		assertEquals(12, p.getLevels().get(1).getMinPoints());
		assertNull(p.getLevels().get(2).getMinPoints());
		assertEquals(6, json.readValue("{\"levelValidityMonths\": 6.0}", LoyaltyProgram.class).getLevelValidityMonths());
		assertNull(json.readValue("{\"levelValidityMonths\": null}", LoyaltyProgram.class).getLevelValidityMonths());
		assertNull(json.readValue("{}", LoyaltyProgram.class).getLevels());
	}

	@Test
	@DisplayName("Reading: a decimal, a text or a number too big is refused with its code")
	void notWholeRefused() {
		String[][] cases = {
				{ "{\"levels\": [{\"name\": \"A\", \"minPoints\": 10.5}]}", LoyaltyLevelRefusal.MIN_POINTS_INVALID },
				{ "{\"levels\": [{\"name\": \"A\", \"minPoints\": \"abc\"}]}", LoyaltyLevelRefusal.MIN_POINTS_INVALID },
				{ "{\"levels\": [{\"name\": \"A\", \"minPoints\": 99999999999}]}", LoyaltyLevelRefusal.MIN_POINTS_INVALID },
				{ "{\"levels\": [{\"name\": \"A\", \"minPoints\": true}]}", LoyaltyLevelRefusal.MIN_POINTS_INVALID },
				{ "{\"levelValidityMonths\": 1.5}", LoyaltyLevelRefusal.VALIDITY_INVALID },
				{ "{\"levelValidityMonths\": \"douze\"}", LoyaltyLevelRefusal.VALIDITY_INVALID } };
		for (String[] c : cases) {
			JsonMappingException e = assertThrows(JsonMappingException.class, () -> json.readValue(c[0], LoyaltyProgram.class),
					c[0]);
			assertEquals(c[1], refusal(e).getCode(), c[0]);
		}
	}

	// ─── The answers ─────────────────────────────────────────────

	@Test
	@DisplayName("POST /programs: a decimal start is 400 with its code, nothing saved")
	void decimalRefusedAtTheDoor() throws Exception {
		MockHttpServletResponse r = send(post("/loyalty/programs"), "{\"name\": \"P\", \"levelsEnabled\": true, "
				+ "\"levels\": [{\"name\": \"Bronze\", \"minPoints\": 0}, {\"name\": \"Or\", \"minPoints\": 10.5}]}");
		assertEquals(400, r.getStatus());
		Map<String, Object> body = body(r);
		assertEquals(LoyaltyLevelRefusal.MIN_POINTS_INVALID, body.get("code"));
		assertTrue(((Map<?, ?>) body.get("params")).containsKey("value"));
		assertTrue(db.programs.isEmpty());
	}

	@Test
	@DisplayName("POST and PUT /programs: levels on and invalid are 400 {error, code, params}; valid ones are saved")
	void refusalsAnswered() throws Exception {
		MockHttpServletResponse r = send(post("/loyalty/programs"), "{\"name\": \"P\", \"levelsEnabled\": true, "
				+ "\"levels\": [{\"name\": \"Argent\", \"minPoints\": 1000}]}");
		assertEquals(400, r.getStatus());
		assertEquals(LoyaltyLevelRefusal.NONE_AT_ZERO, body(r).get("code"));

		r = send(post("/loyalty/programs"), "{\"name\": \"P\", \"levelsEnabled\": true, \"levelValidityMonths\": 12, "
				+ "\"levels\": [{\"name\": \"Or\", \"minPoints\": 5000}, {\"name\": \"Bronze\", \"minPoints\": 0}]}");
		assertEquals(201, r.getStatus());
		Map<String, Object> created = body(r);
		assertEquals(Boolean.TRUE, created.get("levelsEnabled"));
		assertEquals(12, created.get("levelValidityMonths"));
		assertEquals("Bronze", ((Map<?, ?>) ((java.util.List<?>) created.get("levels")).get(0)).get("name"));
		Long id = ((Number) created.get("id")).longValue();

		r = send(put("/loyalty/programs/" + id), "{\"levels\": [{\"name\": \"Bronze\", \"minPoints\": 0},"
				+ " {\"name\": \"bronze\", \"minPoints\": 10}]}");
		assertEquals(400, r.getStatus());
		Map<String, Object> refused = body(r);
		assertEquals(LoyaltyLevelRefusal.NAME_DUPLICATE, refused.get("code"));
		assertEquals(2, ((Map<?, ?>) refused.get("params")).get("level"));
		assertTrue(refused.get("error") instanceof String);

		r = send(put("/loyalty/programs/" + id), "{\"levelValidityMonths\": 2.5}");
		assertEquals(400, r.getStatus());
		assertEquals(LoyaltyLevelRefusal.VALIDITY_INVALID, body(r).get("code"));
		assertEquals(12, db.programs.get(id).getLevelValidityMonths());
	}

	@Test
	@DisplayName("Another unreadable body is answered as before (Spring's 400), not as a level refusal")
	void otherUnreadableBodyAsBefore() throws Exception {
		MockHttpServletResponse r = send(post("/loyalty/programs"), "{\"name\": ");
		assertEquals(400, r.getStatus());
		assertEquals("", r.getContentAsString());
	}

	@Test
	@DisplayName("A store whose loyalty the head office owns: the levels are read-only there too (409, nothing changed)")
	void readOnlyAtAStore() throws Exception {
		LoyaltyProgram p = db.program("HO-1", 1.0, true, RecordOrigin.HEAD_OFFICE);
		p.setLevels(new java.util.ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Bronze", 0))));
		InMemoryLoyalty.inject(api, "network", mock(LoyaltyMemberNetwork.class));
		MockHttpServletResponse r = send(put("/loyalty/programs/" + p.getId()), "{\"levelsEnabled\": true, "
				+ "\"levels\": [{\"name\": \"Bronze\", \"minPoints\": 0}, {\"name\": \"Or\", \"minPoints\": 10}]}");
		assertEquals(409, r.getStatus());
		assertEquals(1, p.getLevels().size());
		assertNull(p.getLevelsEnabled());
		assertEquals(409, send(post("/loyalty/programs"), "{\"name\": \"P\"}").getStatus());
	}

	// ─── Helpers ─────────────────────────────────────────────────

	private MockHttpServletResponse send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
			String body) throws Exception {
		return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(body))
				.andReturn().getResponse();
	}

	private Map<String, Object> body(MockHttpServletResponse r) throws Exception {
		return json.readValue(r.getContentAsString(), new TypeReference<Map<String, Object>>() {
		});
	}

	private static LoyaltyLevelRefusal refusal(Throwable e) {
		for (Throwable cause = e; cause != null; cause = cause.getCause()) {
			if (cause instanceof LoyaltyLevelRefusal) {
				return (LoyaltyLevelRefusal) cause;
			}
		}
		throw new AssertionError("no LoyaltyLevelRefusal in " + e);
	}
}
