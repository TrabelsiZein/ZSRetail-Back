package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.hamcrest.Matchers.startsWith;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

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
import com.digithink.zsretail.core.dto.LoyaltyMemberDTO;
import com.digithink.zsretail.core.exception.LoyaltyRedeemRefusal;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberAnswerDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberEditDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberResultDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMovementCopyDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyProgramCopyDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyPointsAdjustDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyAnswerDTO;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.LoyaltyTransaction;
import com.digithink.zsretail.core.model.MemberFunction;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.LoyaltyCardException;
import com.digithink.zsretail.core.service.LoyaltyCardPlaces;
import com.digithink.zsretail.core.service.LoyaltyCardRefusal;
import com.digithink.zsretail.core.service.LoyaltyLevels;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.support.InMemoryLoyalty;
import com.digithink.zsretail.headoffice.model.HoLoyaltyAlias;
import com.digithink.zsretail.headoffice.model.HoLoyaltyMovement;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.HoLoyaltyReceiver;
import com.digithink.zsretail.headoffice.service.HoLoyaltyService;
import com.digithink.zsretail.headoffice.service.InMemoryDownTables;
import com.digithink.zsretail.headoffice.support.InMemoryHoLoyalty;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LinkJobRun;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.enumeration.LinkJobResult;
import com.digithink.zsretail.store.holink.enumeration.SalesCopyStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;
import com.digithink.zsretail.store.holink.model.LinkExchange;
import com.digithink.zsretail.store.holink.model.LoyaltyMemberCopy;
import com.digithink.zsretail.store.holink.model.LoyaltyMovementCopy;
import com.digithink.zsretail.store.holink.scheduler.LoyaltyPushJob;
import com.digithink.zsretail.store.support.InMemoryStoreLink;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Head office plan, step 4: shared loyalty end to end. A real store side (LoyaltyService with StoreLoyaltyHooks,
 * StoreLoyaltyNetwork, LoyaltyPushService, CopiesDownPuller with LoyaltyDownHandler, the real HeadOfficeClient) talks
 * through MockRestServiceServer to a real head office side (HoLoyaltyReceiver, HoLoyaltyService, CopiesDownFeed), each
 * over its own in-memory tables, with different ids. The head office can be stopped (connection refused) or lose an
 * answer after applying it. Enrol online and offline, merge with points moved, movements applied once, the balance
 * never backwards and never below zero, local members switched off, the store's rights. No Spring context.
 */
class SharedLoyaltyRoundTripTest {

