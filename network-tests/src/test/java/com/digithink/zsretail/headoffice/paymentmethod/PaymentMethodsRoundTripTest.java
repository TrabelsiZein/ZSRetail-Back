package com.digithink.zsretail.headoffice.paymentmethod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.support.InMemoryStock;
import com.digithink.zsretail.headoffice.controller.HeadOfficeHeartbeatAPI;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.StoreService;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LinkJobRun;
import com.digithink.zsretail.store.holink.dto.PullAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.enumeration.LinkJobResult;
import com.digithink.zsretail.store.holink.model.LinkExchange;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.scheduler.CopiesDownJob;
import com.digithink.zsretail.store.holink.scheduler.HeartbeatJob;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.DownRecordLog;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.PaymentMethodsDownHandler;
import com.digithink.zsretail.store.paymentmethod.StorePaymentBed;
import com.digithink.zsretail.support.Installations;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0 (ZEN): the payment methods from the head office's page to a sale and a closing at the store. Both sides are real, each on
 * its own H2 database: the page's API, the validation, the changes; the heartbeat, the puller, the handler, the sale, the closing,
 * the ticket Z. Only the HTTP between them is a mock that calls the feed.
 */
class PaymentMethodsRoundTripTest {

	private static final String BARCODE = "0310100009800002897009796069";

	@TempDir
	Path folder;

	private HoPaymentBed office;
	private StorePaymentBed store;
	private String decides = "HEAD_OFFICE";
	private final List<LinkExchange> exchanges = new ArrayList<>();
	private PaymentMethodsDownHandler handler;
	private HeartbeatJob heartbeat;
	private CopiesDownJob copiesDown;
	private int pulls;
	private boolean down;
	private boolean olderHeadOffice;
	/** paymentmethod.enabled is not true at the head office: the heartbeat has no list to announce, the feed no provider. */
	private boolean hidden;

	@BeforeEach
	void setUp() throws Exception {
		office = new HoPaymentBed("payments_office").usual();
		store = new StorePaymentBed("payments_store").usual();
		store.setting("DEFAULT_LOCATION", "S1", ConfigType.STRING);
		start();
	}

