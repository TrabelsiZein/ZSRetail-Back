package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.hamcrest.Matchers.startsWith;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import com.digithink.zsretail.core.dto.CreateLoyaltyMemberRequestDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberAnswerDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberResultDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMovementCopyDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyAnswerDTO;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.MemberFunction;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.LoyaltyLevels;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.support.InMemoryLoyalty;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.HoLoyaltyImportHooks;
import com.digithink.zsretail.headoffice.service.HoLoyaltyLevelsHooks;
import com.digithink.zsretail.headoffice.service.HoLoyaltyReceiver;
import com.digithink.zsretail.headoffice.service.HoLoyaltyService;
import com.digithink.zsretail.headoffice.service.InMemoryDownTables;
import com.digithink.zsretail.headoffice.support.InMemoryHoLoyalty;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.support.InMemoryStoreLink;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.8.0, loyalty member levels, step B3 (docs/modules/loyalty.md, "Levels (3.8.0)"): a head office and two stores whose
 * loyalty it owns (B and D), each with its own tables, the real services between them (enrolment, sales and spending
 * at a store, the push up, the head office's receiver, the copies down, the pull). The member's level and last purchase
 * through store → head office → store. Levels Member 0 / Ambassador 201 / Legend 401, 1 point per dinar.
 */
class SharedLoyaltyLevelsRoundTripTest {

	private static final String URL = "http://localhost:888/zsretail/api";
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 12, 0);
	private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules()
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
	private static final String MEMBER = "Member";
	private static final String AMBASSADOR = "Ambassador";
	private static final String LEGEND = "Legend";

	// Head office
	private final InMemoryLoyalty ho = new InMemoryLoyalty(1);
	private final InMemoryHoLoyalty hoTables = new InMemoryHoLoyalty(ho);
	private CopiesDownFeed feed;
	private HoLoyaltyService register;
	private HoLoyaltyReceiver receiver;
	private LoyaltyService hoLoyalty;
	private LoyaltyProgram hoProgram;
	private final Map<String, Store> stores = new LinkedHashMap<>();

	private StoreSide storeB;
	private StoreSide storeD;

	@BeforeEach
	void setUp() {
		CopiesDownFeed[] holder = new CopiesDownFeed[1];
		register = new HoLoyaltyService(ho.memberRepository(), ho.programRepository(), () -> holder[0]);
		feed = new InMemoryDownTables().feed(Collections.singletonList(register));
		holder[0] = feed;
		receiver = new HoLoyaltyReceiver(ho.memberRepository(), ho.programRepository(), ho.transactionRepository(),
				ho.functionRepository(), ho.customerRepository(), hoTables.aliasRepository(), hoTables.movementRepository(),
				register, () -> hoLoyalty, TransactionOperations.withoutTransaction());
		hoLoyalty = ho.loyaltyService(register);
		ho.function("CLIENT", "Client");
		stores.put("RSB", store(1L, "RSB"));
		stores.put("RSD", store(2L, "RSD"));
		LoyaltyProgram program = new LoyaltyProgram();
		program.setProgramCode("FID");
		program.setName("Fidelity");
		program.setPointsPerDinar(1.0);
		program.setPointValueMillimes(10);
		program.setMinimumRedemptionPoints(100);
		program.setMaximumRedemptionPercentage(100.0);
		program.setLevelsEnabled(true);
		program.setLevelValidityMonths(6);
		program.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel(MEMBER, 0),
				new LoyaltyProgramLevel(AMBASSADOR, 201), new LoyaltyProgramLevel(LEGEND, 401))));
		hoProgram = ho.programs.get(hoLoyalty.activateNewProgram(program).getId());

		storeB = new StoreSide("rsb", 100_000);
		storeD = new StoreSide("rsd", 200_000);
	}

	// ─── Validity 6 ──────────────────────────────────────────────

	@Test
	@DisplayName("Validity 6, store → head office → store: 250 at B Ambassador everywhere; 200 spent at D still Ambassador;"
			+ " 700 Legend everywhere")
	void validitySixAcrossTheNetwork() {
		storeB.pull();
		storeD.pull();
		String card = storeB.enrol("SAMI", "29954290");
		assertEquals(MEMBER, storeB.member(card).getLevelName(), "enrolled here with the levels on");
		storeB.push();
		assertEquals(MEMBER, ho.card(card).get().getLevelName(), "enrolled at the head office: the level at 0");

		storeB.earn(card, 250);
		assertEquals(MEMBER, storeB.member(card).getLevelName(), "validity 6: the store waits for the head office's");
		storeB.push();
		assertEquals(AMBASSADOR, ho.card(card).get().getLevelName());
		storeB.pull();
		storeD.pull();
		assertEquals(AMBASSADOR, storeB.member(card).getLevelName());
		assertEquals(AMBASSADOR, storeD.member(card).getLevelName());

		storeD.redeem(card, 200);
		storeD.push();
		assertEquals(50, ho.card(card).get().getLoyaltyPoints());
		storeB.pull();
		storeD.pull();
		for (LoyaltyMember m : Arrays.asList(ho.card(card).get(), storeB.member(card), storeD.member(card))) {
			assertEquals(AMBASSADOR, m.getLevelName(), "never lowered by a spend");
			assertEquals(50, m.getLoyaltyPoints());
		}

		storeB.earn(card, 650); // 700
		storeB.push();
		storeB.pull();
		storeD.pull();
		for (LoyaltyMember m : Arrays.asList(ho.card(card).get(), storeB.member(card), storeD.member(card))) {
			assertEquals(LEGEND, m.getLevelName());
			assertEquals(700, m.getLoyaltyPoints());
			assertNotNull(m.getLastPurchaseAt());
		}
	}

	// ─── Validity 0 ──────────────────────────────────────────────

	@Test
	@DisplayName("Validity 0: a spend at one store lowers the level at the head office and at the other store")
	void validityZeroSpendLowersEverywhere() {
		hoProgram.setLevelValidityMonths(0);
		register.afterProgramSaved(hoProgram);
		storeB.pull();
		storeD.pull();
		String card = storeB.enrol("SAMI", "29954290");
		storeB.earn(card, 250);
		assertEquals(AMBASSADOR, storeB.member(card).getLevelName(), "validity 0: the store's balance at once");
		storeB.push();
		storeD.pull();
		assertEquals(AMBASSADOR, ho.card(card).get().getLevelName());
		assertEquals(AMBASSADOR, storeD.member(card).getLevelName());

		storeD.redeem(card, 200); // 50
		assertEquals(MEMBER, storeD.member(card).getLevelName());
		storeD.push();
		assertEquals(MEMBER, ho.card(card).get().getLevelName());
		storeB.pull();
		assertEquals(MEMBER, storeB.member(card).getLevelName());
		assertEquals(50, storeB.member(card).getLoyaltyPoints());
	}

	@Test
	@DisplayName("Validity 0: the store's level counts its own movements not applied at the head office yet")
	void validityZeroCountsTheStoresPendingMovements() {
		hoProgram.setLevelValidityMonths(0);
		register.afterProgramSaved(hoProgram);
		storeB.pull();
		String card = storeB.enrol("SAMI", "29954290");
		storeB.push();
		storeB.earn(card, 450); // not pushed: the head office still has 0
		storeB.pull(); // the copy of the member (head office 0) + ours 450
		assertEquals(450, storeB.member(card).getLoyaltyPoints());
		assertEquals(LEGEND, storeB.member(card).getLevelName());
	}

	// ─── A change of the level alone; older head office / store ─

	@Test
	@DisplayName("A change of the level alone at the head office reaches the store (the copy's signature counts it)")
	void levelOnlyChangeReachesTheStore() {
		storeB.pull();
		String card = storeB.enrol("SAMI", "29954290");
		storeB.push();
		storeB.pull();
		assertEquals(MEMBER, storeB.member(card).getLevelName());

		LoyaltyMember atHo = ho.card(card).get();
		atHo.setLevelName(LEGEND); // as a later step's night job would, balance unchanged
		register.recordMember(card);
		storeB.pull();
		assertEquals(LEGEND, storeB.member(card).getLevelName());
		assertEquals(0, storeB.member(card).getLoyaltyPoints());
	}

	@Test
	@DisplayName("A copy from an older head office (no level, no last purchase) keeps the store's; an older store ignores"
			+ " the two fields")
	void olderHeadOfficeAndOlderStore() throws Exception {
		storeB.pull();
		String card = storeB.enrol("SAMI", "29954290");
		storeB.push();
		storeB.earn(card, 250);
		storeB.push();
		storeB.pull();
		LoyaltyMember here = storeB.member(card);
		assertEquals(AMBASSADOR, here.getLevelName());
		LocalDateTime purchase = here.getLastPurchaseAt();
		assertNotNull(purchase);

		LoyaltyMemberCopyDTO old = MAPPER.readValue("{\"kind\": \"MEMBER\", \"cardNumber\": \"" + card + "\","
				+ " \"firstName\": \"SAMI\", \"lastName\": \"BEN\", \"phone\": \"29954290\", \"loyaltyPoints\": 250,"
				+ " \"totalPointsEarned\": 250, \"totalPointsRedeemed\": 0, \"active\": true}", LoyaltyMemberCopyDTO.class);
		assertNull(old.getLevelName());
		storeB.writer.saveMember(old);
		assertEquals(AMBASSADOR, here.getLevelName(), "kept");
		assertEquals(purchase, here.getLastPurchaseAt(), "kept");

		// an older store reads a copy of today with a class that has no such fields: ignored (ignoreUnknown), as a strict
		// reader of this class shows for a field it does not know
		String today = HoLoyaltyService.COPY_MAPPER.writeValueAsString(LoyaltyMemberCopyDTO.of(ho.card(card).get()));
		assertTrue(today.contains("\"levelName\":\"Ambassador\""), today);
		ObjectMapper strict = new ObjectMapper().findAndRegisterModules()
				.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
		assertEquals(card, strict.readValue(today.replace("\"levelName\"", "\"aFieldOfLater\""),
				LoyaltyMemberCopyDTO.class).getCardNumber());
	}

	// ─── Last purchase at the head office ────────────────────────

	@Test
	@DisplayName("Movements arriving out of order keep the latest last purchase; a return or an adjustment sets none")
	void lastPurchaseOutOfOrder() {
		storeB.pull();
		String card = storeB.enrol("SAMI", "29954290");
		storeB.push();
		LoyaltyMember atHo = ho.card(card).get();
		Store rsb = stores.get("RSB");

		receiver.receiveMovements(rsb, Arrays.asList(movement("k2", card, "EARNED", 100, NOW.minusDays(1)),
				movement("k1", card, "EARNED", 50, NOW.minusDays(3))));
		assertEquals(NOW.minusDays(1), atHo.getLastPurchaseAt());
		receiver.receiveMovements(rsb, Collections.singletonList(movement("k0", card, "REDEEMED", 100, NOW.minusDays(5))));
		assertEquals(NOW.minusDays(1), atHo.getLastPurchaseAt(), "an older spend: kept");
		receiver.receiveMovements(rsb, Collections.singletonList(movement("k3", card, "REDEEMED", 10, NOW)));
		assertEquals(NOW, atHo.getLastPurchaseAt(), "a later spend");
		receiver.receiveMovements(rsb, Collections.singletonList(movement("k4", card, "REVERSED", 10, NOW.plusDays(1))));
		assertEquals(NOW, atHo.getLastPurchaseAt(), "a return: none");

		storeB.pull();
		assertEquals(NOW, storeB.member(card).getLastPurchaseAt(), "the head office's date reaches the store");
		storeB.member(card).setLastPurchaseAt(NOW.plusDays(2)); // a later sale of its own, not yet applied above
		register.recordMember(card);
		storeB.pull();
		assertEquals(NOW.plusDays(2), storeB.member(card).getLastPurchaseAt(), "the store keeps the later of the two");
	}

	// ─── Members arriving at the head office ─────────────────────

	@Test
	@DisplayName("A card merged at the head office (same phone): the card that keeps the points recomputed as an increase")
	void mergeRecomputedAsAnIncrease() {
		LoyaltyMember holderAtHo = ho.member("LYL-HO-000001", "SAMI", "BEN", "29954290", true, null);
		holderAtHo.setLoyaltyPoints(450);
		holderAtHo.setTotalPointsEarned(450);
		holderAtHo.setLevelName(MEMBER); // its level behind its balance (the list changed since)
		LoyaltyMemberCopyDTO sameText = new LoyaltyMemberCopyDTO();
		sameText.setCardNumber("LYL-RSB-000077");
		sameText.setFirstName("SAMI");
		sameText.setLastName("BEN");
		sameText.setPhone("29954290");
		LoyaltyMemberResultDTO result = receiver.receiveMembers(stores.get("RSB"), Collections.singletonList(sameText))
				.get(0);
		assertEquals(LoyaltyMemberResultDTO.MERGED, result.getOutcome());
		assertEquals(LEGEND, holderAtHo.getLevelName());
		assertEquals(LEGEND, result.getMember().getLevelName(), "and in the answer to the store");
	}

	// ─── Members import (B4) ─────────────────────────────────────

	@Test
	@DisplayName("A member imported at the head office (its level from its opening balance, no last purchase) reaches"
			+ " both stores with its level, through the import's own record of the copies down")
	void importedMemberReachesTheStores() {
		storeB.pull();
		storeD.pull();
		// the member as LoyaltyImportJdbc.insertMembers leaves it: created by the run, level for 300, no last purchase
		LoyaltyMember imported = ho.member("ZEN0000077", "AMIRA", "BEN SALAH", "22123456", true, null);
		imported.setCreatedBy("IMPORT:7");
		imported.setLoyaltyPoints(300);
		imported.setTotalPointsEarned(300);
		imported.setLevelName(AMBASSADOR);
		new HoLoyaltyImportHooks(feed).membersImported(Collections.singletonList("ZEN0000077"));
		storeB.pull();
		storeD.pull();
		for (LoyaltyMember m : Arrays.asList(storeB.member("ZEN0000077"), storeD.member("ZEN0000077"))) {
			assertEquals(AMBASSADOR, m.getLevelName());
			assertEquals(300, m.getLoyaltyPoints());
			assertNull(m.getLastPurchaseAt());
		}
	}

	// ─── The night run (B5) ─────────────────────────────────────

	@Test
	@DisplayName("A member whose level the head office's run changed (no purchase for 7 months: Ambassador → Member)"
			+ " reaches stores B and D, through the run's own record of the copies down")
	void reclassifiedMemberReachesTheStores() {
		storeB.pull();
		storeD.pull();
		String card = storeB.enrol("SAMI", "29954290");
		storeB.earn(card, 250);
		storeB.push();
		storeD.pull();
		storeD.redeem(card, 200); // 50 points, still Ambassador (validity 6)
		storeD.push();
		storeB.pull();
		storeD.pull();
		assertEquals(AMBASSADOR, storeB.member(card).getLevelName());
		assertEquals(AMBASSADOR, storeD.member(card).getLevelName());

		// the head office's run (LoyaltyLevelsRun, JDBC: its rules in core's LoyaltyLevelsRunTest) changes the level and
		// gives the chunk's cards to the head office's hook
		LoyaltyMember atHo = ho.card(card).get();
		atHo.setLastPurchaseAt(NOW.minusMonths(7));
		atHo.setLevelName(LoyaltyLevels.Settings.of(hoProgram).atNightRun(atHo.getLevelName(), atHo.getLoyaltyPoints(),
				atHo.getLastPurchaseAt(), NOW, false));
		assertEquals(MEMBER, atHo.getLevelName());
		new HoLoyaltyLevelsHooks(feed).levelsChanged(Collections.singletonList(card));
		storeB.pull();
		storeD.pull();
		for (LoyaltyMember m : Arrays.asList(storeB.member(card), storeD.member(card))) {
			assertEquals(MEMBER, m.getLevelName());
			assertEquals(50, m.getLoyaltyPoints());
		}
	}

	// ─── Switch off ──────────────────────────────────────────────

	@Test
	@DisplayName("Levels off: no level and no last purchase anywhere, after an enrolment, a sale, a spend, the push and the pull")
	void switchOff() {
		hoProgram.setLevelsEnabled(false);
		register.afterProgramSaved(hoProgram);
		storeB.pull();
		storeD.pull();
		String card = storeB.enrol("SAMI", "29954290");
		storeB.earn(card, 450);
		storeB.push();
		storeD.pull();
		storeD.redeem(card, 200);
		storeD.push();
		storeB.pull();
		storeD.pull();
		for (LoyaltyMember m : Arrays.asList(ho.card(card).get(), storeB.member(card), storeD.member(card))) {
			assertNull(m.getLevelName());
			assertNull(m.getLastPurchaseAt());
			assertEquals(250, m.getLoyaltyPoints());
		}
	}

	// ─── Helpers ─────────────────────────────────────────────────

	private static LoyaltyMovementCopyDTO movement(String key, String card, String type, int points, LocalDateTime date) {
		LoyaltyMovementCopyDTO m = new LoyaltyMovementCopyDTO();
		m.setKey(key);
		m.setCardNumber(card);
		m.setType(type);
		m.setPoints(points);
		m.setDelta("EARNED".equals(type) ? points : -points);
		m.setSalesNumber("RSB-" + key);
		m.setDate(date);
		return m;
	}

	private static Store store(long id, String code) {
		Store store = new Store();
		store.setId(id);
		store.setCode(code);
		store.setName("Store " + code);
		return store;
	}

	/** One store whose loyalty the head office owns: its own tables, services and link. */
	private final class StoreSide {

		final InMemoryLoyalty db;
		final InMemoryStoreLink link;
		final LoyaltyService loyalty;
		final StoreLoyaltyNetwork network;
		final LoyaltyPushService pushService;
		final CopiesDownPuller puller;
		final LoyaltyCopyWriter writer;
		final MemberFunction client;
		int sales;

		StoreSide(String code, long firstId) {
			db = new InMemoryLoyalty(firstId);
			link = new InMemoryStoreLink(db);
			RestTemplate rest = new RestTemplate();
			MockRestServiceServer server = MockRestServiceServer.bindTo(rest).build();
			server.expect(ExpectedCount.manyTimes(), requestTo(startsWith(URL))).andRespond(r -> headOffice(r));
			GeneralSetupService setup = new GeneralSetupService() {
				@Override
				public String findValueByCode(String key) {
					return code;
				}
			};
			HeadOfficeClient headOffice = new HeadOfficeClient(rest, setup, URL, "key", "3.8.0");
			client = db.function("CLIENT", "Client");
			HeadOfficeLinkStatus linkStatus = new HeadOfficeLinkStatus();
			LoyaltyFreshness freshness = new LoyaltyFreshness(() -> NOW);
			StoreLoyaltyHooks hooks = new StoreLoyaltyHooks(headOffice, db.memberRepository(), link.memberCopyRepository(),
					linkStatus, freshness);
			loyalty = db.loyaltyService(hooks);
			writer = new LoyaltyCopyWriter(db.memberRepository(), db.programRepository(), db.functionRepository(),
					db.customerRepository(), link.memberCopyRepository(), link.movementCopyRepository());
			LoyaltyDownHandler handler = new LoyaltyDownHandler(writer, link.downRecordLog(),
					TransactionOperations.withoutTransaction());
			puller = new CopiesDownPuller(headOffice, Collections.singletonList(handler), link.cursorRepository(),
					link.exchangeLog(), TransactionOperations.withoutTransaction());
			network = new StoreLoyaltyNetwork(headOffice, loyalty, db.memberRepository(), db.functionRepository(),
					db.customerRepository(), writer, linkStatus, freshness, TransactionOperations.withoutTransaction());
			pushService = new LoyaltyPushService(headOffice, link.memberCopyRepository(), link.movementCopyRepository(),
					db.memberRepository(), writer, link.exchangeLog(), TransactionOperations.withoutTransaction(),
					() -> NOW, 60);
		}

		void pull() {
			assertNotNull(puller.runCycle());
		}

		void push() {
			pushService.runCycle();
		}

		String enrol(String first, String phone) {
			CreateLoyaltyMemberRequestDTO r = new CreateLoyaltyMemberRequestDTO();
			r.setFirstName(first);
			r.setLastName("BEN");
			r.setPhone(phone);
			r.setMemberFunctionId(client.getId());
			return network.enrol(r).getCardNumber();
		}

		LoyaltyMember member(String card) {
			return db.card(card).get();
		}

		void earn(String card, double total) {
			loyalty.earnPoints(member(card).getId(), sale(total), null);
		}

		void redeem(String card, int points) {
			loyalty.redeemPoints(member(card).getId(), points, sale(100.0), null);
		}

		private SalesHeader sale(double total) {
			SalesHeader sale = new SalesHeader();
			sale.setId(db.nextId());
			sale.setSalesNumber("S-" + (++sales));
			sale.setTotalAmount(total);
			return sale;
		}
	}

	/** The head office behind /ho/**: the calling store from X-Store-Code, the real services. */
	private ClientHttpResponse headOffice(ClientHttpRequest request) throws IOException {
		MockClientHttpRequest call = (MockClientHttpRequest) request;
		Store store = stores.get(call.getHeaders().getFirst("X-Store-Code").trim().toUpperCase());
		String path = call.getURI().getPath().substring("/zsretail/api".length());
		MultiValueMap<String, String> query = UriComponentsBuilder.fromUri(call.getURI()).build().getQueryParams();
		Object answer;
		if (call.getMethod() == HttpMethod.GET && path.equals("/ho/down/loyalty")) {
			answer = feed.pull(store, "loyalty", decode(query.getFirst("cursor")),
					Integer.valueOf(query.getFirst("limit")));
		} else if (call.getMethod() == HttpMethod.GET && path.equals("/ho/loyalty/members/by-phone")) {
			answer = receiver.checkPhone(decode(query.getFirst("phone")));
		} else if (call.getMethod() == HttpMethod.POST && path.equals("/ho/loyalty/members")) {
			List<LoyaltyMemberCopyDTO> sent = Arrays.asList(MAPPER.readValue(call.getBodyAsString(),
					LoyaltyMemberCopyDTO[].class));
			answer = new LoyaltyMemberAnswerDTO(receiver.receiveMembers(store, sent));
		} else if (call.getMethod() == HttpMethod.POST && path.equals("/ho/loyalty/movements")) {
			answer = new SalesCopyAnswerDTO(receiver.receiveMovements(store,
					Arrays.asList(MAPPER.readValue(call.getBodyAsString(), LoyaltyMovementCopyDTO[].class))));
		} else if (call.getMethod() == HttpMethod.GET && path.startsWith("/ho/loyalty/members/")) {
			answer = receiver.findMember(decode(path.substring("/ho/loyalty/members/".length())));
		} else {
			return withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
					.body(MAPPER.writeValueAsString(Collections.singletonMap("error", "no route " + path)))
					.createResponse(request);
		}
		return withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
				.body(HoLoyaltyService.COPY_MAPPER.writeValueAsString(answer)).createResponse(request);
	}

	private static String decode(String value) {
		return value == null ? null : URLDecoder.decode(value, StandardCharsets.UTF_8);
	}
}
