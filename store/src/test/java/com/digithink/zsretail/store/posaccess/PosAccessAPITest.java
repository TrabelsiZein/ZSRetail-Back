package com.digithink.zsretail.store.posaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.6.0, "Gestion" from a POS machine, B2: what POST /pos-access answers (the rules themselves: PosAccessServiceTest);
 * B4: POST /pos-access/end.
 */
class PosAccessAPITest {

	private final PosAccessService service = mock(PosAccessService.class);
	private final PosAccessAPI api = new PosAccessAPI(service);

	private static MockHttpServletRequest request() {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/zsretail/api/pos-access");
		request.setRemoteAddr("192.168.1.20");
		return request;
	}

	private static PosAccessAnswer visitAnswer() {
		PosAccessAnswer answer = new PosAccessAnswer();
		answer.setSameUser(false);
		answer.setToken("the-token");
		answer.setUsername("resp");
		answer.setFullName("Rim Responsable");
		answer.setPermissions(new HashSet<>(Collections.singletonList("read:home")));
		answer.setAppRoleId(2L);
		answer.setAppRoleName("RESPONSIBLE");
		answer.setAppRoleLabel("Responsable");
		answer.setIsPosRole(false);
		PosAccessAnswer.Visit visit = new PosAccessAnswer.Visit();
		visit.setHost("caissier1");
		visit.setVia("PASSWORD");
		visit.setExpiresAt(1_800_000_000_000L);
		visit.setIdleMinutes(5);
		answer.setVisit(visit);
		return answer;
	}

	@Test
	@DisplayName("POST /pos-access, with the request's URI as the token's issuer and its address for the events")
	void theCallReachesTheService() {
		assertEquals("pos-access", PosAccessAPI.class.getAnnotation(RequestMapping.class).value()[0]);
		assertTrue(Arrays.stream(PosAccessAPI.class.getDeclaredMethods())
				.anyMatch(method -> method.isAnnotationPresent(PostMapping.class)), "a POST");

		PosAccessRequest body = new PosAccessRequest("PASSWORD", "resp", "resp-pw");
		PosAccessAnswer answer = visitAnswer();
		when(service.open(body, "/zsretail/api/pos-access", "192.168.1.20")).thenReturn(answer);

		ResponseEntity<?> response = api.open(body, request());
		assertEquals(HttpStatus.OK, response.getStatusCode());
		assertSame(answer, response.getBody());
		verify(service).open(body, "/zsretail/api/pos-access", "192.168.1.20");
	}

	@Test
	@DisplayName("The answer's JSON: the login's fields plus username, sameUser and the visit's terms")
	void theAnswersJson() throws Exception {
		JsonNode json = new ObjectMapper().valueToTree(visitAnswer());
		List<String> keys = new ArrayList<>();
		json.fieldNames().forEachRemaining(keys::add);
		assertEquals(new HashSet<>(Arrays.asList("sameUser", "token", "username", "fullName", "permissions", "appRoleId",
				"appRoleName", "appRoleLabel", "isPosRole", "visit")), new HashSet<>(keys));
		assertEquals(10, keys.size());
		assertEquals("false", json.get("sameUser").toString());
		assertEquals("false", json.get("isPosRole").toString());
		assertEquals("\"the-token\"", json.get("token").toString());
		assertEquals("[\"read:home\"]", json.get("permissions").toString());
		JsonNode visit = json.get("visit");
		assertEquals(4, visit.size());
		assertEquals("\"caissier1\"", visit.get("host").toString());
		assertEquals("\"PASSWORD\"", visit.get("via").toString());
		assertEquals("1800000000000", visit.get("expiresAt").toString());
		assertEquals("5", visit.get("idleMinutes").toString());

		PosAccessAnswer same = visitAnswer();
		same.setSameUser(true);
		same.setVisit(null);
		JsonNode sameJson = new ObjectMapper().valueToTree(same);
		assertEquals("true", sameJson.get("sameUser").toString());
		assertTrue(sameJson.get("visit").isNull());
	}

	@Test
	@DisplayName("The body: mode, username and password read from JSON; an unknown field ignored as Spring does; never printed")
	void theBody() throws Exception {
		ObjectMapper mapper = new ObjectMapper()
				.configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
		PosAccessRequest body = mapper.readValue(
				"{\"mode\":\"PASSWORD\",\"username\":\"resp\",\"password\":\"S3cret-pw\",\"later\":1}",
				PosAccessRequest.class);
		assertEquals("PASSWORD", body.getMode());
		assertEquals("resp", body.getUsername());
		assertEquals("S3cret-pw", body.getPassword());
		assertFalse(body.toString().contains("S3cret-pw"), "the password is not in toString (a log line)");

		PosAccessRequest scanned = mapper.readValue("{\"mode\":\"BADGE\",\"badgeCode\":\"BDG-0042-XYZ\"}", PosAccessRequest.class);
		assertEquals("BADGE", scanned.getMode());
		assertEquals("BDG-0042-XYZ", scanned.getBadgeCode());
		assertFalse(scanned.toString().contains("BDG-0042-XYZ"), "nor the badge code");
		assertEquals("BDG-1", PosAccessRequest.badge("BDG-1").getBadgeCode());
		assertEquals("BADGE", PosAccessRequest.badge("BDG-1").getMode());
		assertFalse(visitAnswer().toString().contains("the-token"), "nor the token");
	}