	/** The store's client: its heartbeat in JSON to the head office's API, its pull to the head office's feed. */
	private HeadOfficeClient client() {
		StoreService stores = new StoreService();
		InMemoryStock.set(stores, StoreService.class, "storeRepository", office.context.getBean(StoreRepository.class));
		HeadOfficeHeartbeatAPI api = new HeadOfficeHeartbeatAPI(stores);
		if (!olderHeadOffice && !hidden) {
			InMemoryStock.set(api, HeadOfficeHeartbeatAPI.class, "paymentMethods", office.lists);
		}
		RestTemplate rest = new RestTemplate();
		MockRestServiceServer.bindTo(rest).build().expect(ExpectedCount.manyTimes(), requestTo("http://ho/api/ho/heartbeat"))
				.andRespond(request -> {
					if (down) {
						throw new java.net.ConnectException("connection refused");
					}
					ObjectMapper json = new ObjectMapper();
					HeadOfficeHeartbeatDTO body = json.readValue(((MockClientHttpRequest) request).getBodyAsString(),
							HeadOfficeHeartbeatDTO.class);
					TransactionTemplate transaction = new TransactionTemplate(
							office.context.getBean(PlatformTransactionManager.class));
					HeadOfficeHeartbeatAnswerDTO answer = transaction.execute(status -> api.heartbeat(office.store("S1"), body));
					if (olderHeadOffice) {
						answer.setPaymentMethodsOff(null); // a field it does not have
					}
					return withSuccess(json.writeValueAsString(answer), MediaType.APPLICATION_JSON).createResponse(request);
				});
		MockEnvironment file = new MockEnvironment().withProperty("node.type", "STORE").withProperty("headoffice.url", "http://ho/api")
				.withProperty("headoffice.api-key", "k").withProperty("ownership.payment-methods", decides);
		ApplicationModeService mode = new ApplicationModeService();
		InMemoryStock.set(mode, ApplicationModeService.class, "environment", file);
		ReflectionTestUtils.invokeMethod(mode, "initOwnership");
		HeadOfficeClient real = spy(new HeadOfficeClient(rest, store.context.getBean(GeneralSetupService.class), "http://ho/api",
				"k", "3.12.0", mode));
		if ("HEAD_OFFICE".equals(decides)) {
			ReflectionTestUtils.setField(real, "paymentMethods", new StaticListableBeanFactory(
					Collections.singletonMap("s1", handler)).getBeanProvider(PaymentMethodsDownHandler.class));
		}
		doAnswer(call -> {
			pulls++;
			return down ? PullAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "connection refused"))
					: PullAnswer.delivered(office.feed.pull(office.store("S1"), "payment_methods", call.getArgument(1),
							call.getArgument(2)));
		}).when(real).pull(eq(DataDomain.PAYMENT_METHODS), any(), anyInt());
		return real;
	}

	/** What the head office's page "Stores" says of this store. */
	private String atTheOffice() {
		StorePaymentMethodsState state = (StorePaymentMethodsState) ((List<?>) office.list.stores().getBody()).get(0);
		return state.getState() + (state.getReason() == null ? "" : " " + state.getReason() + " " + state.getDetails());
	}

	/** What the head office's page says of the fixed methods' codes of the stores that follow. */
	private List<String> codesAtTheOffice() {
		Map<?, ?> state = (Map<?, ?>) office.list.state().getBody();
		List<String> shown = ((List<?>) state.get("storeCodes")).stream().map(StorePaymentMethodCodes.Row.class::cast)
				.map(row -> row.getStore() + " " + row.getName() + ": " + row.getStoreCode() + " -> " + row.getHeadOfficeCode() + " "
						+ row.getState())
				.collect(Collectors.toList());
		((List<?>) state.get("storesNotTelling")).forEach(code -> shown.add(code + " did not tell"));
		return shown;
	}

	@AfterEach
	void tearDown() {
		office.close();
		store.close();
	}

	/** The store's link after a start: nothing remembered but the database. */
	private void start() {
		handler = new PaymentMethodsDownHandler(store.writer, store.context.getBean(DownRecordLog.class),
				store.context.getBean(PlatformTransactionManager.class));
		HeadOfficeClient client = client();
		LinkExchangeRepository log = mock(LinkExchangeRepository.class);
		when(log.save(any())).thenAnswer(call -> {
			exchanges.add(call.getArgument(0));
			return call.getArgument(0);
		});
		LinkExchangeLog exchangeLog = new LinkExchangeLog(log, TransactionOperations.withoutTransaction(), 30);
		CopiesDownPuller puller = new CopiesDownPuller(client, Collections.singletonList(handler),
				store.context.getBean(DownCursorRepository.class), exchangeLog, TransactionOperations.withoutTransaction());
		copiesDown = new CopiesDownJob(puller, 1800);
		heartbeat = new HeartbeatJob(client, new HeadOfficeLinkStatus(), exchangeLog, 180);
		InMemoryStock.set(heartbeat, HeartbeatJob.class, "paymentMethods", new StaticListableBeanFactory(
				Collections.singletonMap("s1", handler)).getBeanProvider(PaymentMethodsDownHandler.class));
		InMemoryStock.set(heartbeat, HeartbeatJob.class, "copiesDown",
				new StaticListableBeanFactory(Collections.singletonMap("s1", puller)).getBeanProvider(CopiesDownPuller.class));
	}

	private Long id(String code) {
		return store.methods.findByCode(code).get().getId();
	}

	private void renameAtTheOffice(String code, String name) {
		PaymentMethod sent = office.sent(code);
		sent.setName(name);
		assertEquals(200, office.update(sent).getStatusCodeValue());
	}

	private String name(String code) {
		return store.methods.findByCode(code).get().getName();
	}

	@Test
	@DisplayName("The head office prepares its list and validates it; the store receives it, sells with a new method and a scanned"
			+ " ticket, closes, and its ticket Z has the head office's codes")
	void fromTheOfficeToTheClosing() throws Exception {
		Long session = store.open("S1");
		Long cheque = id("CLIENT_CHEQUE");
		store.sell(cheque); // before the list
		Long own = store.method("MOBILE", "Paiement mobile", null, PaymentMethodBehaviour.AMOUNT).getId();

		office.rename("CLIENT_CHEQUE", "CHQ");
		office.method("VIR", "Virement", null, PaymentMethodBehaviour.AMOUNT);
		assertEquals(201, office.ticket("TR", "Sodexo", "031").getStatusCodeValue());
		office.store("S1");
		assertEquals(Collections.emptyList(), codesAtTheOffice(), "a store that never called: nothing known, nothing said");
		heartbeat.run();
		assertEquals(Collections.singletonList("S1 Chèque: CLIENT_CHEQUE -> CHQ WILL_CHANGE"), codesAtTheOffice(),
				"before the validation: the store's cheque will take the head office's code, the one it sends to the ERP");
		assertEquals(0, pulls, "not validated: nothing asked");
		assertEquals("HEAD_OFFICE_NOT_READY", handler.state().get("state").toString());
		assertEquals("NOT_VALIDATED", atTheOffice());

		office.list.validate();
		assertEquals("WAITING", atTheOffice());
		LinkJobRun run = heartbeat.run();
		assertTrue(run.isRunAgainSoon(), "the next heartbeat tells the head office soon");
		assertEquals(1, pulls);
		assertEquals(Arrays.asList("CHQ Chèque", "CLIENT_ESPECES Espèces", "MOBILE Paiement mobile off",
				"RETURN_VOUCHER Bon de retour", "TR Ticket restaurant", "VIR Virement"),
				store.shown().stream().sorted().collect(Collectors.toList()));
		assertEquals(office.lists.content(), withoutTheOneOff(own));
		assertEquals("RECEIVED", handler.state().get("state").toString());
		assertEquals(office.lists.version(), handler.state().get("version"));
		assertEquals(Collections.singletonList("S1 Chèque: CLIENT_CHEQUE -> CHQ WILL_CHANGE"), codesAtTheOffice(),
				"until the store's next heartbeat");
		heartbeat.run();
		assertEquals(Collections.singletonList("S1 Chèque: CLIENT_CHEQUE -> CHQ CHANGED"), codesAtTheOffice(),
				"after the validation: said as done, with the code before");

		store.sell(id("VIR"));
		store.sell(id("TR"), BARCODE);
		store.sell(id("CHQ"));
		Map<Long, Double> counted = new LinkedHashMap<>();
		store.toCount(session).forEach(code -> counted.put(id(code), code.equals("CHQ") ? 20.0 : 10.0));
		counted.put(id("CLIENT_ESPECES"), 100.0);
		SessionReportTicketDTO z = store.close(session, counted);
		assertEquals(Arrays.asList("CHQ 20.0 20.0", "CLIENT_ESPECES 100.0 100.0", "TR 10.0 10.0", "VIR 10.0 10.0"),
				z.getControl().stream().map(line -> line.getCode() + " " + line.getExpected() + " " + line.getCounted()).sorted()
						.collect(Collectors.toList()));

		assertFalse(heartbeat.run().isRunAgainSoon());
		assertEquals("RECEIVED", atTheOffice());
		copiesDown.run();
		assertEquals(1, pulls, "nothing new: no request, neither by the heartbeat nor by the copies down");
	}

	private PaymentMethodListDTO withoutTheOneOff(Long method) {
		store.jdbc.update("update payment_method set code = 'zz' where id = ?", method);
		PaymentMethodListDTO list = store.list();
		list.getMethods().removeIf(line -> line.getCode().equals("zz"));
		list.setVersion(office.lists.version());
		store.jdbc.update("update payment_method set code = 'MOBILE' where id = ?", method);
		return list;
	}

	@Test
	@DisplayName("Head office down: the store sells and closes with its last list; back, it receives what changed meanwhile")
	void headOfficeDown() {
		office.list.validate();
		heartbeat.run();
		down = true;
		renameAtTheOffice("CLIENT_CHEQUE", "Chèque bancaire");
		assertEquals(LinkJobResult.ERROR, heartbeat.run().getResult());
		copiesDown.run();
		assertEquals("Chèque", name("CLIENT_CHEQUE"));
		Long session = store.open("S1");
		store.sell(id("CLIENT_CHEQUE"));
		store.close(session, Collections.singletonMap(id("CLIENT_CHEQUE"), 10.0));
		assertEquals("RECEIVED", handler.state().get("state").toString());

		start(); // a start while it is still down: the last state is kept
		heartbeat.run();
		assertEquals("RECEIVED", handler.state().get("state").toString());
		assertEquals("Chèque", name("CLIENT_CHEQUE"));
		down = false;
		heartbeat.run();
		assertEquals("Chèque bancaire", name("CLIENT_CHEQUE"));
	}

	@Test
	@DisplayName("3.14.0: a code corrected before the validation: the store, which has the method under the old code, keeps one method")
	void codeCorrectedBeforeTheValidation() {
		Long meal = id("TR");
		store.convention("C1", "TR");
		office.rename("TR", "TICKET_RESTAURANT");
		office.list.validate();
		heartbeat.run();
		assertEquals(Arrays.asList("CLIENT_ESPECES Espèces", "CLIENT_CHEQUE Chèque", "RETURN_VOUCHER Bon de retour",
				"TICKET_RESTAURANT Ticket restaurant"), store.shown());
		assertEquals(meal, id("TICKET_RESTAURANT"));
		assertEquals("TICKET_RESTAURANT", store.accepted("C1"));
	}

	@Test
	@DisplayName("3.14.0: the code changed twice after the validation while the store was offline, its session open: one method, the past"
			+ " payment linked, the closing with one line")
	void codeChangedTwiceOffline() throws Exception {
		office.ticket("TR", "Sodexo", "031");
		office.list.validate();
		heartbeat.run();
		Long meal = id("TR");
		Long session = store.open("S1");
		store.sell(meal, BARCODE);
		down = true;
		assertEquals(200, office.rename("TR", "TICKETS").getStatusCodeValue());
		heartbeat.run();
		assertEquals(200, office.rename("TICKETS", "RESTO").getStatusCodeValue());
		assertEquals(meal, id("TR"));
		down = false;
		heartbeat.run();
		assertEquals(4, store.shown().size(), store.shown().toString());
		assertEquals(meal, id("RESTO"));
		assertEquals(Collections.singletonList(meal + ": 10.0"), store.payments());
		SessionReportTicketDTO z = store.close(session, Collections.singletonMap(meal, 10.0));
		assertEquals(Collections.singletonList("RESTO 10.0 10.0"), z.getControl().stream().filter(line -> !"CLIENT_ESPECES".equals(line.getCode()))
				.map(line -> line.getCode() + " " + line.getExpected() + " " + line.getCounted()).collect(Collectors.toList()));

		assertEquals(200, office.rename("RESTO", "TR").getStatusCodeValue(), "a code taken back");
		heartbeat.run();
		assertEquals(meal, id("TR"));
		assertEquals(4, store.shown().size());
		int asked = pulls;
		heartbeat.run();
		assertEquals(asked, pulls);
	}

	@Test
	@DisplayName("3.14.0: a store that never received the list before the change; and a 3.13 store, which ignores the old codes: a second"
			+ " method, the first one switched off")
	void neverReceivedOrOlder() throws Exception {
		Long meal = id("TR");
		office.list.validate();
		office.rename("TR", "RESTO");
		// What a 3.13 store reads of this list: the field it does not have is ignored, its rows are found by the code only
		ObjectMapper json = new ObjectMapper();
		PaymentMethodListDTO older = json.treeToValue(office.feed.pull(office.store("S1"), "payment_methods", "", 100).getRecords().get(0),
				PaymentMethodListDTO.class);
		assertEquals(Collections.singletonList("TR"), StorePaymentBed.in(older, "RESTO").getOldCodes());
		older.getMethods().forEach(method -> method.setOldCodes(null));
		try (StorePaymentBed before = new StorePaymentBed("payments_store_3_13").usual()) {
			assertTrue(before.write(older));
			assertEquals(Arrays.asList("TR Ticket restaurant off", "RESTO Ticket restaurant"), before.shown().subList(3, 5));
		}

		heartbeat.run();
		assertEquals(4, store.shown().size());
		assertEquals(meal, id("RESTO"));
	}

	@Test
	@DisplayName("The setting removed, the store changes its methods, the setting set again: the first heartbeat puts the head"
			+ " office's list back, though it did not change")
	void settingRemovedThenSetAgain() {
		office.list.validate();
		heartbeat.run();
		String version = office.lists.version();
		String told = office.store("S1").getPaymentMethodCodes();
		assertTrue(told.startsWith("{\"now\":{"), told);
		decides = "LOCAL";
		HeadOfficeClient itself = client();
		assertNull(ReflectionTestUtils.<HeadOfficeHeartbeatDTO>invokeMethod(itself, "heartbeatBody").getPaymentMethods(),
				"a store that decides itself sends what it sent before: nothing of its payment methods, no query");
		itself.heartbeat();
		assertEquals("NOT_FOLLOWING", atTheOffice());
		assertEquals(told, office.store("S1").getPaymentMethodCodes(), "kept, and not shown");
		assertEquals(Collections.emptyList(), codesAtTheOffice());
		decides = "HEAD_OFFICE";
		store.jdbc.update("update payment_method set name = 'Local' where code = 'CLIENT_CHEQUE'");
		store.jdbc.update("update payment_method set active = false where code = 'TR'");
		store.jdbc.update("update general_setup set valeur = '1' where code = 'PLAFOND_ESPECE'");
		start();
		heartbeat.run();
		assertEquals(version, office.lists.version());
		assertEquals("Chèque", name("CLIENT_CHEQUE"));
		assertTrue(store.methods.findByCode("TR").get().getActive());
		assertEquals("3000", store.setting("PLAFOND_ESPECE"));
	}

	@Test
	@DisplayName("A backup of the head office put back: its older list is another version, the store follows it")
	void backupPutBack() {
		office.list.validate();
		heartbeat.run();
		String before = office.lists.version();
		String backup = folder.resolve("backup.sql").toString();
		office.jdbc.execute("script drop to '" + backup + "'");
		renameAtTheOffice("CLIENT_CHEQUE", "Chèque bancaire");
		office.method("VIR", "Virement", null, PaymentMethodBehaviour.AMOUNT);
		renameAtTheOffice("VIR", "Virement bancaire");
		heartbeat.run();
		assertEquals("Chèque bancaire", name("CLIENT_CHEQUE"));

		office.jdbc.execute("runscript from '" + backup + "'");
		assertEquals(before, office.lists.version());
		heartbeat.run();
		assertEquals("Chèque", name("CLIENT_CHEQUE"));
		assertFalse(store.methods.findByCode("VIR").get().getActive());
	}

	@Test
	@DisplayName("Refused: the store keeps its whole list and says why, across a restart too; asked again by the copies down, not"
			+ " at each heartbeat; corrected at the head office, received")
	void refusedThenCorrected() {
		store.method("CHQ", "Chèque cadeau", null, PaymentMethodBehaviour.AMOUNT); // the store's own method has this code
		office.rename("CLIENT_CHEQUE", "CHQ"); // and the head office's cheque too
		office.list.validate();
		renameAtTheOffice("CHQ", "Chèque bancaire");
		assertTrue(heartbeat.run().isRunAgainSoon(), "the head office is told soon");
		assertEquals("Chèque", name("CLIENT_CHEQUE"));
		Map<String, Object> state = handler.state();
		assertEquals("REFUSED", state.get("state").toString());
		assertEquals("CODE_OTHER_TYPE", state.get("reason"));
		assertEquals("CLIENT_CHEQUE", ((Map<?, ?>) state.get("details")).get("headOfficeType"));
		assertNull(state.get("version"));
		assertTrue(exchanges.stream().anyMatch(row -> row.getResult() == LinkJobResult.WARNING), "a line of the exchange log");

		heartbeat.run();
		assertEquals("REFUSED CODE_OTHER_TYPE {code=CHQ, storeName=Chèque cadeau, storeType=, headOfficeType=CLIENT_CHEQUE}",
				atTheOffice());
		assertEquals(1, pulls);
		copiesDown.run();
		assertEquals(2, pulls);
		start();
		assertEquals("REFUSED", handler.state().get("state").toString());

		// Corrected at the head office: its cheque takes another code (a fixed method's code changes, once confirmed)
		assertEquals(200, office.rename("CHQ", "CHEQUE").getStatusCodeValue());
		heartbeat.run();
		state = handler.state();
		assertEquals("RECEIVED", state.get("state").toString());
		assertFalse(state.containsKey("reason"));
		assertEquals("Chèque bancaire", name("CHEQUE"));
		assertFalse(store.methods.findByCode("CHQ").get().getActive(), "the store's own method, not in the list: switched off");
		heartbeat.run();
		assertEquals("RECEIVED", atTheOffice());
	}

	@Test
	@DisplayName("The store's database fails while it writes: nothing changed, asked again at the next heartbeat, no hurry; the"
			+ " store's page and the head office say the error with a short reason, until the next success")
	void databaseFails() {
		office.list.validate();
		renameAtTheOffice("CLIENT_CHEQUE", "Chèque bancaire");
		store.jdbc.execute("alter table hol_down_record rename to gone");
		LinkJobRun run = heartbeat.run();
		assertEquals(LinkJobResult.SUCCESS, run.getResult());
		assertFalse(run.isRunAgainSoon());
		assertEquals("Chèque", name("CLIENT_CHEQUE"));
		assertEquals("WAITING", atTheOffice(), "not told yet: at the next heartbeat");
		assertEquals(1, pulls);

		// 3.12.0, after the review: said to the head office at the next heartbeat, which tries again
		heartbeat.run();
		assertEquals(2, pulls, "a technical error is tried again at each heartbeat");
		String told = atTheOffice();
		assertTrue(told.startsWith("ERROR TECHNICAL_ERROR {kind=OTHER, cause="), told);
		assertTrue(told.toLowerCase().contains("hol_down_record"), told);
		assertEquals(1, exchanges.stream().filter(row -> row.getResult() == LinkJobResult.ERROR).count(),
				"one line of the exchange log for the two failures");

		store.jdbc.execute("alter table gone rename to hol_down_record");
		heartbeat.run();
		assertEquals("Chèque bancaire", name("CLIENT_CHEQUE"));
		assertEquals("RECEIVED", handler.state().get("state").toString());
		heartbeat.run();
		assertEquals("RECEIVED", atTheOffice());
	}

	@Test
	@DisplayName("An older head office announces nothing: the store asks nothing and keeps its methods")
	void olderHeadOffice() {
		olderHeadOffice = true;
		start();
		office.list.validate();
		renameAtTheOffice("CLIENT_CHEQUE", "Chèque bancaire");
		heartbeat.run();
		copiesDown.run();
		assertEquals(0, pulls);
		assertEquals("Chèque", name("CLIENT_CHEQUE"));
		assertEquals("HEAD_OFFICE_NOT_READY", handler.state().get("state").toString());
	}

	@Test
	@DisplayName("The head office hides the function (paymentmethod.enabled off) with a store that follows: nothing asked, the store keeps"
			+ " its methods, sells and closes, its page says why; shown again, the store follows again")
	void hiddenAtTheHeadOffice() {
		office.list.validate();
		heartbeat.run();
		assertEquals("RECEIVED", handler.state().get("state").toString());
		assertEquals(1, pulls);
		hidden = true;
		renameAtTheOffice("CLIENT_CHEQUE", "Chèque bancaire");
		List<String> before = store.shown();
		for (int start = 0; start < 2; start++) { // the running store, then the store after a restart
			start();
			assertFalse(heartbeat.run().isRunAgainSoon());
			copiesDown.run();
			assertEquals("HEAD_OFFICE_OFF", handler.state().get("state").toString());
			assertEquals(office.lists.version().length(), handler.state().get("version").toString().length(), "the list it has");
		}
		assertEquals(1, pulls, "no request");
		assertEquals(before, store.shown());
		Long session = store.open("S1");
		store.sell(id("CLIENT_CHEQUE"));
		store.close(session, Collections.singletonMap(id("CLIENT_CHEQUE"), 10.0));

		hidden = false;
		start();
		heartbeat.run();
		assertEquals("RECEIVED", handler.state().get("state").toString());
		assertEquals("Chèque bancaire", name("CLIENT_CHEQUE"));
	}

	@Test
	@DisplayName("A store before 3.12.0 names no payment methods: too old at the head office, told nothing; one that never called:"
			+ " unknown")
	void olderStore() {
		office.list.validate();
		office.store("S1");
		assertEquals("UNKNOWN", atTheOffice());
		StoreService stores = new StoreService();
		InMemoryStock.set(stores, StoreService.class, "storeRepository", office.context.getBean(StoreRepository.class));
		HeadOfficeHeartbeatAPI api = new HeadOfficeHeartbeatAPI(stores);
		InMemoryStock.set(api, HeadOfficeHeartbeatAPI.class, "paymentMethods", office.lists);
		HeadOfficeHeartbeatDTO older = new HeadOfficeHeartbeatDTO("3.11.0", Collections.singletonMap("PROMOTIONS", "HEAD_OFFICE"),
				Collections.emptyList());
		assertNull(new TransactionTemplate(office.context.getBean(PlatformTransactionManager.class))
				.execute(status -> api.heartbeat(office.store("S1"), older)).getPaymentMethodsVersion());
		assertEquals("TOO_OLD", atTheOffice());
	}

	@Test
	@DisplayName("ParaFendri's store alone follows the head office; a store without the setting (EMTOP, Happyness, ZEN today): no handler; a version told by the"
			+ " head office changes nothing, no request, no query")
	void withoutTheSetting() {
		List<String> with = Installations.machineFiles().stream()
				.filter(file -> Installation.PAYMENT_METHODS_FROM_HEAD_OFFICE.isTrue(Installations.machine(file)))
				.sorted().collect(Collectors.toList());
		assertEquals(Collections.singletonList("customers/parafendri-store.properties"), with,
				"ParaFendri's store only; every other one LOCAL, ZEN's stores too until it is decided");

		DownCursorRepository cursors = mock(DownCursorRepository.class);
		LinkExchangeLog log = mock(LinkExchangeLog.class);
		HeadOfficeClient other = mock(HeadOfficeClient.class);
		when(other.heartbeat()).thenReturn(HeadOfficeCallResult.online("2026-12-24T10:00:00.000+01:00")
				.withPaymentMethodsVersion("0123456789abcdef"));
		CopiesDownPuller puller = new CopiesDownPuller(other, Collections.emptyList(), cursors, log,
				TransactionOperations.withoutTransaction());
		HeartbeatJob job = new HeartbeatJob(other, new HeadOfficeLinkStatus(), log, 180);
		InMemoryStock.set(job, HeartbeatJob.class, "copiesDown",
				new StaticListableBeanFactory(Collections.singletonMap("s1", puller)).getBeanProvider(CopiesDownPuller.class));
		assertFalse(job.run().isRunAgainSoon());
		new CopiesDownJob(puller, 1800).run();
		verify(other, never()).pull(any(), any(), anyInt());
		verifyNoInteractions(cursors);
	}
}