	private static final String URL = "http://localhost:888/zsretail/api";
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 3, 12, 0);
	private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules()
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

	// Head office
	private final InMemoryLoyalty ho = new InMemoryLoyalty(1);
	private final InMemoryHoLoyalty hoTables = new InMemoryHoLoyalty(ho);
	private CopiesDownFeed feed;
	private HoLoyaltyReceiver receiver;
	private LoyaltyService hoLoyalty;
	private final Map<String, Store> stores = new LinkedHashMap<>();

	// Store RS01
	private final InMemoryLoyalty db = new InMemoryLoyalty(100_000);
	private final InMemoryStoreLink link = new InMemoryStoreLink(db);
	private LoyaltyService storeLoyalty;
	private StoreLoyaltyNetwork network;
	private LoyaltyPushService push;
	private CopiesDownPuller puller;
	private LoyaltyCopyWriter writer; // 3.8.0: a copy from an older head office, given to it directly
	private MemberFunction storeClient;
	private String storeCode = "rs01";
	private final HeadOfficeLinkStatus linkStatus = new HeadOfficeLinkStatus();
	private LocalDateTime clock = NOW;
	private final LoyaltyFreshness freshness = new LoyaltyFreshness(() -> clock);

	// The line between them
	private boolean headOfficeDown;
	private boolean loseNextMovementAnswer;
	/** 3.7.0: when set, the head office rejects every member sent up with this message (as a message quoting a name). */
	private String rejectMembersWith;
	private final List<String> calls = new ArrayList<>();

	@BeforeEach
	void setUp() {
		CopiesDownFeed[] holder = new CopiesDownFeed[1];
		HoLoyaltyService register = new HoLoyaltyService(ho.memberRepository(), ho.programRepository(),
				() -> holder[0]);
		feed = new InMemoryDownTables().feed(Collections.singletonList(register));
		holder[0] = feed;
		receiver = new HoLoyaltyReceiver(ho.memberRepository(), ho.programRepository(), ho.transactionRepository(),
				ho.functionRepository(), ho.customerRepository(), hoTables.aliasRepository(), hoTables.movementRepository(),
				register, () -> hoLoyalty, TransactionOperations.withoutTransaction());
		hoLoyalty = ho.loyaltyService(register);
		ho.function("CLIENT", "Client");
		stores.put("RS01", store(1L, "RS01"));
		stores.put("RS02", store(2L, "RS02"));
		LoyaltyProgram program = new LoyaltyProgram();
		program.setProgramCode("FID");
		program.setName("Fidelity");
		program.setPointsPerDinar(1.0);
		hoLoyalty.activateNewProgram(program);

		RestTemplate rest = new RestTemplate();
		MockRestServiceServer server = MockRestServiceServer.bindTo(rest).build();
		server.expect(ExpectedCount.manyTimes(), requestTo(startsWith(URL))).andRespond(this::headOffice);
		GeneralSetupService setup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return storeCode;
			}
		};
		HeadOfficeClient client = new HeadOfficeClient(rest, setup, URL, "key", "2.1.0");
		storeClient = db.function("CLIENT", "Client");
		StoreLoyaltyHooks hooks = new StoreLoyaltyHooks(client, db.memberRepository(), link.memberCopyRepository(),
				linkStatus, freshness);
		storeLoyalty = db.loyaltyService(hooks);
		writer = new LoyaltyCopyWriter(db.memberRepository(), db.programRepository(),
				db.functionRepository(), db.customerRepository(), link.memberCopyRepository(),
				link.movementCopyRepository());
		LoyaltyDownHandler handler = new LoyaltyDownHandler(writer, link.downRecordLog(),
				TransactionOperations.withoutTransaction());
		puller = new CopiesDownPuller(client, Collections.singletonList(handler), link.cursorRepository(),
				link.exchangeLog(), TransactionOperations.withoutTransaction());
		network = new StoreLoyaltyNetwork(client, storeLoyalty, db.memberRepository(), db.functionRepository(),
				db.customerRepository(), writer, linkStatus, freshness, TransactionOperations.withoutTransaction());
		push = new LoyaltyPushService(client, link.memberCopyRepository(), link.movementCopyRepository(),
				db.memberRepository(), writer, link.exchangeLog(), TransactionOperations.withoutTransaction(),
				() -> NOW, 60);
	}

	// ─── Enrol ───────────────────────────────────────────────────

	@Test
	@DisplayName("Enrol online, new phone: created here LYL-RS01-000001 (store code uppercase), sent up, created there")
	void enrolOnlineNewPhone() {
		pull();
		LoyaltyMemberDTO created = network.enrol(request("SAMI", "29 954 290"));
		assertEquals("LYL-RS01-000001", created.getCardNumber());
		assertTrue(calls.contains("GET by-phone 29954290"), calls.toString());
		LoyaltyMember local = db.card("LYL-RS01-000001").get();
		assertEquals(RecordOrigin.HEAD_OFFICE, local.getOrigin());
		assertEquals(SalesCopyStatus.PENDING, link.memberCopyOf("LYL-RS01-000001").getStatus());
		assertFalse(ho.card("LYL-RS01-000001").isPresent(), "sent by the job, not at enrol");

		push.runCycle();
		LoyaltyMemberCopy row = link.memberCopyOf("LYL-RS01-000001");
		assertEquals(SalesCopyStatus.SENT, row.getStatus());
		assertEquals(LoyaltyMemberResultDTO.CREATED, row.getOutcome());
		LoyaltyMember atHeadOffice = ho.card("LYL-RS01-000001").get();
		assertEquals("29954290", atHeadOffice.getPhone());
		assertEquals("CLIENT", atHeadOffice.getMemberFunction().getCode());
		assertEquals("LYL-RS01-000002", network.enrol(request("ALI", "22984935")).getCardNumber());
	}

	@Test
	@DisplayName("Enrol online, known phone: refused with today's message naming the network card, that member saved here")
	void enrolOnlineKnownPhone() {
		hoLoyalty.createMember(hoRequest("SAMI", "29954290"));
		IllegalStateException e = assertThrows(IllegalStateException.class,
				() -> network.enrol(request("Sami", "+216 29 954 290")));
		assertEquals("Ce numéro est déjà utilisé par la carte LYL-HO-000001 (SAMI BEN)", e.getMessage());
		LoyaltyMember saved = db.card("LYL-HO-000001").get();
		assertEquals(RecordOrigin.HEAD_OFFICE, saved.getOrigin());
		assertEquals(storeClient.getId(), saved.getMemberFunction().getId(), "the store's own function of that code");
		assertTrue(link.memberCopies.isEmpty(), "no card created here");
		assertEquals(1, storeLoyalty.searchMembers("2995").getMembers().size(), "the cashier finds it");
	}

	@Test
	@DisplayName("3.7.0: an Arabic name through the link: copied down (the member, its down record's name), sent up, and"
			+ " quoted in a head office rejection (the member copy's last error, the exchange log's error), every character kept")
	void arabicNameThroughTheLink() {
		CreateLoyaltyMemberRequestDTO arabic = hoRequest("سامي", "29954290");
		arabic.setLastName("بن علي");
		hoLoyalty.createMember(arabic);
		pull();
		LoyaltyMember here = db.card("LYL-HO-000001").get();
		assertEquals("سامي", here.getFirstName());
		assertEquals("بن علي", here.getLastName());
		DownRecord row = link.downRecords.values().stream()
				.filter(r -> r.getDomain() == DataDomain.LOYALTY && r.getRecordCode().endsWith("LYL-HO-000001")).findFirst()
				.get();
		assertEquals("سامي بن علي", row.getRecordName(), "hol_down_record.record_name");

		CreateLoyaltyMemberRequestDTO up = request("ليلى", "22984935");
		up.setLastName("الطرابلسي");
		String card = network.enrol(up).getCardNumber();
		String message = "Ce numéro est déjà utilisé par la carte LYL-HO-000001 (سامي بن علي)";
		rejectMembersWith = message;
		push.runCycle();
		LoyaltyMemberCopy copy = link.memberCopyOf(card);
		assertEquals(SalesCopyStatus.ERROR, copy.getStatus());
		assertEquals(message, copy.getLastError(), "hol_loyalty_member_copy.last_error");
		LinkExchange exchange = link.exchanges.get(link.exchanges.size() - 1);
		assertEquals(card + ": " + message, exchange.getError(), "hol_exchange_log.error");

		rejectMembersWith = null;
		push.runCycle();
		assertEquals("ليلى", ho.card(card).get().getFirstName(), "sent up as it is");
		assertEquals("الطرابلسي", ho.card(card).get().getLastName());
	}

	@Test
	@DisplayName("Enrol offline: created here, checked here only (a switched-off local card does not count); sent when back")
	void enrolOffline() {
		db.member("LYL-000004", "OLD", "LOCAL", "29954290", false, null);
		headOfficeDown = true;
		LoyaltyMemberDTO created = network.enrol(request("SAMI", "29954290"));
		assertEquals("LYL-RS01-000001", created.getCardNumber());
		IllegalStateException again = assertThrows(IllegalStateException.class,
				() -> network.enrol(request("SAMI", "29954290")));
		assertEquals("Ce numéro est déjà utilisé par la carte LYL-RS01-000001 (SAMI BEN)", again.getMessage());

		LoyaltyPushService.Cycle down = push.runCycle();
		assertFalse(down.isDelivered());
		LoyaltyMemberCopy row = link.memberCopyOf("LYL-RS01-000001");
		assertEquals(SalesCopyStatus.PENDING, row.getStatus());
		assertEquals(0, row.getAttempts(), "an unreachable head office is not an attempt");
		assertEquals(LinkJobResult.ERROR, link.exchanges.get(link.exchanges.size() - 1).getResult());

		headOfficeDown = false;
		push.runCycle();
		assertEquals(SalesCopyStatus.SENT, row.getStatus());
		assertTrue(ho.card("LYL-RS01-000001").isPresent());
	}

	// ─── 3.7.0, step 2a: a card number typed at the store ────────

	private CreateLoyaltyMemberRequestDTO typed(String card, String first, String phone) {
		CreateLoyaltyMemberRequestDTO r = request(first, phone);
		r.setCardNumber(card);
		return r;
	}

	private String refusedAtStore(String card, String phone, int status) {
		LoyaltyCardException e = assertThrows(LoyaltyCardException.class,
				() -> network.enrol(typed(card, "SAMI", phone)));
		assertEquals(status, e.getRefusal().getStatus(), e.getRefusal().toString());
		assertFalse(db.card(card).isPresent(), "nothing saved here");
		assertTrue(link.memberCopies.isEmpty(), "nothing queued for the head office");
		return e.getRefusal().getCode();
	}

	@Test
	@DisplayName("3.7.0: a card typed at a network store is created at the head office first (by this store), then here;"
			+ " the copy coming down is quiet (no LOCAL_CARD, no second member); the push answered EXISTS")
	void typedCardOnline() {
		pull();
		LoyaltyMemberDTO created = network.enrol(typed(" ZEN00012345 ", "SAMI", "29954290"));
		assertEquals("ZEN00012345", created.getCardNumber());
		LoyaltyMember there = ho.card("ZEN00012345").get();
		assertEquals("STORE:RS01", there.getCreatedBy(), "created at enrol, not by the job");
		assertEquals(0, there.getLoyaltyPoints());
		LoyaltyMember here = db.card("ZEN00012345").get();
		assertEquals(RecordOrigin.HEAD_OFFICE, here.getOrigin());
		assertEquals(SalesCopyStatus.PENDING, link.memberCopyOf("ZEN00012345").getStatus());

		pull();
		List<DownRecord> down = link.downRecords.values().stream()
				.filter(r -> r.getDomain() == DataDomain.LOYALTY && r.getRecordCode().endsWith("ZEN00012345"))
				.collect(Collectors.toList());
		assertFalse(down.isEmpty(), "the head office's copy came down");
		down.forEach(r -> assertEquals(DownRecordStatus.APPLIED, r.getStatus(), r.getReason()));
		assertEquals(1, db.members.values().stream().filter(m -> "ZEN00012345".equals(m.getCardNumber())).count());
		assertEquals(here.getId(), db.card("ZEN00012345").get().getId(), "the same member, updated in place");

		push.runCycle();
		LoyaltyMemberCopy row = link.memberCopyOf("ZEN00012345");
		assertEquals(SalesCopyStatus.SENT, row.getStatus());
		assertEquals(LoyaltyMemberResultDTO.EXISTS, row.getOutcome(), "this store's own card sent again");
		assertEquals(1, ho.members.values().stream().filter(m -> "ZEN00012345".equals(m.getCardNumber())).count());
	}

	@Test
	@DisplayName("3.7.0: a card typed with the head office unreachable: 503 LOYALTY_CARD_NEEDS_HEAD_OFFICE, nothing saved;"
			+ " an empty card still works offline")
	void typedCardOffline() {
		headOfficeDown = true;
		assertEquals(LoyaltyCardRefusal.NEEDS_HEAD_OFFICE, refusedAtStore("ZEN00012345", "29954290", 503));
		assertEquals("LYL-RS01-000001", network.enrol(request("SAMI", "29954290")).getCardNumber());
	}

	@Test
	@DisplayName("3.7.0, two stores: a card another store (or the head office) created is refused to this one,"
			+ " LOYALTY_CARD_TAKEN; the store that created it sending it again gets EXISTS")
	void typedCardTwoStores() {
		LoyaltyMemberCopyDTO fromRs02 = new LoyaltyMemberCopyDTO();
		fromRs02.setCardNumber("ZEN00012345");
		fromRs02.setFirstName("AMEL");
		fromRs02.setLastName("TRABELSI");
		fromRs02.setPhone("22333444");
		assertEquals(LoyaltyMemberResultDTO.CREATED,
				receiver.receiveMembers(stores.get("RS02"), Collections.singletonList(fromRs02)).get(0).getOutcome());

		calls.clear();
		assertEquals(LoyaltyCardRefusal.TAKEN, refusedAtStore("ZEN00012345", "29954290", 409));
		assertTrue(calls.contains("POST members"), "refused by the head office: " + calls);
		pull();
		calls.clear();
		assertEquals(LoyaltyCardRefusal.TAKEN, refusedAtStore("zen00012345", "29954290", 409));
		assertFalse(calls.contains("POST members"), "known here too once copied down, any case: " + calls);

		LoyaltyMemberCopyDTO again = new LoyaltyMemberCopyDTO();
		again.setCardNumber("ZEN00012345");
		again.setFirstName("AMEL");
		again.setLastName("TRABELSI");
		LoyaltyMemberResultDTO fromRs01 = receiver.receiveMembers(stores.get("RS01"), Collections.singletonList(again))
				.get(0);
		assertFalse(fromRs01.isAccepted());
		assertEquals(LoyaltyCardRefusal.TAKEN, fromRs01.getCode());
		assertEquals(LoyaltyMemberResultDTO.EXISTS,
				receiver.receiveMembers(stores.get("RS02"), Collections.singletonList(again)).get(0).getOutcome());

		hoLoyalty.createMember(typedHo("HO0001", "ZED", "23333999"));
		assertEquals(LoyaltyCardRefusal.TAKEN, refusedAtStore("HO0001", "29954290", 409),
				"created at the head office: refused to every store");
		assertEquals("ZED", ho.card("HO0001").get().getFirstName(), "untouched");
	}

	private CreateLoyaltyMemberRequestDTO typedHo(String card, String first, String phone) {
		CreateLoyaltyMemberRequestDTO r = hoRequest(first, phone);
		r.setCardNumber(card);
		return r;
	}

	@Test
	@DisplayName("3.7.0: the head office runs the whole check on a typed card: a card merged there by another store"
			+ " (MERGED), a head office convention card, item code or badge, each refused with its code")
	void typedCardCheckedAtHeadOffice() {
		HoLoyaltyAlias alias = new HoLoyaltyAlias();
		alias.setCardNumber("ZEN00077777");
		alias.setMemberId(1L);
		alias.setStoreId(stores.get("RS02").getId());
		hoTables.aliasRepository().save(alias);
		ho.holdElsewhere(LoyaltyCardPlaces.Place.CONVENTION, "CNV-0001");
		ho.holdElsewhere(LoyaltyCardPlaces.Place.ITEM_CODE, "ART0001");
		ho.holdElsewhere(LoyaltyCardPlaces.Place.BADGE, "BDG0001");
		assertEquals(LoyaltyCardRefusal.MERGED, refusedAtStore("ZEN00077777", "29954290", 409));
		assertEquals(LoyaltyCardRefusal.CONVENTION, refusedAtStore("CNV-0001", "29954290", 409));
		assertEquals(LoyaltyCardRefusal.ITEM_CODE, refusedAtStore("ART0001", "29954290", 409));
		assertEquals(LoyaltyCardRefusal.BADGE, refusedAtStore("BDG0001", "29954290", 409));
		assertFalse(ho.card("CNV-0001").isPresent());

		db.holdElsewhere(LoyaltyCardPlaces.Place.BARCODE, "6190000000017");
		calls.clear();
		assertEquals(LoyaltyCardRefusal.BARCODE, refusedAtStore("6190000000017", "29954290", 409));
		assertEquals(LoyaltyCardRefusal.LOYALTY_RANGE, refusedAtStore("LYL-RS02-000001", "29954290", 400));
		assertFalse(calls.contains("POST members"), "refused here, never sent: " + calls);
	}

	@Test
	@DisplayName("3.7.0: a member change carrying another card: LOYALTY_CARD_IMMUTABLE, before any call; its own card"
			+ " (any case) goes through")
	void typedCardNeverChanges() {
		stores.get("RS01").setCanEditMembers(true);
		hoLoyalty.createMember(hoRequest("SAMI", "29954290"));
		pull();
		Long id = db.card("LYL-HO-000001").get().getId();
		int before = calls.size();
		LoyaltyCardException e = assertThrows(LoyaltyCardException.class,
				() -> network.edit(id, typed("ZEN00012345", "SAMI", "29954290")));
		assertEquals(LoyaltyCardRefusal.IMMUTABLE, e.getRefusal().getCode());
		assertEquals(before, calls.size(), "no call");
		network.edit(id, typed("lyl-ho-000001", "SAMIR", "29954290"));
		assertEquals("SAMIR", ho.card("LYL-HO-000001").get().getFirstName());
	}

	// ─── Merge ───────────────────────────────────────────────────

	@Test
	@DisplayName("Upload then merge: the local card deactivated, the surviving card here with its points plus ours; ours moved there")
	void mergeMovesPoints() {
		pull();
		hoLoyalty.createMember(hoRequest("SAMI", "29954290"));
		ho.card("LYL-HO-000001").get().setLoyaltyPoints(300);
		headOfficeDown = true;
		String card = network.enrol(request("SAMI", "29954290")).getCardNumber();
		assertEquals("LYL-RS01-000001", card);
		LoyaltyTransaction earned = earn(card, 100.0, "RS01-20261003-0001");
		assertEquals(100, db.card(card).get().getLoyaltyPoints());

		headOfficeDown = false;
		LoyaltyPushService.Cycle cycle = push.runCycle();
		assertEquals(1, cycle.getMerged());
		LoyaltyMemberCopy row = link.memberCopyOf(card);
		assertEquals(LoyaltyMemberResultDTO.MERGED, row.getOutcome());
		assertEquals("LYL-HO-000001", row.getSurvivingCardNumber());
		assertFalse(db.card(card).get().getActive(), "the local duplicate is deactivated");
		// The movement was sent in the same cycle, after the member, to the alias: applied to the surviving member
		assertEquals(SalesCopyStatus.SENT, link.movementOf(earned).getStatus());
		assertEquals(400, ho.card("LYL-HO-000001").get().getLoyaltyPoints());
		assertTrue(ho.transactions.get(ho.transactions.size() - 1).getDescription().contains("card " + card));
		LoyaltyMember surviving = db.card("LYL-HO-000001").get();
		assertEquals(RecordOrigin.HEAD_OFFICE, surviving.getOrigin());

		pull();
		assertEquals(400, db.card("LYL-HO-000001").get().getLoyaltyPoints(), "300 + 100, counted once");
		assertFalse(db.card(card).get().getActive());
	}

	@Test
	@DisplayName("Merge answer saved before our movement is applied: the surviving card here counts it (300 + 100), never 300")
	void mergeBeforeMovementApplied() {
		pull(); // the program; the member below is created at the head office after it, not pulled yet
		hoLoyalty.createMember(hoRequest("SAMI", "29954290"));
		ho.card("LYL-HO-000001").get().setLoyaltyPoints(300);
		headOfficeDown = true;
		String card = network.enrol(request("SAMI", "29954290")).getCardNumber();
		earn(card, 100.0, "S1");
		headOfficeDown = false;
		loseNextMovementAnswer = true; // the movements of this cycle are not delivered
		push.runCycle();
		assertEquals("LYL-HO-000001", link.memberCopyOf(card).getSurvivingCardNumber());
		assertEquals(400, db.card("LYL-HO-000001").get().getLoyaltyPoints());
		pull();
		assertEquals(400 + 100, db.card("LYL-HO-000001").get().getLoyaltyPoints(),
				"applied there (answer lost) and still pending here: counted twice until the next send");
		push.runCycle();
		assertEquals(400, ho.card("LYL-HO-000001").get().getLoyaltyPoints(), "applied once at the head office");
		pull();
		assertEquals(400, db.card("LYL-HO-000001").get().getLoyaltyPoints(), "the head office sends the member again");
	}

	// ─── Movements ───────────────────────────────────────────────

	@Test
	@DisplayName("A movement sent twice (answer lost) is applied once; members are sent before their movements")
	void movementOnce() {
		pull();
		String card = network.enrol(request("SAMI", "29954290")).getCardNumber();
		LoyaltyTransaction earned = earn(card, 50.0, "S1");
		loseNextMovementAnswer = true;
		push.runCycle();
		assertEquals(SalesCopyStatus.SENT, link.memberCopyOf(card).getStatus(), "the member went first");
		assertEquals(SalesCopyStatus.PENDING, link.movementOf(earned).getStatus(), "answer lost: nothing changes");
		assertEquals(50, ho.card(card).get().getLoyaltyPoints());

		push.runCycle();
		assertEquals(SalesCopyStatus.SENT, link.movementOf(earned).getStatus());
		assertEquals(50, ho.card(card).get().getLoyaltyPoints());
		assertEquals(1, hoTables.movements.size());
		assertEquals(String.valueOf(earned.getId()), hoTables.movements.get(0).getStoreKey());
		assertEquals(1, ho.transactions.stream().filter(t -> t.getLoyaltyMember().getCardNumber().equals(card)).count());
		pull();
		assertEquals(50, db.card(card).get().getLoyaltyPoints());
		assertTrue(push.runCycle().isIdle());
	}

	@Test
	@DisplayName("A member rejected by the head office: its movements wait, the others go")
	void movementsWaitForTheirMember() {
		pull();
		CreateLoyaltyMemberRequestDTO noLastName = request("SAMI", "29954290");
		noLastName.setLastName(" ");
		String rejected = network.enrol(noLastName).getCardNumber();
		String accepted = network.enrol(request("ALI", "22984935")).getCardNumber();
		LoyaltyTransaction waiting = earn(rejected, 10.0, "S1");
		LoyaltyTransaction going = earn(accepted, 20.0, "S2");
		push.runCycle();
		LoyaltyMemberCopy row = link.memberCopyOf(rejected);
		assertEquals(SalesCopyStatus.ERROR, row.getStatus());
		assertEquals("lastName is required", row.getLastError());
		assertEquals(1, row.getAttempts());
		assertEquals(SalesCopyStatus.PENDING, link.movementOf(waiting).getStatus());
		assertEquals(0, link.movementOf(waiting).getAttempts());
		assertEquals(SalesCopyStatus.SENT, link.movementOf(going).getStatus());
	}

	@Test
	@DisplayName("Balance never backwards: pulled before our push it is head office + ours; after the push and the pull, the same")
	void balanceNeverBackwards() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		feed.initialise();
		pull();
		assertEquals(0, db.card("LYL-HO-000009").get().getLoyaltyPoints());
		earn("LYL-HO-000009", 120.0, "S1");
		assertEquals(120, db.card("LYL-HO-000009").get().getLoyaltyPoints());

		// Another store earns 30 on the same member: the head office has 30, not our 120 yet
		receiver.receiveMovements(stores.get("RS02"), Collections.singletonList(movement("7", "LYL-HO-000009", 30)));
		assertEquals(30, atHo.getLoyaltyPoints());
		pull(); // pulled before our push
		assertEquals(150, db.card("LYL-HO-000009").get().getLoyaltyPoints(), "30 there + 120 ours, never back to 30");

		push.runCycle();
		assertEquals(150, atHo.getLoyaltyPoints());
		assertEquals(150, db.card("LYL-HO-000009").get().getLoyaltyPoints(), "the push does not touch the balance");
		pull();
		assertEquals(150, db.card("LYL-HO-000009").get().getLoyaltyPoints(), "ours is counted once");
		assertEquals(150, db.card("LYL-HO-000009").get().getTotalPointsEarned());
	}

	@Test
	@DisplayName("Never below zero: spent here and elsewhere, the head office floors at 0 and records the overspend; here 0")
	void neverBelowZero() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		atHo.setLoyaltyPoints(100);
		atHo.setTotalPointsEarned(100);
		feed.initialise();
		pull();
		assertEquals(100, db.card("LYL-HO-000009").get().getLoyaltyPoints());
		SalesHeader sale = sale(101.0, "S1");
		storeLoyalty.redeemPoints(db.card("LYL-HO-000009").get().getId(), 100, sale, null);
		assertEquals(0, db.card("LYL-HO-000009").get().getLoyaltyPoints());

		LoyaltyMovementCopyDTO elsewhere = movement("8", "LYL-HO-000009", -80);
		elsewhere.setType("REDEEMED");
		elsewhere.setPoints(80);
		receiver.receiveMovements(stores.get("RS02"), Collections.singletonList(elsewhere));
		assertEquals(20, atHo.getLoyaltyPoints());

		push.runCycle();
		assertEquals(0, atHo.getLoyaltyPoints());
		HoLoyaltyMovement ours = hoTables.movements.get(hoTables.movements.size() - 1);
		assertEquals(80, ours.getOverspendPoints());
		pull();
		assertEquals(0, db.card("LYL-HO-000009").get().getLoyaltyPoints());
	}

	// ─── Local records ───────────────────────────────────────────

	@Test
	@DisplayName("At the first pull, the local members and program are switched off (kept), one exchange row; never sent up")
	void localSwitchedOff() {
		LoyaltyMember old1 = db.member("LYL-000001", "OLD", "ONE", "20000001", true, null);
		LoyaltyMember old2 = db.member("LYL-000002", "OLD", "TWO", "20000002", true, RecordOrigin.LOCAL);
		db.member("LYL-000003", "OLD", "THREE", "20000003", false, null);
		LoyaltyProgram oldProgram = db.program("LOCAL-P", 2.0, true, null);
		LoyaltyTransaction oldTx = new LoyaltyTransaction();
		oldTx.setLoyaltyMember(old1);
		oldTx.setType(com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType.EARNED);
		oldTx.setPoints(10);
		oldTx.setBalanceBefore(0);
		oldTx.setBalanceAfter(10);
		db.transactionRepository().save(oldTx);

		pull();
		assertFalse(old1.getActive());
		assertFalse(old2.getActive());
		assertFalse(oldProgram.getActive());
		assertEquals(3, db.members.size(), "kept");
		LoyaltyProgram received = db.programs.values().stream().filter(p -> "FID".equals(p.getProgramCode()))
				.findFirst().get();
		assertTrue(received.getActive());
		assertEquals(RecordOrigin.HEAD_OFFICE, received.getOrigin());
		List<LinkExchange> warnings = link.exchanges.stream().filter(x -> x.getResult() == LinkJobResult.WARNING)
				.collect(Collectors.toList());
		assertEquals(1, warnings.size());
		assertEquals(3, warnings.get(0).getRecordCount());
		assertTrue(warnings.get(0).getError().startsWith("LOYALTY: 3 local records set inactive"), warnings.get(0).getError());

		pull();
		assertEquals(1, link.exchanges.stream().filter(x -> x.getResult() == LinkJobResult.WARNING).count());
		assertEquals(0, push.runCycle().getFound(), "a local member's movements are never sent");
		assertEquals(storeLoyalty.getActiveProgram().get().getProgramCode(), "FID");
	}

	@Test
	@DisplayName("The program received is the only active one here and earning uses it; closed at the head office, inactive here")
	void programConsultOnly() {
		pull();
		String card = network.enrol(request("SAMI", "29954290")).getCardNumber();
		LoyaltyTransaction earned = earn(card, 40.0, "S1");
		assertEquals("FID", earned.getLoyaltyProgram().getProgramCode());
		LoyaltyProgram next = new LoyaltyProgram();
		next.setProgramCode("FID-2");
		next.setName("Fidelity 2");
		next.setPointsPerDinar(2.0);
		hoLoyalty.activateNewProgram(next);
		pull();
		assertEquals("FID-2", storeLoyalty.getActiveProgram().get().getProgramCode());
		assertEquals(1, db.programs.values().stream().filter(p -> Boolean.TRUE.equals(p.getActive())).count());
		assertEquals(80, earn(card, 40.0, "S2").getPoints());
	}

	@Test
	@DisplayName("3.8.0: the levels set at the head office reach the store; a change of the levels alone is copied down too")
	void levelsCopiedDown() {
		pull();
		LoyaltyProgram fid = storeLoyalty.getActiveProgram().get();
		assertFalse(LoyaltyLevels.enabled(fid));
		assertTrue(LoyaltyLevels.sorted(fid).isEmpty());

		Long hoId = hoProgram("FID").getId();
		LoyaltyProgram on = new LoyaltyProgram();
		on.setLevelsEnabled(true);
		on.setLevelValidityMonths(12);
		on.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Or", 5000),
				new LoyaltyProgramLevel("Bronze", 0))));
		hoLoyalty.updateProgram(hoId, on);
		pull();
		fid = storeLoyalty.getActiveProgram().get();
		assertTrue(LoyaltyLevels.enabled(fid));
		assertEquals(12, LoyaltyLevels.validityMonths(fid));
		assertEquals(Arrays.asList(new LoyaltyProgramLevel("Bronze", 0), new LoyaltyProgramLevel("Or", 5000)),
				fid.getLevels());

		LoyaltyProgram levelsOnly = new LoyaltyProgram();
		levelsOnly.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Bronze", 0),
				new LoyaltyProgramLevel("Argent", 1000), new LoyaltyProgramLevel("Or", 5000))));
		hoLoyalty.updateProgram(hoId, levelsOnly);
		pull();
		assertEquals(Arrays.asList("Bronze", "Argent", "Or"), storeLoyalty.getActiveProgram().get().getLevels().stream()
				.map(LoyaltyProgramLevel::getName).collect(Collectors.toList()));
		assertEquals(1, db.programs.values().stream().filter(p -> Boolean.TRUE.equals(p.getActive())).count());

		// the store's programme stays read-only: what the head office sends is written as it is, never checked here
		LoyaltyProgramCopyDTO copy = LoyaltyProgramCopyDTO.of(hoProgram("FID"));
		assertFalse(writer.saveProgram(copy).isWritten(), "the same copy again: unchanged");
	}

	@Test
	@DisplayName("3.10.0: the store holds the head office's key of each level, also after a rename; a key alone is written;"
			+ " no reclassification asked; a copy without keys (an older head office) keeps the store's")
	void levelKeysAtTheStore() {
		Long hoId = hoProgram("FID").getId();
		LoyaltyProgram on = new LoyaltyProgram();
		on.setLevelsEnabled(true);
		on.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Bronze", 0), new LoyaltyProgramLevel("Or", 5000))));
		java.util.List<LoyaltyProgramLevel> held = hoLoyalty.updateProgram(hoId, on).getLevels();
		pull();
		LoyaltyProgram fid = storeLoyalty.getActiveProgram().get();
		java.util.List<String> keys = LoyaltyLevels.keys(held);
		assertFalse(keys.contains(null));
		assertEquals(keys, LoyaltyLevels.keys(fid.getLevels()));

		held.get(1).setName("Gold");
		LoyaltyProgram renamed = new LoyaltyProgram();
		renamed.setLevels(held);
		hoLoyalty.updateProgram(hoId, renamed);
		pull();
		assertEquals("Gold", fid.getLevels().get(1).getName());
		assertEquals(keys, LoyaltyLevels.keys(fid.getLevels()));

		LoyaltyProgramCopyDTO copy = LoyaltyProgramCopyDTO.of(hoProgram("FID"));
		fid.getLevels().get(0).setLevelKey(null);
		fid.getLevels().get(1).setLevelKey("another");
		assertTrue(writer.saveProgram(copy).isWritten(), "the keys alone");
		assertEquals(keys, LoyaltyLevels.keys(fid.getLevels()));
		assertFalse(writer.saveProgram(copy).isWritten());
		assertNull(fid.getLevelsReclassRequestedAt());

		copy.getLevels().forEach(level -> level.setLevelKey(null));
		assertFalse(writer.saveProgram(copy).isWritten(), "no key sent: the store's kept");
		assertEquals(keys, LoyaltyLevels.keys(fid.getLevels()));
	}

	@Test
	@DisplayName("3.8.0: a programme copy from an older head office (no levels' fields): off, none, 0 months at the store")
	void copyFromAnOlderHeadOffice() throws Exception {
		LoyaltyProgramCopyDTO old = MAPPER.readValue("{\"kind\": \"PROGRAM\", \"programCode\": \"OLD\", \"name\": \"Old\","
				+ " \"startDate\": \"2026-01-01\", \"pointsPerDinar\": 1.0, \"pointValueMillimes\": 10,"
				+ " \"minimumRedemptionPoints\": 100, \"maximumRedemptionPercentage\": 30.0, \"active\": false,"
				+ " \"earningTiers\": []}", LoyaltyProgramCopyDTO.class);
		assertNull(old.getLevelsEnabled());
		assertTrue(old.getLevels().isEmpty());
		assertTrue(writer.saveProgram(old).isWritten());
		LoyaltyProgram saved = db.programs.values().stream().filter(p -> "OLD".equals(p.getProgramCode())).findFirst().get();
		assertFalse(LoyaltyLevels.enabled(saved));
		assertEquals(0, LoyaltyLevels.validityMonths(saved));
		assertTrue(LoyaltyLevels.sorted(saved).isEmpty());
		assertFalse(writer.saveProgram(old).isWritten(), "sent again: unchanged");
	}

	@Test
	@DisplayName("3.8.0, B2: at a store owned by the head office, validity 0 the level follows the store's balance; validity"
			+ " 6 the store never changes it")
	void memberLevelAtTheStore() {
		Long hoId = hoProgram("FID").getId();
		LoyaltyProgram on = new LoyaltyProgram();
		on.setLevelsEnabled(true);
		on.setLevelValidityMonths(0);
		on.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Member", 0),
				new LoyaltyProgramLevel("Ambassador", 201), new LoyaltyProgramLevel("Legend", 401))));
		hoLoyalty.updateProgram(hoId, on);
		pull();
		String card = network.enrol(request("SAMI", "29954290")).getCardNumber();
		LoyaltyMember member = db.card(card).get();
		assertEquals("Member", member.getLevelName()); // enrolled with the levels on: the level at 0
		earn(card, 250.0, "S1");
		assertEquals("Ambassador", member.getLevelName());
		assertNotNull(member.getLastPurchaseAt());

		LoyaltyProgram six = new LoyaltyProgram();
		six.setLevelValidityMonths(6);
		hoLoyalty.updateProgram(hoId, six);
		pull();
		earn(card, 200.0, "S2"); // 450 at the store: Legend by the balance, but the head office's level rules here
		assertEquals("Ambassador", member.getLevelName());
	}

	private LoyaltyProgram hoProgram(String code) {
		return ho.programs.values().stream().filter(p -> code.equals(p.getProgramCode())).findFirst().get();
	}

	@Test
	@DisplayName("2.2.2: a store with no active function edits a member without one through the head office; with one, refused as before")
	void editWithoutFunction() {
		hoLoyalty.createMember(hoRequest("SAMI", "29954290"));
		pull();
		stores.get("RS01").setCanEditMembers(true);
		Long id = db.card("LYL-HO-000001").get().getId();
		CreateLoyaltyMemberRequestDTO change = request("SAMI", "29954290");
		change.setLastName("BEN SALAH");
		change.setMemberFunctionId(null);

		StoreLoyaltyNetwork.NetworkException refused = assertThrows(StoreLoyaltyNetwork.NetworkException.class,
				() -> network.edit(id, change));
		assertEquals("La fonction du membre est obligatoire", refused.getMessage(), "the store has an active function");

		db.functions.values().forEach(f -> f.setActive(false));
		assertEquals("BEN SALAH", network.edit(id, change).getLastName());
		assertEquals("BEN SALAH", ho.card("LYL-HO-000001").get().getLastName());
		assertEquals(ho.functions.values().iterator().next(), ho.card("LYL-HO-000001").get().getMemberFunction(),
				"the head office keeps the member's own function");
	}

	// ─── Rights ──────────────────────────────────────────────────

	@Test
	@DisplayName("Member change: refused by the head office without the right; applied there and here with it")
	void editRights() {
		hoLoyalty.createMember(hoRequest("SAMI", "29954290"));
		pull();
		Long id = db.card("LYL-HO-000001").get().getId();
		CreateLoyaltyMemberRequestDTO change = request("SAMI", "29954290");
		change.setLastName("BEN SALAH");

		StoreLoyaltyNetwork.NetworkException refused = assertThrows(StoreLoyaltyNetwork.NetworkException.class,
				() -> network.edit(id, change));
		assertEquals(403, refused.getStatus());
		assertEquals("This store may not change loyalty members: the head office gives the right on its Stores page.",
				refused.getMessage());
		assertEquals("BEN", ho.card("LYL-HO-000001").get().getLastName());

		stores.get("RS01").setCanEditMembers(true);
		assertEquals("BEN SALAH", network.edit(id, change).getLastName());
		assertEquals("BEN SALAH", ho.card("LYL-HO-000001").get().getLastName());
		assertEquals("BEN SALAH", db.card("LYL-HO-000001").get().getLastName());

		assertFalse(network.toggleActive(id).getActive());
		assertFalse(ho.card("LYL-HO-000001").get().getActive());
	}

	@Test
	@DisplayName("Customer link: a copy without a link (or with a code unknown here) never erases the store's own link;"
			+ " a code known here is applied")
	void customerLinkKept() {
		stores.get("RS01").setCanEditMembers(true);
		hoLoyalty.createMember(hoRequest("SAMI", "29954290"));
		pull();
		com.digithink.zsretail.core.model.Customer c001 = new com.digithink.zsretail.core.model.Customer();
		c001.setId(500L);
		c001.setCustomerCode("C001");
		db.customers.put(500L, c001);
		LoyaltyMember local = db.card("LYL-HO-000001").get();
		local.setCustomer(c001); // the store's own link; the head office has no customer C001
		CreateLoyaltyMemberRequestDTO change = request("SAMI", "29954290");
		change.setLastName("BEN SALAH");

		network.edit(local.getId(), change); // the head office answers a copy without a link
		assertEquals("BEN SALAH", db.card("LYL-HO-000001").get().getLastName());
		assertNull(ho.card("LYL-HO-000001").get().getCustomer(), "unknown at the head office");
		assertEquals("C001", db.card("LYL-HO-000001").get().getCustomer().getCustomerCode(), "kept after the answer");
		pull();
		assertEquals("C001", db.card("LYL-HO-000001").get().getCustomer().getCustomerCode(), "kept after a pull");

		com.digithink.zsretail.core.model.Customer c002 = new com.digithink.zsretail.core.model.Customer();
		c002.setId(501L);
		c002.setCustomerCode("C002");
		db.customers.put(501L, c002);
		com.digithink.zsretail.core.model.Customer hoC002 = new com.digithink.zsretail.core.model.Customer();
		hoC002.setId(9L);
		hoC002.setCustomerCode("C002");
		ho.customers.put(9L, hoC002);
		network.linkCustomer(local.getId(), 501L); // known at the head office too: the link travels and is applied
		assertEquals("C002", db.card("LYL-HO-000001").get().getCustomer().getCustomerCode());
	}

	@Test
	@DisplayName("Member change: refused when unreachable, for a local card, for a card the head office does not know yet")
	void editRefusals() {
		stores.get("RS01").setCanEditMembers(true);
		hoLoyalty.createMember(hoRequest("SAMI", "29954290"));
		pull();
		Long id = db.card("LYL-HO-000001").get().getId();
		headOfficeDown = true;
		StoreLoyaltyNetwork.NetworkException down = assertThrows(StoreLoyaltyNetwork.NetworkException.class,
				() -> network.edit(id, request("SAMI", "29954290")));
		assertEquals(503, down.getStatus());
		assertEquals(StoreLoyaltyNetwork.UNREACHABLE, down.getMessage());

		LoyaltyMember local = db.member("LYL-000001", "OLD", "LOCAL", "20000001", true, null);
		StoreLoyaltyNetwork.NetworkException notInRegister = assertThrows(StoreLoyaltyNetwork.NetworkException.class,
				() -> network.toggleActive(local.getId()));
		assertEquals(409, notInRegister.getStatus());

		Long fresh = network.enrol(request("ALI", "22984935")).getId();
		headOfficeDown = false;
		StoreLoyaltyNetwork.NetworkException unknown = assertThrows(StoreLoyaltyNetwork.NetworkException.class,
				() -> network.edit(fresh, request("ALI", "22984935")));
		assertEquals(409, unknown.getStatus());
		assertEquals(StoreLoyaltyNetwork.NOT_KNOWN_YET, unknown.getMessage());

		hoLoyalty.createMember(hoRequest("ZED", "23333999"));
		StoreLoyaltyNetwork.NetworkException taken = assertThrows(StoreLoyaltyNetwork.NetworkException.class,
				() -> network.edit(id, request("SAMI", "23333999")));
		assertEquals(409, taken.getStatus(), "the phone of another card of the network, checked there");
		assertEquals("Ce numéro est déjà utilisé par la carte LYL-HO-000002 (ZED BEN)", taken.getMessage());
	}

	// ─── Link page ───────────────────────────────────────────────

	@Test
	@DisplayName("Link page: counts and lists of members and movements, errors first; a bad kind or status refused")
	void linkPage() {
		pull();
		CreateLoyaltyMemberRequestDTO noLastName = request("SAMI", "29954290");
		noLastName.setLastName(" ");
		String rejected = network.enrol(noLastName).getCardNumber();
		String accepted = network.enrol(request("ALI", "22984935")).getCardNumber();
		earn(accepted, 20.0, "S2");
		earn(rejected, 10.0, "S1");
		push.runCycle();
		Map<String, Map<String, Long>> counts = push.counts();
		assertEquals("{PENDING=0, SENT=1, ERROR=1}", counts.get("members").toString());
		assertEquals("{PENDING=1, SENT=1, ERROR=0}", counts.get("movements").toString());

		Map<String, Object> members = push.list("members", null, null, null);
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> records = (List<Map<String, Object>>) members.get("records");
		assertEquals(rejected, records.get(0).get("cardNumber"));
		assertEquals(SalesCopyStatus.ERROR, records.get(0).get("status"));
		assertEquals("lastName is required", records.get(0).get("lastError"));
		assertEquals(2L, members.get("totalElements"));
		Map<String, Object> pending = push.list("Movements", "pending", 0, 10);
		assertEquals(1L, pending.get("totalElements"));
		assertThrows(IllegalArgumentException.class, () -> push.list("tickets", null, null, null));
		assertThrows(IllegalArgumentException.class, () -> push.list("members", "LOST", null, null));
	}

	@Test
	@DisplayName("Heartbeat rights: kept from the last answer that carried them, through failures and older answers")
	void heartbeatRights() {
		HeadOfficeLinkStatus status = new HeadOfficeLinkStatus();
		assertNull(status.get().getCanEditMembers());
		status.record(HeadOfficeCallResult.online("t1", true, false), NOW);
		status.record(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "down"), NOW);
		assertEquals(Boolean.TRUE, status.get().getCanEditMembers());
		assertEquals(Boolean.FALSE, status.get().getCanAdjustPoints());
		status.record(HeadOfficeCallResult.online("t2"), NOW);
		assertEquals(Boolean.TRUE, status.get().getCanEditMembers());
		status.record(HeadOfficeCallResult.online("t2b", true, false, true), NOW);
		status.record(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "down"), NOW);
		assertEquals(Boolean.TRUE, status.get().getRedeemRequiresOnline(), "step 5: kept through a failure");
		status.record(HeadOfficeCallResult.online("t3", false, false), NOW);
		assertEquals(Boolean.FALSE, status.get().getCanEditMembers());
	}

	@Test
	@DisplayName("Card numbers: the store's sequence follows its highest card, also one received; no store code: 409")
	void cardNumbers() {
		ho.member("LYL-RS01-000007", "SEVEN", "X", "20000007", true, null);
		feed.initialise();
		pull();
		assertEquals("LYL-RS01-000008", network.enrol(request("A", "21000001")).getCardNumber());
		storeCode = "  ";
		IllegalStateException e = assertThrows(IllegalStateException.class,
				() -> storeLoyalty.createMember(request("B", "21000002")));
		assertEquals(StoreLoyaltyHooks.NO_STORE_CODE, e.getMessage());
	}

	// ─── Step 5: fresh balance, spending, adjustments, returns ───

	@Test
	@DisplayName("Step 5, fresh balance online: asked from the head office, saved with the pull rule (+ ours not sent), fresh")
	void freshOnline() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		atHo.setLoyaltyPoints(240);
		feed.initialise();
		pull();
		earn("LYL-HO-000009", 20.0, "S1"); // ours, not sent yet
		receiver.receiveMovements(stores.get("RS02"), Collections.singletonList(movement("5", "LYL-HO-000009", 60)));
		Long id = db.card("LYL-HO-000009").get().getId();

		Map<String, Object> answer = network.refresh(id);
		assertTrue(calls.contains("GET member"));
		assertEquals(Boolean.TRUE, answer.get("fresh"));
		assertEquals(NOW, answer.get("refreshedAt"));
		assertNull(answer.get("message"));
		assertEquals(320, ((LoyaltyMemberDTO) answer.get("member")).getLoyaltyPoints(), "300 there + our 20");
		assertEquals(320, db.card("LYL-HO-000009").get().getLoyaltyPoints());
		assertEquals(Boolean.FALSE, answer.get("redeemRequiresOnline"));
		assertEquals(Boolean.TRUE, answer.get("canRedeem"));
		assertTrue(freshness.isFresh("LYL-HO-000009"));
	}

	@Test
	@DisplayName("Step 5, fresh balance offline or unknown there: this store's copy, fresh false with the reason; never fails")
	void freshOffline() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		atHo.setLoyaltyPoints(240);
		feed.initialise();
		pull();
		Long id = db.card("LYL-HO-000009").get().getId();
		atHo.setLoyaltyPoints(999);
		headOfficeDown = true;
		Map<String, Object> answer = network.refresh(id);
		assertEquals(Boolean.FALSE, answer.get("fresh"));
		assertNull(answer.get("refreshedAt"));
		assertEquals(StoreLoyaltyNetwork.NOT_FRESH_UNREACHABLE, answer.get("message"));
		assertEquals("LOYALTY_NOT_FRESH_UNREACHABLE", answer.get("messageCode"), "3.6.0: the till translates it");
		assertEquals(240, ((LoyaltyMemberDTO) answer.get("member")).getLoyaltyPoints());
		assertEquals(Boolean.TRUE, answer.get("canRedeem"), "a lenient store spends anyway");
		linkStatus.record(HeadOfficeCallResult.online("t", false, false, true), NOW);
		assertEquals(Boolean.FALSE, network.refresh(id).get("canRedeem"), "a strict store needs a fresh balance");

		headOfficeDown = false;
		pull();
		Long fresh = network.enrol(request("ALI", "22984935")).getId(); // not sent yet
		Map<String, Object> unknown = network.refresh(fresh);
		assertEquals(Boolean.FALSE, unknown.get("fresh"));
		assertEquals(StoreLoyaltyNetwork.NOT_FRESH_UNKNOWN, unknown.get("message"));
	}

	@Test
	@DisplayName("Step 5, strict store: spending refused without a balance refreshed in the last 2 minutes; earning still works")
	void strictStore() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		atHo.setLoyaltyPoints(500);
		feed.initialise();
		pull();
		linkStatus.record(HeadOfficeCallResult.online("t", false, false, true), NOW);
		LoyaltyMember local = db.card("LYL-HO-000009").get();

		IllegalStateException refused = assertThrows(IllegalStateException.class,
				() -> storeLoyalty.redeemPoints(local.getId(), 100, sale(101.0, "S1"), null));
		assertEquals(StoreLoyaltyHooks.FRESH_BALANCE_REQUIRED, refused.getMessage());
		assertEquals(500, local.getLoyaltyPoints());
		assertTrue(db.transactions.isEmpty(), "nothing written");
		assertEquals(30, earn("LYL-HO-000009", 30.0, "S2").getPoints(), "earning is not concerned");

		assertEquals(Boolean.TRUE, network.refresh(local.getId()).get("canRedeem"));
		assertEquals(1.0, storeLoyalty.redeemPoints(local.getId(), 100, sale(101.0, "S3"), null));
		clock = NOW.plusMinutes(2);
		storeLoyalty.redeemPoints(local.getId(), 100, sale(101.0, "S4"), null); // exactly 2 minutes: still fresh
		clock = NOW.plusMinutes(2).plusSeconds(1);
		assertThrows(IllegalStateException.class,
				() -> storeLoyalty.redeemPoints(local.getId(), 100, sale(101.0, "S5"), null));
		headOfficeDown = true;
		assertEquals(Boolean.FALSE, network.refresh(local.getId()).get("canRedeem"), "offline: still refused");
	}

	@Test
	@DisplayName("Step 5, lenient store (false, or not known yet): spending never refused, head office stopped or not")
	void lenientStore() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		atHo.setLoyaltyPoints(500);
		feed.initialise();
		pull();
		headOfficeDown = true;
		LoyaltyMember local = db.card("LYL-HO-000009").get();
		storeLoyalty.redeemPoints(local.getId(), 100, sale(101.0, "S1"), null); // no heartbeat answer yet
		linkStatus.record(HeadOfficeCallResult.online("t", false, false, false), NOW);
		storeLoyalty.redeemPoints(local.getId(), 100, sale(101.0, "S2"), null);
		assertEquals(300, local.getLoyaltyPoints());
		assertEquals(2, db.transactions.size());
	}

	@Test
	@DisplayName("Step 5, adjustment from the store: refused without the right (403) or unreachable (503); applied there with it")
	void adjustThroughHeadOffice() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		atHo.setLoyaltyPoints(100);
		feed.initialise();
		pull();
		Long id = db.card("LYL-HO-000009").get().getId();
		StoreLoyaltyNetwork.NetworkException refused = assertThrows(StoreLoyaltyNetwork.NetworkException.class,
				() -> network.adjust(id, 50, "goodwill", "cashier1"));
		assertEquals(403, refused.getStatus());
		assertEquals("This store may not adjust points: the head office gives the right on its Stores page.",
				refused.getMessage());
		assertEquals(100, atHo.getLoyaltyPoints());

		stores.get("RS01").setCanAdjustPoints(true);
		earn("LYL-HO-000009", 10.0, "S1"); // ours, not sent yet
		assertEquals(160, network.adjust(id, 50, "goodwill", "cashier1").getLoyaltyPoints(), "150 there + our 10");
		assertEquals(150, atHo.getLoyaltyPoints());
		assertEquals("STORE:RS01 (cashier1)", ho.transactions.get(ho.transactions.size() - 1).getCreatedBy());
		assertEquals(1, db.transactions.size(), "no movement written here for the adjustment");
		assertTrue(freshness.isFresh("LYL-HO-000009"));

		headOfficeDown = true;
		StoreLoyaltyNetwork.NetworkException down = assertThrows(StoreLoyaltyNetwork.NetworkException.class,
				() -> network.adjust(id, 5, "x", "cashier1"));
		assertEquals(503, down.getStatus());
		headOfficeDown = false;
		push.runCycle();
		pull();
		assertEquals(160, atHo.getLoyaltyPoints());
		assertEquals(160, db.card("LYL-HO-000009").get().getLoyaltyPoints());
	}

	@Test
	@DisplayName("Step 5, returns: sale with points spent and earned, partial then full return: head office = store, each time")
	void returnsMatch() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		atHo.setLoyaltyPoints(300);
		feed.initialise();
		pull();
		LoyaltyMember local = db.card("LYL-HO-000009").get();
		SalesHeader sale = sale(100.0, "RS01-20261003-0007");
		storeLoyalty.redeemPoints(local.getId(), 200, sale, null);
		storeLoyalty.earnPoints(local.getId(), sale, null);
		assertEquals(200, local.getLoyaltyPoints());
		push.runCycle();
		assertEquals(200, atHo.getLoyaltyPoints());

		storeLoyalty.applyReturn(local.getId(), sale, returnOf("R1"), 102.0, 51.0, 0.0); // half the goods
		assertEquals(200 + 100 - 50, local.getLoyaltyPoints());
		push.runCycle();
		assertEquals(local.getLoyaltyPoints(), atHo.getLoyaltyPoints());
		assertEquals(local.getTotalPointsEarned(), atHo.getTotalPointsEarned());
		assertEquals(local.getTotalPointsRedeemed(), atHo.getTotalPointsRedeemed());

		storeLoyalty.applyReturn(local.getId(), sale, returnOf("R2"), 102.0, 102.0, 0.0); // the rest
		assertEquals(300, local.getLoyaltyPoints(), "points spent given back, points earned removed");
		push.runCycle();
		assertEquals(300, atHo.getLoyaltyPoints());
		assertEquals(local.getTotalPointsEarned(), atHo.getTotalPointsEarned());
		assertEquals(local.getTotalPointsRedeemed(), atHo.getTotalPointsRedeemed());
		pull();
		assertEquals(300, db.card("LYL-HO-000009").get().getLoyaltyPoints());
		assertTrue(hoTables.movements.stream().allMatch(m -> m.getOverspendPoints() == 0));
		assertEquals(Arrays.asList("REDEEMED", "EARNED", "ADJUSTED", "REVERSED", "ADJUSTED", "REVERSED"),
				hoTables.movements.stream().map(m -> m.getType().name()).collect(Collectors.toList()));
	}

	@Test
	@DisplayName("Exchange 2e: a return here of a ticket of RS02 (no sale linked here): its give-back and its removal go"
			+ " up with the ticket's number and are applied there, though this store may not adjust points")
	void foreignReturnMovements() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		atHo.setLoyaltyPoints(300);
		feed.initialise();
		pull();
		LoyaltyMember local = db.card("LYL-HO-000009").get();
		ReturnHeader ret = returnOf("R-X1");
		ret.setOriginalStoreCode("RS02");
		ret.setOriginalSalesNumber("RS02-20261210-0004");
		ret.setOriginalLoyaltyCard("LYL-HO-000009");
		// RS02's ticket: 90 TND paid, 10 in points (1,000 converted), 90 earned on 90; half its goods back here
		int[] done = storeLoyalty.applyForeignReturn(local.getId(), new LoyaltyService.ForeignSale("RS02",
				"RS02-20261210-0004", 90.0, 90.0, 90, 1000, 0, 0), storeLoyalty.getActiveProgram().get(), ret, 100.0,
				50.0, 0.0, null, null);
		assertEquals(500, done[0]);
		assertEquals(45, done[1]);
		assertEquals(300 + 500 - 45, local.getLoyaltyPoints());
		assertTrue(db.transactions.stream().allMatch(t -> t.getSalesHeader() == null));

		push.runCycle();
		assertEquals(local.getLoyaltyPoints(), atHo.getLoyaltyPoints(), "applied there: not taken for a manual adjustment");
		assertEquals(Arrays.asList("ADJUSTED RS02-20261210-0004 R-X1", "REVERSED RS02-20261210-0004 R-X1"),
				hoTables.movements.stream().map(m -> m.getType() + " " + m.getSalesNumber() + " " + m.getReturnNumber())
						.collect(Collectors.toList()));
		pull();
		assertEquals(755, db.card("LYL-HO-000009").get().getLoyaltyPoints());
	}

	@Test
	@DisplayName("Enrol switch: head office stopped, enrol refused 503 (nothing created) and a sale works; back, enrol works")
	void strictEnrol() {
		pull();
		Long existing = network.enrol(request("SAMI", "29954290")).getId();
		linkStatus.record(HeadOfficeCallResult.online("t", false, false, false, true), NOW);
		assertEquals(Boolean.TRUE, network.status().get("enrolRequiresOnline"));
		headOfficeDown = true;
		StoreLoyaltyNetwork.NetworkException refused = assertThrows(StoreLoyaltyNetwork.NetworkException.class,
				() -> network.enrol(request("ALI", "22984935")));
		assertEquals(503, refused.getStatus());
		assertEquals(StoreLoyaltyNetwork.ENROL_NEEDS_HEAD_OFFICE, refused.getMessage());
		assertEquals("LOYALTY_ENROL_NEEDS_HEAD_OFFICE", refused.getCode(), "3.6.0: its code");
		assertTrue(db.members.values().stream().noneMatch(m -> "22984935".equals(m.getPhone())), "nothing created");
		assertEquals(349, storeLoyalty.earnPoints(existing, sale(349.0, "S1"), null), "sales and earning go on");
		assertEquals(1, storeLoyalty.searchMembers("2995").getMembers().size(), "finding a member goes on");
		headOfficeDown = false;
		assertEquals("LYL-RS01-000002", network.enrol(request("ALI", "22984935")).getCardNumber());
		IllegalArgumentException badPhone = assertThrows(IllegalArgumentException.class,
				() -> network.enrol(request("BAD", "123")));
		assertEquals("Le numéro de téléphone doit contenir 8 chiffres", badPhone.getMessage(), "no check asked: 400 first");
	}

	@Test
	@DisplayName("Step 5, exchange log: head office stopped for 3 cycles: one row for the push and one for the pull; back: rows again")
	void failureLoggedOnce() {
		pull();
		network.enrol(request("SAMI", "29954290"));
		headOfficeDown = true;
		LoyaltyPushJob job = new LoyaltyPushJob(push);
		int before = link.exchanges.size();
		for (int cycle = 0; cycle < 3; cycle++) {
			assertEquals(LinkJobResult.ERROR, runAsScheduled(job));
			CopiesDownPuller.Cycle pulled = puller.runCycle();
			link.exchangeLog().afterRun("COPIES_DOWN",
					pulled.getRuns().get(0).getFailure() == null ? LinkJobResult.SUCCESS : LinkJobResult.ERROR, NOW);
		}
		List<LinkExchange> failures = link.exchanges.subList(before, link.exchanges.size());
		assertEquals(2, failures.size(), failures.toString());
		assertEquals(Arrays.asList("LOYALTY_PUSH", "COPIES_DOWN"),
				failures.stream().map(LinkExchange::getJob).collect(Collectors.toList()));
		assertTrue(failures.stream().allMatch(x -> x.getResult() == LinkJobResult.ERROR));

		headOfficeDown = false;
		assertEquals(LinkJobResult.SUCCESS, runAsScheduled(job));
		pull();
		List<LinkExchange> after = link.exchanges.subList(before + 2, link.exchanges.size());
		assertEquals(Arrays.asList("LOYALTY_PUSH", "COPIES_DOWN"),
				after.stream().map(LinkExchange::getJob).collect(Collectors.toList()), "the batch rows show it works");
		assertTrue(after.stream().allMatch(x -> x.getResult() == LinkJobResult.SUCCESS && x.getRecordCount() > 0));

		headOfficeDown = true;
		network.enrol(request("ALI", "22984935"));
		runAsScheduled(job);
		assertEquals(LinkJobResult.ERROR, link.exchanges.get(link.exchanges.size() - 1).getResult(),
				"a new failure episode is written again");
	}

	/** One run of the job as LinkJobScheduler does it: the run, then afterRun with its result. */
	private LinkJobResult runAsScheduled(LoyaltyPushJob job) {
		LinkJobRun run = job.run();
		link.exchangeLog().afterRun(job.getCode(), run.getResult(), NOW);
		return run.getResult();
	}

	// ─── First conversion (3.6.0, loyalty rule D) ────────────────

	@Test
	@DisplayName("Rule D: the head office's minimum balance reaches the store; refused there below it; once the member"
			+ " converted at another store (the head office's date, pulled), accepted below it with the normal minimum")
	void firstConversionAtAnotherStore() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		atHo.setLoyaltyPoints(300);
		atHo.setTotalPointsEarned(300);
		LoyaltyProgram fid = ho.programs.values().stream().filter(p -> "FID".equals(p.getProgramCode())).findFirst().get();
		LoyaltyProgram patch = new LoyaltyProgram();
		patch.setFirstConversionMinBalance(1000);
		hoLoyalty.updateProgram(fid.getId(), patch);
		feed.initialise();
		pull();
		assertEquals(1000, storeLoyalty.getActiveProgram().get().getFirstConversionMinBalance(), "copied down");
		LoyaltyMember local = db.card("LYL-HO-000009").get();
		assertNull(local.getFirstConversionAt());

		LoyaltyRedeemRefusal refused = assertThrows(LoyaltyRedeemRefusal.class,
				() -> storeLoyalty.redeemPoints(local.getId(), 100, sale(101.0, "S1"), null));
		assertEquals(LoyaltyRedeemRefusal.FIRST_CONVERSION_BALANCE, refused.getCode());
		assertEquals(1000, refused.getParams().get("minBalance"));
		assertEquals(300, refused.getParams().get("balance"));
		assertTrue(db.transactions.isEmpty(), "nothing written");

		LocalDateTime convertedAt = NOW.minusDays(1);
		LoyaltyMovementCopyDTO elsewhere = movement("9", "LYL-HO-000009", -50);
		elsewhere.setType("REDEEMED");
		elsewhere.setPoints(50);
		elsewhere.setDate(convertedAt);
		receiver.receiveMovements(stores.get("RS02"), Collections.singletonList(elsewhere));
		assertEquals(convertedAt, atHo.getFirstConversionAt(), "set at the head office by the REDEEMED movement");
		LoyaltyMovementCopyDTO earned = movement("10", "LYL-HO-000009", 20);
		earned.setDate(NOW);
		receiver.receiveMovements(stores.get("RS02"), Collections.singletonList(earned));
		assertEquals(convertedAt, atHo.getFirstConversionAt(), "an EARNED movement changes nothing");

		pull();
		assertEquals(convertedAt, local.getFirstConversionAt(), "pulled with the member");
		assertEquals(270, local.getLoyaltyPoints());
		assertEquals(1.0, storeLoyalty.redeemPoints(local.getId(), 100, sale(101.0, "S2"), null),
				"270 < 1000: accepted, the normal minimum of 100");
		assertEquals(convertedAt, local.getFirstConversionAt(), "the earliest kept");
	}

	@Test
	@DisplayName("Rule D: a conversion here keeps its date through a copy without one (not applied at the head office yet,"
			+ " /fresh included), the head office takes it from the movement, and it comes back down unchanged")
	void firstConversionHereKeptThroughCopies() {
		LoyaltyMember atHo = ho.member("LYL-HO-000009", "SAMI", "BEN", "29954290", true, null);
		atHo.setLoyaltyPoints(500);
		atHo.setTotalPointsEarned(500);
		feed.initialise();
		pull();
		LoyaltyMember local = db.card("LYL-HO-000009").get();
		storeLoyalty.redeemPoints(local.getId(), 100, sale(101.0, "S1"), null); // rule D off: as before
		LocalDateTime here = local.getFirstConversionAt();
		assertNotNull(here);

		Map<String, Object> answer = network.refresh(local.getId()); // the head office's copy, without a date yet
		assertEquals(here, local.getFirstConversionAt(), "never cleared by a copy without one");
		assertEquals(here.toString(), ((LoyaltyMemberDTO) answer.get("member")).getFirstConversionAt());

		push.runCycle();
		assertNotNull(atHo.getFirstConversionAt(), "the head office took it from the movement");
		pull();
		network.refresh(local.getId());
		assertEquals(LoyaltyCopyWriter.earliest(here, atHo.getFirstConversionAt()), local.getFirstConversionAt());
	}

	// ─── Helpers ─────────────────────────────────────────────────

	private static ReturnHeader returnOf(String number) {
		ReturnHeader ret = new ReturnHeader();
		ret.setReturnNumber(number);
		return ret;
	}

	private void pull() {
		CopiesDownPuller.Cycle cycle = puller.runCycle();
		assertNotNull(cycle);
	}

	private LoyaltyTransaction earn(String card, double total, String salesNumber) {
		int before = db.transactions.size();
		storeLoyalty.earnPoints(db.card(card).get().getId(), sale(total, salesNumber), null);
		assertEquals(before + 1, db.transactions.size(), "one movement written");
		return db.transactions.get(db.transactions.size() - 1);
	}

	private SalesHeader sale(double total, String number) {
		SalesHeader sale = new SalesHeader();
		sale.setId(db.nextId());
		sale.setSalesNumber(number);
		sale.setTotalAmount(total);
		return sale;
	}

	private CreateLoyaltyMemberRequestDTO request(String first, String phone) {
		CreateLoyaltyMemberRequestDTO r = new CreateLoyaltyMemberRequestDTO();
		r.setFirstName(first);
		r.setLastName("BEN");
		r.setPhone(phone);
		r.setMemberFunctionId(storeClient.getId());
		return r;
	}

	private CreateLoyaltyMemberRequestDTO hoRequest(String first, String phone) {
		CreateLoyaltyMemberRequestDTO r = request(first, phone);
		r.setMemberFunctionId(ho.functions.values().iterator().next().getId());
		return r;
	}

	private static LoyaltyMovementCopyDTO movement(String key, String card, int delta) {
		LoyaltyMovementCopyDTO m = new LoyaltyMovementCopyDTO();
		m.setKey(key);
		m.setCardNumber(card);
		m.setType("EARNED");
		m.setPoints(Math.abs(delta));
		m.setDelta(delta);
		m.setSalesNumber("RS02-" + key);
		return m;
	}

	private static Store store(long id, String code) {
		Store store = new Store();
		store.setId(id);
		store.setCode(code);
		store.setName("Store " + code);
		return store;
	}

	/** The head office behind /ho/**: the calling store from X-Store-Code, the real services. */
	private ClientHttpResponse headOffice(ClientHttpRequest request) throws IOException {
		if (headOfficeDown) {
			throw new ConnectException("Connection refused");
		}
		MockClientHttpRequest call = (MockClientHttpRequest) request;
		Store store = stores.get(call.getHeaders().getFirst("X-Store-Code").trim().toUpperCase());
		String path = call.getURI().getPath().substring("/zsretail/api".length());
		MultiValueMap<String, String> query = UriComponentsBuilder.fromUri(call.getURI()).build().getQueryParams();
		Object answer;
		if (call.getMethod() == HttpMethod.GET && path.equals("/ho/down/loyalty")) {
			answer = feed.pull(store, "loyalty", decode(query.getFirst("cursor")),
					Integer.valueOf(query.getFirst("limit")));
		} else if (call.getMethod() == HttpMethod.GET && path.equals("/ho/loyalty/members/by-phone")) {
			calls.add("GET by-phone " + decode(query.getFirst("phone")));
			answer = receiver.checkPhone(decode(query.getFirst("phone")));
		} else if (call.getMethod() == HttpMethod.POST && path.equals("/ho/loyalty/members")) {
			calls.add("POST members");
			List<LoyaltyMemberCopyDTO> sent = Arrays.asList(MAPPER.readValue(call.getBodyAsString(),
					LoyaltyMemberCopyDTO[].class));
			answer = new LoyaltyMemberAnswerDTO(rejectMembersWith == null ? receiver.receiveMembers(store, sent)
					: sent.stream().map(m -> LoyaltyMemberResultDTO.rejected(m.getCardNumber(), rejectMembersWith))
							.collect(Collectors.toList()));
		} else if (call.getMethod() == HttpMethod.POST && path.equals("/ho/loyalty/movements")) {
			answer = new SalesCopyAnswerDTO(receiver.receiveMovements(store,
					Arrays.asList(MAPPER.readValue(call.getBodyAsString(), LoyaltyMovementCopyDTO[].class))));
			if (loseNextMovementAnswer) {
				loseNextMovementAnswer = false;
				throw new SocketTimeoutException("Read timed out"); // applied there, the answer never arrives
			}
		} else if (call.getMethod() == HttpMethod.GET && path.startsWith("/ho/loyalty/members/")) {
			calls.add("GET member");
			try {
				answer = receiver.findMember(decode(path.substring("/ho/loyalty/members/".length())));
			} catch (NoSuchElementException e) {
				return error(request, HttpStatus.NOT_FOUND, e.getMessage());
			}
		} else if (call.getMethod() == HttpMethod.POST && path.startsWith("/ho/loyalty/members/")
				&& path.endsWith("/adjust")) {
			String card = decode(path.substring("/ho/loyalty/members/".length(), path.length() - "/adjust".length()));
			try {
				answer = receiver.adjustPoints(store, card,
						MAPPER.readValue(call.getBodyAsString(), LoyaltyPointsAdjustDTO.class));
			} catch (HoLoyaltyReceiver.NoRightException e) {
				return error(request, HttpStatus.FORBIDDEN, e.getMessage());
			} catch (NoSuchElementException e) {
				return error(request, HttpStatus.NOT_FOUND, e.getMessage());
			} catch (IllegalArgumentException e) {
				return error(request, HttpStatus.BAD_REQUEST, e.getMessage());
			}
		} else if (call.getMethod() == HttpMethod.PUT && path.startsWith("/ho/loyalty/members/")) {
			String card = decode(path.substring("/ho/loyalty/members/".length()));
			try {
				answer = receiver.editMember(store, card,
						MAPPER.readValue(call.getBodyAsString(), LoyaltyMemberEditDTO.class));
			} catch (HoLoyaltyReceiver.NoRightException e) {
				return error(request, HttpStatus.FORBIDDEN, e.getMessage());
			} catch (NoSuchElementException e) {
				return error(request, HttpStatus.NOT_FOUND, e.getMessage());
			} catch (IllegalArgumentException e) {
				return error(request, HttpStatus.BAD_REQUEST, e.getMessage());
			} catch (IllegalStateException e) {
				return error(request, HttpStatus.CONFLICT, e.getMessage());
			}
		} else {
			return error(request, HttpStatus.NOT_FOUND, "no route " + call.getMethod() + " " + path);
		}
		return withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
				.body(HoLoyaltyService.COPY_MAPPER.writeValueAsString(answer)).createResponse(request);
	}

	private static ClientHttpResponse error(ClientHttpRequest request, HttpStatus status, String message)
			throws IOException {
		return withStatus(status).contentType(MediaType.APPLICATION_JSON)
				.body(MAPPER.writeValueAsString(Collections.singletonMap("error", message))).createResponse(request);
	}

	private static String decode(String value) {
		return value == null ? null : URLDecoder.decode(value, StandardCharsets.UTF_8);
	}
}