	@Test
	@DisplayName("A refusal is answered {error, code, params} with its status: 400, 403 or 429 (blocked), never 401")
	void refusals() {
		List<PosAccessRefusal> refusals = Arrays.asList(
				new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.OFF_FOR_CASHIERS, "Off."),
				new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.MODE_INVALID, "Mode.", "mode", "BADGE"),
				new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.PASSWORD_REQUIRED, "Password."),
				new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.WRONG_CREDENTIALS, "Incorrect."),
				new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.ACCOUNT_INACTIVE, "Inactive."),
				new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.CASHIER_ROLE, "Cashier.", "role", "Caissier"),
				new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.NO_ROLE, "No role."),
				new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.HOST_UNKNOWN, "Host."),
				new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.BADGE_NOT_ACCEPTED, "Password only."),
				new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.BADGE_REQUIRED, "Badge."),
				new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.BADGE_UNKNOWN, "Unknown."),
				new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.BADGE_REVOKED, "Revoked."),
				new PosAccessRefusal(HttpStatus.FORBIDDEN, PosAccessRefusal.BADGE_EXPIRED, "Expired.", "blocked", true,
						"minutes", 5L),
				new PosAccessRefusal(HttpStatus.TOO_MANY_REQUESTS, PosAccessRefusal.BLOCKED, "Blocked.", "minutes", 4L));
		for (PosAccessRefusal refusal : refusals) {
			PosAccessService refusing = mock(PosAccessService.class);
			when(refusing.open(any(), eq("/zsretail/api/pos-access"), eq("192.168.1.20"))).thenThrow(refusal);
			ResponseEntity<?> response = new PosAccessAPI(refusing).open(new PosAccessRequest(), request());

			assertEquals(refusal.getStatus(), response.getStatusCode());
			assertNotEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode(), refusal.getCode());
			assertTrue(response.getStatusCode() == HttpStatus.FORBIDDEN || response.getStatusCode() == HttpStatus.BAD_REQUEST
					|| (response.getStatusCode() == HttpStatus.TOO_MANY_REQUESTS && PosAccessRefusal.BLOCKED.equals(refusal.getCode())));
			Map<?, ?> body = (Map<?, ?>) response.getBody();
			assertEquals(Arrays.asList("error", "code", "params"), new ArrayList<>(body.keySet()));
			assertEquals(refusal.getMessage(), body.get("error"));
			assertEquals(refusal.getCode(), body.get("code"));
			assertEquals(refusal.getParams(), body.get("params"));
		}
		assertEquals("BADGE", refusals.get(1).getParams().get("mode"));
		assertEquals("Caissier", refusals.get(5).getParams().get("role"));
	}

	// ─── B4: the end of a visit ─────────────────────────────────────

	@Test
	@DisplayName("B4: POST /pos-access/end gives the service the request's Authorization header (the visit's token), the"
			+ " body's reason and the address; 204, no body")
	void end() throws Exception {
		assertEquals("end", PosAccessAPI.class.getMethod("end", PosAccessEndRequest.class, HttpServletRequest.class)
				.getAnnotation(PostMapping.class).value()[0]);
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/zsretail/api/pos-access/end");
		request.setRemoteAddr("192.168.1.20");
		request.addHeader("Authorization", "Bearer the-visit-token");

		ResponseEntity<?> response = api.end(
				new ObjectMapper().readValue("{\"reason\":\"IDLE\"}", PosAccessEndRequest.class), request);
		assertEquals(HttpStatus.NO_CONTENT, response.getStatusCode());
		assertNull(response.getBody());
		verify(service).end("Bearer the-visit-token", "IDLE", "192.168.1.20");

		// no body: no reason (the event says "motif non précisé")
		assertEquals(HttpStatus.NO_CONTENT, api.end(null, request).getStatusCode());
		verify(service).end("Bearer the-visit-token", null, "192.168.1.20");
	}

	@Test
	@DisplayName("B4: POST /pos-access/end without a visit's token: 400 POS_ACCESS_NOT_A_VISIT, coded, never 401")
	void endRefused() {
		PosAccessRefusal refusal = new PosAccessRefusal(HttpStatus.BAD_REQUEST, PosAccessRefusal.NOT_A_VISIT,
				"Not a visit.");
		doThrow(refusal).when(service).end(any(), any(), any());
		ResponseEntity<?> response = api.end(new PosAccessEndRequest("MANUAL"), request());
		assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
		Map<?, ?> body = (Map<?, ?>) response.getBody();
		assertEquals(Arrays.asList("error", "code", "params"), new ArrayList<>(body.keySet()));
		assertEquals(PosAccessRefusal.NOT_A_VISIT, body.get("code"));
	}

	@Test
	@DisplayName("GET /pos-access/block: the caller's address, blocked or not, its seconds and minutes left (rounded up)")
	void theBlockRead() {
		when(service.blockedSeconds("192.168.1.20")).thenReturn(61L);
		Map<String, Object> blocked = api.block(request());
		assertEquals(Arrays.asList("blocked", "seconds", "minutes"), new ArrayList<>(blocked.keySet()));
		assertEquals(Boolean.TRUE, blocked.get("blocked"));
		assertEquals(61L, blocked.get("seconds"));
		assertEquals(2L, blocked.get("minutes"));

		when(service.blockedSeconds("192.168.1.20")).thenReturn(0L);
		Map<String, Object> free = api.block(request());
		assertEquals(Boolean.FALSE, free.get("blocked"));
		assertEquals(0L, free.get("minutes"));
	}
}
