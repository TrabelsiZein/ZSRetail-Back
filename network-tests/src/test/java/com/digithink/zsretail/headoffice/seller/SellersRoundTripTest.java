package com.digithink.zsretail.headoffice.seller;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.eventlog.service.EventLog;
import com.digithink.zsretail.core.eventlog.service.NewEvent;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.SellerListDTO;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.headoffice.controller.HeadOfficeHeartbeatAPI;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ChangeFilter;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.StoreService;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.controller.SellerStateAPI;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.PullAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.scheduler.CopiesDownJob;
import com.digithink.zsretail.store.holink.scheduler.HeartbeatJob;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.DownRecordLog;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.SellersDownHandler;
import com.digithink.zsretail.store.seller.controller.SellerAPI;
import com.digithink.zsretail.store.seller.model.Seller;
import com.digithink.zsretail.store.seller.repository.SellerRepository;
import com.digithink.zsretail.store.seller.service.SellerCards;
import com.digithink.zsretail.store.seller.service.SellerEvents;
import com.digithink.zsretail.store.seller.service.SellerLines;
import com.digithink.zsretail.store.seller.service.SellerListWriter;
import com.digithink.zsretail.store.seller.service.SellerModeCheck;
import com.digithink.zsretail.store.seller.service.SellerNames;
import com.digithink.zsretail.store.seller.service.SellerService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0 (ZEN): the sellers from the head office's page to the tills and back. Both sides are real, each on its own H2 database: the
 * page's API, the feed, the heartbeat, the puller, the handler, the store's sellers and their API. Only the HTTP between them is a
 * mock that calls the head office.
 */
class SellersRoundTripTest {

	/** One store: its database, its link. */
	private final class StoreSide {
		private final String code;
		private final AnnotationConfigApplicationContext context;
		private final List<NewEvent> events = new ArrayList<>();
		private final List<HeadOfficeHeartbeatDTO> told = new ArrayList<>();
		private final List<HeadOfficeHeartbeatAnswerDTO> answers = new ArrayList<>();
		/** ownership.sellers=HEAD_OFFICE; false: no line. */
		private boolean follows;
		private String version = "3.12.0";
		private boolean offline;
		/** The store's database does not answer while a list is written. */
		private boolean broken;
		private int pulls;
		private ApplicationModeService mode;
		private SellersDownHandler handler;
		private HeartbeatJob heartbeat;
		private CopiesDownJob copiesDown;

		StoreSide(String code, boolean follows) {
			this.code = code;
			this.follows = follows;
			context = STORES.computeIfAbsent(code, SellersRoundTripTest::storeContext);
			empty(context);
			setting("DEFAULT_LOCATION", code);
			EventLog journal = context.getBean(EventLog.class);
			org.mockito.Mockito.reset(journal);
			when(journal.stores(any())).thenReturn(true);
			doAnswer(call -> events.add(call.getArgument(0))).when(journal).write(any());
			start();
		}

		private void setting(String setting, String value) {
			GeneralSetupRepository settings = context.getBean(GeneralSetupRepository.class);
			GeneralSetup row = settings.findByCode(setting).orElseGet(GeneralSetup::new);
			row.setCode(setting);
			row.setConfigType(ConfigType.STRING);
			row.setValeur(value);
			settings.save(row);
		}

		/** The link after a start: nothing remembered but the database. */
		void start() {
			mode = mode(follows);
			SellerListWriter writer = new SellerListWriter(sellers(), context.getBean(SellerCards.class),
					context.getBean(GeneralSetupService.class)) {
				@Override
				public Done apply(SellerListDTO list) {
					Done done = super.apply(list);
					if (broken) {
						throw new org.springframework.dao.CannotAcquireLockException("deadlock " + System.nanoTime());
					}
					return done;
				}
			};
			handler = follows ? new SellersDownHandler(writer, context.getBean(SellerEvents.class), context.getBean(DownRecordLog.class),
					context.getBean(PlatformTransactionManager.class)) : null;
			HeadOfficeClient client = client();
			LinkExchangeLog exchanges = new LinkExchangeLog(mock(LinkExchangeRepository.class),
					TransactionOperations.withoutTransaction(), 30);
			CopiesDownPuller puller = new CopiesDownPuller(client, follows ? Collections.singletonList(handler) : Collections.emptyList(),
					context.getBean(DownCursorRepository.class), exchanges,
					new TransactionTemplate(context.getBean(PlatformTransactionManager.class)));
			copiesDown = new CopiesDownJob(puller, 1800);
			heartbeat = new HeartbeatJob(client, new HeadOfficeLinkStatus(), exchanges, 180);
			provide(heartbeat, "sellers", handler, SellersDownHandler.class);
			provide(heartbeat, "copiesDown", puller, CopiesDownPuller.class);
		}

		/** Its file as it is now: another line in it is read at the next start only. */
		void restart(boolean headOfficeDecides) {
			follows = headOfficeDecides;
			start();
		}

		private ApplicationModeService mode(boolean headOfficeDecides) {
			MockEnvironment file = new MockEnvironment().withProperty("node.type", "STORE").withProperty("seller.enabled", "true")
					.withProperty("headoffice.url", "http://ho/api").withProperty("headoffice.api-key", "k");
			if (headOfficeDecides) {
				file.withProperty("ownership.sellers", "HEAD_OFFICE");
			}
			ApplicationModeService mode = new ApplicationModeService();
			put(mode, "environment", file);
			org.springframework.test.util.ReflectionTestUtils.invokeMethod(mode, "initOwnership");
			return mode;
		}

		private HeadOfficeClient client() {
			RestTemplate rest = new RestTemplate();
			MockRestServiceServer.bindTo(rest).build().expect(ExpectedCount.manyTimes(), requestTo("http://ho/api/ho/heartbeat"))
					.andRespond(request -> {
						if (offline) {
							throw new java.net.ConnectException("connection refused");
						}
						ObjectMapper json = new ObjectMapper();
						HeadOfficeHeartbeatDTO body = json.readValue(((MockClientHttpRequest) request).getBodyAsString(),
								HeadOfficeHeartbeatDTO.class);
						told.add(body);
						HeadOfficeHeartbeatAnswerDTO answer = heartbeatApi().heartbeat(store(code), body);
						answers.add(answer);
						return withSuccess(json.writeValueAsString(answer), MediaType.APPLICATION_JSON).createResponse(request);
					});
			HeadOfficeClient real = spy(new HeadOfficeClient(rest, context.getBean(GeneralSetupService.class), "http://ho/api", "k",
					version, mode));
			provide(real, "sellers", handler, SellersDownHandler.class);
			doAnswer(call -> {
				pulls++;
				return offline ? PullAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE, "connection refused"))
						: PullAnswer.delivered(office.getBean(CopiesDownFeed.class).pull(store(code), "sellers", call.getArgument(1),
								call.getArgument(2)));
			}).when(real).pull(eq(DataDomain.SELLERS), any(), anyInt());
			return real;
		}

		/** Heartbeats until the store does not ask for another at once; how many. */
		int beat() {
			int count = 0;
			com.digithink.zsretail.store.holink.dto.LinkJobRun result;
			do {
				assertTrue(++count < 6, "endless");
				result = heartbeat.run();
				assertEquals("SUCCESS", result.getResult().name(), result.getMessage());
			} while (result.isRunAgainSoon());
			return count;
		}

		SellerRepository sellers() {
			return context.getBean(SellerRepository.class);
		}

		/** The page "Vendeurs" of the store. */
		SellerAPI page() {
			return page(mode);
		}

		private SellerAPI page(ApplicationModeService decided) {
			SellerAPI page = new SellerAPI();
			put(page, "service", context.getBean(SellerService.class));
			put(page, "currentUserProvider", users);
			put(page, "modes", decided);
			return page;
		}

		/** The store's own page creates one, while the store decides (before the switch, for a store that follows); his id. */
		long own(String sellerCode, String name) {
			ResponseEntity<?> answer = page(mode(false)).create(form(sellerCode, name));
			assertEquals(200, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
			return ((Number) ((Map<?, ?>) answer.getBody()).get("id")).longValue();
		}

		Seller seller(String sellerCode) {
			return sellers().findByCode(sellerCode).get();
		}

		/** The till's sellers: "code name card" by name. */
		List<String> till() {
			return ((List<?>) page().till().getBody()).stream().map(Map.class::cast)
					.map(one -> one.get("code") + " " + one.get("name") + " " + one.get("cardNumber")).collect(Collectors.toList());
		}

		/** The codes of the till's sellers. */
		List<String> tillCodes() {
			return till().stream().map(one -> one.split(" ")[0]).sorted().collect(Collectors.toList());
		}

		void mandatory(boolean mandatory) {
			setting(SellerSettings.MODE, mandatory ? SellerSettings.MANDATORY : SellerSettings.OPTIONAL);
		}

		/** A ticket on hold (or paid) with one line of this seller; the line's id. */
		long ticket(String number, TransactionStatus status, long sellerId) {
			Item item = context.getBean(ItemRepository.class).findAll().stream().findFirst().orElseGet(() -> {
				Item one = new Item();
				one.setItemCode("ART1");
				one.setName("Article");
				return context.getBean(ItemRepository.class).save(one);
			});
			SalesHeader header = new SalesHeader();
			header.setSalesNumber(number);
			header.setStatus(status);
			header = context.getBean(SalesHeaderRepository.class).save(header);
			SalesLine line = new SalesLine();
			line.setSalesHeader(header);
			line.setItem(item);
			line.setQuantity(BigDecimal.ONE);
			line.setUnitPrice(10.0);
			line.setLineTotal(10.0);
			line.setUnitPriceIncludingVat(11.9);
			line.setLineTotalIncludingVat(11.9);
			line.setSellerId(sellerId);
			return context.getBean(SalesLineRepository.class).save(line).getId();
		}

		/** The line as a ticket, a return or a reprint reads it: the seller's code and name. */
		String sellerOfLine(long lineId) {
			SalesLine line = context.getBean(SalesLineRepository.class).findById(lineId).get();
			context.getBean(SellerNames.class).fill(Collections.singletonList(line));
			return line.getSellerCode() + " " + line.getSellerName();
		}

		/** The till pays a ticket with this line's seller, as SalesHeaderService checks it before it writes. */
		void pay(long lineId) {
			SalesLine line = context.getBean(SalesLineRepository.class).findById(lineId).get();
			ProcessSaleRequestDTO.SaleLineDTO sent = new ProcessSaleRequestDTO.SaleLineDTO();
			sent.setSellerId(line.getSellerId());
			context.getBean(SellerLines.class).check(Collections.singletonList(sent), true);
		}

		Map<?, ?> ownState() {
			return (Map<?, ?>) new SellerStateAPI(handler, users).state().getBody();
		}

		/** What the head office's page says of this store. */
		StoreSellersState shown() {
			return ((List<?>) api().stores().getBody()).stream().map(StoreSellersState.class::cast)
					.filter(one -> one.getCode().equals(code)).findFirst().get();
		}

		String state() {
			return String.valueOf(shown().getState());
		}
	}

	/** The databases stay open from a test to the next one, emptied: opening one takes seconds. */
	private static final Map<String, AnnotationConfigApplicationContext> STORES = new HashMap<>();
	private static AnnotationConfigApplicationContext office;
	private static final CurrentUserProvider users = mock(CurrentUserProvider.class);
	private final List<StoreSide> opened = new ArrayList<>();
	/** The head office: with the page, without seller.enabled=true, or older than 3.12.0. */
	private enum Office { ON, OFF, OLDER }
	private Office kind = Office.ON;

	private static AnnotationConfigApplicationContext storeContext(String code) {
		Map<String, Object> file = new HashMap<>();
		file.put("node.type", "STORE");
		file.put("headoffice.url", "http://ho/api");
		file.put("headoffice.api-key", "k");
		file.put("seller.enabled", "true");
		file.put("ownership.sellers", "HEAD_OFFICE"); // the beans; what the store follows is the mode of its last start
		return JpaContext.start("sellers_" + code, "store", file, CurrentUserProvider.class, mock(EventLog.class),
				GeneralSetupService.class, TaxStampRule.class, DownRecordLog.class, SellerCards.class, SellerEvents.class,
				SellerService.class, SellerListWriter.class, SellerLines.class, SellerNames.class, SellerModeCheck.class);
	}

	private static void empty(AnnotationConfigApplicationContext context) {
		JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
		List<String> statements = new ArrayList<>(Collections.singletonList("SET REFERENTIAL_INTEGRITY FALSE"));
		jdbc.queryForList("select table_name from information_schema.tables where table_schema = 'PUBLIC'", String.class)
				.forEach(table -> statements.add("TRUNCATE TABLE " + table + " RESTART IDENTITY"));
		statements.add("SET REFERENTIAL_INTEGRITY TRUE");
		jdbc.batchUpdate(statements.toArray(new String[0]));
	}

	@BeforeEach
	void setUp() {
		org.mockito.Mockito.reset(users);
		when(users.getCurrentUserName()).thenReturn("zen");
		when(users.currentUserHasPermission(anyString())).thenReturn(true);
		if (office == null) {
			Map<String, Object> file = new HashMap<>();
			file.put("node.type", "HEAD_OFFICE");
			file.put("seller.enabled", "true");
			office = JpaContext.start("sellers_office", "headoffice", file, users, CopiesDownFeed.class, HoSellerLists.class,
					HoSellers.class, HoSellerHistory.class, HoSellerAPI.class);
		}
		empty(office);
	}

	@AfterAll
	static void close() {
		STORES.values().forEach(AnnotationConfigApplicationContext::close);
		office.close();
	}

	private StoreSide open(String code) {
		return open(code, true);
	}

	private StoreSide open(String code, boolean follows) {
		store(code);
		StoreSide one = new StoreSide(code, follows);
		opened.add(one);
		return one;
	}

	private HoSellerAPI api() {
		return office.getBean(HoSellerAPI.class);
	}

	private HeadOfficeHeartbeatAPI heartbeatApi() {
		StoreService stores = new StoreService() { // as in the application: a transaction around the contact, none around the heartbeat
			@Override
			public void recordContact(Long id, HeadOfficeHeartbeatDTO heartbeat, LocalDateTime when) {
				new TransactionTemplate(office.getBean(PlatformTransactionManager.class))
						.executeWithoutResult(status -> super.recordContact(id, heartbeat, when));
			}
		};
		put(stores, "storeRepository", office.getBean(StoreRepository.class));
		HeadOfficeHeartbeatAPI api = new HeadOfficeHeartbeatAPI(stores) {
			@Override
			public HeadOfficeHeartbeatAnswerDTO heartbeat(Store store, HeadOfficeHeartbeatDTO body) {
				HeadOfficeHeartbeatAnswerDTO answer = super.heartbeat(store, body);
				if (kind == Office.OLDER) {
					answer.setSellers(null);
				}
				return answer;
			}
		};
		put(api, "copiesDownFeed", office.getBean(CopiesDownFeed.class));
		if (kind == Office.ON) {
			put(api, "sellers", office.getBean(HoSellerLists.class));
		}
		return api;
	}

	/** Not ReflectionTestUtils: it prints the bean, which a proxy cannot do on JDK 21. */
	private static void put(Object target, String name, Object value) {
		Field field = ReflectionUtils.findField(target.getClass(), name);
		ReflectionUtils.makeAccessible(field);
		ReflectionUtils.setField(field, target, value);
	}

	private static <T> void provide(Object target, String name, T bean, Class<T> type) {
		put(target, name, new StaticListableBeanFactory(bean == null ? Collections.emptyMap() : Collections.singletonMap("one", bean))
				.getBeanProvider(type));
	}

	private Store store(String code) {
		StoreRepository stores = office.getBean(StoreRepository.class);
		return stores.findByCodeIgnoreCase(code).orElseGet(() -> {
			Store store = new Store();
			store.setCode(code);
			store.setName("Store " + code);
			store.setApiKeyHash("hash-" + code);
			return stores.save(store);
		});
	}

	private static SellerService.Form form(String code, String name) {
		SellerService.Form form = new SellerService.Form();
		form.code = code;
		form.name = name;
		return form;
	}

	/** No store named: every store. */
	private HoSellers.Form asked(String code, String name, String... stores) {
		HoSellers.Form form = new HoSellers.Form();
		form.code = code;
		form.name = name;
		form.allStores = stores.length == 0;
		form.storeIds = Arrays.stream(stores).map(one -> store(one).getId()).collect(Collectors.toList());
		return form;
	}

	/** On the head office's page; his id. */
	private long create(String code, String name, String... stores) {
		return ((Number) ok(api().create(asked(code, name, stores))).get("id")).longValue();
	}

	private void update(long id, String code, String name, String... stores) {
		ok(api().update(id, asked(code, name, stores)));
	}

	private void active(long id, boolean active) {
		HoSellerAPI.ActiveForm form = new HoSellerAPI.ActiveForm();
		form.active = active;
		ok(api().active(id, form));
	}

	private void validate() {
		assertEquals(Boolean.TRUE, ok(api().validate()).get("validated"));
	}

	private String card(long id) {
		return String.valueOf(ok(api().get(id)).get("cardNumber"));
	}

	private static Map<?, ?> ok(ResponseEntity<?> answer) {
		assertEquals(200, answer.getStatusCodeValue(), String.valueOf(answer.getBody()));
		return (Map<?, ?>) answer.getBody();
	}

	private static String refusal(ResponseEntity<?> answer) {
		return answer.getStatusCodeValue() + " " + ((Map<?, ?>) answer.getBody()).get("code");
	}

	private static String people(List<StoreSellersState.Person> people) {
		return people.stream().map(StoreSellersState.Person::getCode).collect(Collectors.joining(","));
	}

	@Test
	@DisplayName("Nothing changes in the stores before the validation; then all the stores, two stores, one store: each till has its own"
			+ " sellers and their cards; the next heartbeats ask nothing more")
	void allTwoOne() {
		StoreSide one = open("S1");
		StoreSide two = open("S2");
		StoreSide three = open("S3");
		long own = one.own("OLD", "Ancien");
		long amel = create("A1", "Amel");
		long bilel = create("B1", "Bilel", "S1", "S2");
		long chiheb = create("C1", "Chiheb", "S3");
		for (StoreSide store : opened) {
			store.beat();
			assertEquals(0, store.pulls, "nothing asked before the validation");
			assertEquals("NOT_VALIDATED", store.state());
		}
		assertEquals(Collections.singletonList("OLD"), one.tillCodes());
		assertEquals("HEAD_OFFICE_NOT_READY", String.valueOf(one.ownState().get("state")));
		StoreSellersState.Expected expected = one.shown().getExpected();
		assertEquals("A1,B1 | OLD | null", people(expected.getCreated()) + " | " + people(expected.getSwitchedOff()) + " | "
				+ expected.getRefusal(), "what the validation will do, shown before it");

		validate();
		assertEquals("WAITING", one.state());
		opened.forEach(StoreSide::beat);
		assertEquals(Arrays.asList("A1 Amel " + card(amel), "B1 Bilel " + card(bilel)), one.till());
		assertEquals(Arrays.asList("A1", "B1"), two.tillCodes());
		assertEquals(Arrays.asList("A1 Amel " + card(amel), "C1 Chiheb " + card(chiheb)), three.till());
		assertEquals(Arrays.asList("VND-900001", "VND-900002", "VND-900003"), Arrays.asList(card(amel), card(bilel), card(chiheb)));
		assertFalse(one.sellers().findById(own).get().getActive(), "absent from the list: inactive, never deleted");
		assertEquals("SELLERS_RECEIVED", one.events.get(one.events.size() - 1).getCode().name());
		for (StoreSide store : opened) {
			assertEquals("RECEIVED", store.state());
			assertNull(store.shown().getExpected());
			assertEquals("RECEIVED", String.valueOf(store.ownState().get("state")));
			int pulls = store.pulls;
			int events = store.events.size();
			store.told.clear();
			assertEquals(1, store.beat());
			store.copiesDown.run();
			assertEquals(pulls, store.pulls, "nothing new: nothing asked");
			assertEquals(events, store.events.size());
			assertNull(store.told.get(0).getSellers(), "nothing new: nothing told");
		}

		update(chiheb, "C1", "Chiheb", "S3", "S1"); // the others' lists are the same: they ask nothing
		int pulls = two.pulls;
		opened.forEach(StoreSide::beat);
		assertEquals(Arrays.asList("A1", "B1", "C1"), one.tillCodes());
		assertEquals(pulls, two.pulls);
		StoreSide later = open("S4"); // created after the list: the sellers of every store
		later.beat();
		assertEquals(Collections.singletonList("A1"), later.tillCodes());
	}

	@Test
	@DisplayName("Moved from one store to another with a ticket on hold: inactive at the first, his held and old tickets keep him and are"
			+ " paid, a seller mandatory; active at the second; back again, the same seller")
	void movedWithATicketOnHold() {
		StoreSide one = open("S1");
		StoreSide two = open("S2");
		long amel = create("A1", "Amel", "S1");
		create("B1", "Bilel");
		validate();
		one.beat();
		two.beat();
		one.mandatory(true);
		long atOne = one.seller("A1").getId();
		long held = one.ticket("T-HELD", TransactionStatus.PENDING, atOne);
		long paid = one.ticket("T-PAID", TransactionStatus.COMPLETED, atOne);

		update(amel, "A1", "Amel", "S2");
		one.beat();
		two.beat();
		assertEquals(Collections.singletonList("B1"), one.tillCodes());
		assertFalse(one.seller("A1").getActive());
		assertEquals(Arrays.asList("A1", "B1"), two.tillCodes());
		assertEquals(card(amel), two.seller("A1").getCardNumber(), "the same card in the other store");
		assertEquals("A1 Amel", one.sellerOfLine(held));
		assertEquals("A1 Amel", one.sellerOfLine(paid));
		assertDoesNotThrow(() -> one.pay(held));

		update(amel, "A1", "Amel", "S1", "S2");
		one.beat();
		assertEquals(Arrays.asList("A1", "B1"), one.tillCodes());
		assertEquals(atOne, one.seller("A1").getId().longValue(), "the same row, with its history");
	}

	@Test
	@DisplayName("Back to LOCAL with VND-900005 in its list: the store never makes a card in the headoffice's part; after its last"
			+ " number, VND-900000, it is refused, never a lower number that may have been given")
	void cardsOfAStoreBackToLocal() {
		StoreSide one = open("S1", false);
		SellerRepository sellers = one.sellers();
		for (String card : Arrays.asList("VND-000001", "VND-899998", "VND-900005")) {
			Seller seller = new Seller();
			seller.setCode("C" + card.substring(4));
			seller.setName(card);
			seller.setCardNumber(card);
			sellers.save(seller);
		}
		one.own("N1", "Nour");
		assertEquals("VND-899999", one.seller("N1").getCardNumber(), "after the store's own, not after VND-900005");
		long id = one.own("N2", "Nadia");
		assertEquals("VND-900000", one.seller("N2").getCardNumber());
		assertEquals("409 SELLER_NO_CARD_LEFT", refusal(one.page().newCard(id)));
		assertEquals("409 SELLER_NO_CARD_LEFT", refusal(one.page().create(form("N3", "Nizar"))));
		assertEquals("VND-900000", one.seller("N2").getCardNumber());
		assertFalse(sellers.findByCode("N3").isPresent());
	}

	@Test
	@DisplayName("The old card of a seller taken over is never given to somebody else, the store back to LOCAL")
	void oldCardAfterTakenOver() {
		StoreSide one = open("S1");
		one.own("A1", "Amel");
		assertEquals("VND-000001", one.seller("A1").getCardNumber(), "the plastic card Amel has");
		create("A1", "Amel");
		validate();
		one.beat();
		assertEquals("VND-900001", one.seller("A1").getCardNumber(), "taken over: the headoffice's card");
		one.restart(false); // back to LOCAL
		one.beat();
		long nour = one.own("N1", "Nour");
		assertEquals("VND-000002", one.sellers().findById(nour).get().getCardNumber(), "never VND-000001, Amel's old card");
	}

	@Test
	@DisplayName("The same with a new card for another seller, and when the taken over card was made before the numbers were remembered")
	void oldCardAfterNewCard() {
		StoreSide one = open("S1");
		one.own("A1", "Amel");
		one.context.getBean(JdbcTemplate.class).update("delete from number_counter"); // a database of before
		create("A1", "Amel");
		create("B1", "Bilel");
		validate();
		one.beat();
		one.restart(false);
		one.beat();
		ok(one.page().newCard(one.seller("B1").getId()));
		assertEquals("VND-000002", one.seller("B1").getCardNumber(), "never VND-000001, Amel's old card");
	}

	@Test
	@DisplayName("At the headoffice, a seller deleted before the validation, or given a new card: the old number is not given again")
	void headOfficeCardGivenOnce() {
		create("A1", "Amel");
		long bilel = create("B1", "Bilel");
		String printed = card(bilel);
		assertEquals("VND-900002", printed);
		office.getBean(JdbcTemplate.class).update("delete from ho_number_sequence"); // a database of before
		ok(api().delete(bilel));
		long chokri = create("C1", "Chokri");
		assertEquals("VND-900003", card(chokri), "never " + printed + ", maybe printed");
		ok(api().newCard(chokri));
		assertEquals("VND-900004", card(chokri));
		ok(api().delete(chokri));
		assertEquals("VND-900005", card(create("D1", "Dora")));
	}

	@Test
	@DisplayName("The same name: capitals, accents and extra spaces apart")
	void sameName() {
		for (String[] pair : new String[][] { { "Émilie  Lefèvre", " emilie LEFEVRE " }, { "Zoé\u00A0Ben Ali", "ZOE BEN ALI" },
				{ "François", "Franc\u0327ois" }, { "أمل", "امل" } }) {
			assertTrue(com.digithink.zsretail.core.seller.SellerListPlan.sameName(pair[0], pair[1]), pair[0]);
		}
		for (String[] pair : new String[][] { { "Emilie", "Emile" }, { "Ben Ali", "Benali" }, { "Amel", "" } }) {
			assertFalse(com.digithink.zsretail.core.seller.SellerListPlan.sameName(pair[0], pair[1]), pair[0]);
		}
		StoreSide one = open("S1");
		long emilie = one.own("E1", "Emilie Lefevre");
		create("E1", "Émilie Lefèvre");
		validate();
		one.beat();
		assertEquals(emilie, one.seller("E1").getId().longValue());
		assertEquals("Émilie Lefèvre true", one.seller("E1").getName() + " " + one.seller("E1").getActive());
	}

	@Test
	@DisplayName("The history of the headoffice: created, changed, switched off and on, new card, validated; nothing when nothing changed")
	void history() {
		store("S1");
		long amel = create("A1", "Amel");
		update(amel, "A1", "Amel B", "S1");
		update(amel, "A1", "Amel B", "S1");
		active(amel, false);
		active(amel, false);
		active(amel, true);
		ok(api().newCard(amel));
		ok(api().delete(create("Z1", "Zied")));
		validate();
		validate();
		Map<?, ?> page = ok(api().history(0, 50));
		List<String> lines = ((List<?>) page.get("rows")).stream().map(Map.class::cast).map(row -> row.get("action") + " "
				+ row.get("sellerCode") + " " + row.get("changedBy") + " " + row.get("changes")).collect(Collectors.toList());
		Collections.reverse(lines);
		assertEquals(Arrays.asList("CREATED A1 zen [{field=code, new=A1}, {field=name, new=Amel}, {field=cardNumber, new=VND-900001},"
				+ " {field=stores, new=ALL}]", "CHANGED A1 zen [{field=name, old=Amel, new=Amel B}, {field=stores, old=ALL, new=S1}]",
				"SWITCHED_OFF A1 zen []", "SWITCHED_ON A1 zen []",
				"CARD_REPLACED A1 zen [{field=cardNumber, old=VND-900001, new=VND-900002}]",
				"CREATED Z1 zen [{field=code, new=Z1}, {field=name, new=Zied}, {field=cardNumber, new=VND-900003}, {field=stores, new=ALL}]",
				"DELETED Z1 zen [{field=code, old=Z1}, {field=name, old=Zied}, {field=cardNumber, old=VND-900003}, {field=stores, old=ALL}]",
				"VALIDATED null zen []"), lines);

		// The filters, by the server: a part of the code or of the name in any case, the action; who appears in the history
		ChangeFilter filter = new ChangeFilter();
		filter.setText("a1");
		assertEquals(5L, ok(api().history(0, 2, filter)).get("total"));
		filter.setText("ZIED");
		filter.setAction("DELETED");
		Map<?, ?> kept = ok(api().history(0, 10, filter));
		assertEquals(1L, kept.get("total"));
		assertEquals("DELETED Z1", ((List<?>) kept.get("rows")).stream().map(Map.class::cast).map(row -> row.get("action") + " " + row.get("sellerCode"))
				.collect(Collectors.joining()));
		assertEquals(Arrays.asList("zen"), kept.get("people"));
	}

	@Test
	@DisplayName("Same code, same name (capitals and spaces apart): the same seller, his tickets kept, his card replaced. Same code,"
			+ " another name: not applied, the store's own stays, shown at the head office until it is settled there")
	void sameCode() {
		StoreSide one = open("S1");
		long amel = one.own("A1", "amel  ben ali");
		long sami = one.own("B1", "Sami");
		String samiCard = one.seller("B1").getCardNumber();
		assertEquals("VND-000001", one.seller("A1").getCardNumber());
		long line = one.ticket("T1", TransactionStatus.COMPLETED, amel);
		long here = create("A1", "Amel Ben Ali");
		long other = create("B1", "Bilel");
		one.beat();
		StoreSellersState before = one.shown();
		assertEquals("A1", people(before.getExpected().getTakenOver()));
		assertEquals("B1 Bilel Sami", conflict(before), "known before the validation");

		validate();
		one.beat();
		Seller taken = one.seller("A1");
		assertEquals(amel, taken.getId().longValue());
		assertEquals("Amel Ben Ali", taken.getName());
		assertEquals(card(here), taken.getCardNumber());
		assertFalse(one.sellers().findByCardNumber("VND-000001").isPresent(), "the old card is not read any more");
		assertEquals("A1 Amel Ben Ali", one.sellerOfLine(line));
		Seller kept = one.seller("B1");
		assertEquals("Sami " + samiCard + " true", kept.getName() + " " + kept.getCardNumber() + " " + kept.getActive());
		assertEquals(sami, kept.getId().longValue());
		assertEquals("RECEIVED", one.state(), "the others are applied");
		assertEquals("B1 Bilel Sami", conflict(one.shown()));
		assertEquals(1, ((List<?>) one.ownState().get("conflicts")).size());

		update(other, "B1", "Sami"); // it was him
		one.beat();
		assertEquals("Sami " + card(other), one.seller("B1").getName() + " " + one.seller("B1").getCardNumber());
		assertTrue(one.shown().getConflicts().isEmpty());

		update(here, "A1", "Amel Trabelsi"); // married: a name changed here is still the same person
		one.beat();
		assertEquals(amel, one.seller("A1").getId().longValue());
		assertEquals("A1 Amel Trabelsi", one.sellerOfLine(line));
	}

	@Test
	@DisplayName("Same code, another name, settled by another code: the store's own seller, absent from the list, becomes inactive")
	void anotherCodeInstead() {
		StoreSide one = open("S1");
		one.own("B1", "Sami");
		long bilel = create("B1", "Bilel");
		validate();
		one.beat();
		assertEquals(Collections.singletonList("B1"), one.tillCodes());
		active(bilel, false);
		create("B2", "Bilel");
		one.beat();
		assertEquals(Collections.singletonList("B2"), one.tillCodes());
		assertFalse(one.seller("B1").getActive());
		assertTrue(one.shown().getConflicts().isEmpty());
	}

	private static String conflict(StoreSellersState state) {
		assertEquals(1, state.getConflicts().size());
		StoreSellersState.Conflict one = state.getConflicts().get(0);
		return one.getCode() + " " + one.getName() + " " + one.getStoreName();
	}

	@Test
	@DisplayName("Mandatory seller: a list without anybody for the store is refused whole, its sellers sell on, the head office shows why;"
			+ " it is applied once somebody is added, or by itself once a seller is not mandatory any more")
	void mandatory() {
		StoreSide one = open("S1");
		StoreSide two = open("S2");
		one.own("OLD", "Ancien");
		one.mandatory(true);
		long amel = create("A1", "Amel", "S2");
		one.beat();
		assertEquals("NO_ACTIVE_SELLER", one.shown().getExpected().getRefusal(), "announced before the validation");
		validate();
		one.beat();
		two.beat();
		assertEquals(Collections.singletonList("OLD"), one.tillCodes());
		assertEquals("REFUSED NO_ACTIVE_SELLER true", one.state() + " " + one.shown().getReason() + " " + one.shown().getMandatory());
		assertEquals("REFUSED", String.valueOf(one.ownState().get("state")));
		assertEquals("RECEIVED", two.state());
		int pulls = one.pulls;
		one.beat();
		assertEquals(pulls, one.pulls, "refused: not asked at each heartbeat");
		one.restart(true);
		one.beat();
		List<NewEvent> refusals = one.events.stream().filter(event -> event.getCode().name().equals("SELLERS_REFUSED"))
				.collect(Collectors.toList());
		assertEquals(1, refusals.size(), "in the store's event log once, a restart included");
		assertTrue(refusals.get(0).getDetails().contains("aucun vendeur actif"), refusals.get(0).getDetails());

		update(amel, "A1", "Amel", "S1", "S2");
		one.beat();
		assertEquals(Collections.singletonList("A1"), one.tillCodes());
		assertEquals("RECEIVED", one.state());

		active(amel, false); // the last one
		one.beat();
		assertEquals(Collections.singletonList("A1"), one.tillCodes(), "the store keeps the seller it needs");
		assertEquals("REFUSED", one.state());
		one.mandatory(false);
		one.beat();
		assertEquals(Collections.emptyList(), one.tillCodes());
		assertEquals("RECEIVED", one.state());
	}

	@Test
	@DisplayName("Head office offline: the store keeps its last list and sells, a restart included; back: the present list, once")
	void offlineThenBack() {
		StoreSide one = open("S1");
		long amel = create("A1", "Amel");
		validate();
		one.beat();
		long held = one.ticket("T1", TransactionStatus.PENDING, one.seller("A1").getId());
		one.offline = true;
		create("B1", "Bilel"); // VND-900002
		String before = card(amel);
		ok(api().newCard(amel));
		one.heartbeat.run();
		one.restart(true);
		one.heartbeat.run();
		one.copiesDown.run();
		assertEquals(Collections.singletonList("A1 Amel " + before), one.till());
		assertDoesNotThrow(() -> one.pay(held));
		assertEquals("RECEIVED", String.valueOf(one.ownState().get("state")));
		assertEquals("409 SELLER_HEAD_OFFICE_DECIDES", refusal(one.page().create(form("X", "X"))), "read-only offline too");

		one.offline = false;
		one.beat();
		assertEquals(Arrays.asList("A1 Amel " + card(amel), "B1 Bilel VND-900002"), one.till());
		assertFalse(one.sellers().findByCardNumber(before).isPresent());
		assertEquals("RECEIVED", one.state());
	}

	@Test
	@DisplayName("The store only consults: every change is refused in the API, nothing written. Back to LOCAL: it keeps the list, edits it,"
			+ " makes its own cards; HEAD_OFFICE again: the list comes back")
	void readOnlyThenLocalThenBack() {
		StoreSide one = open("S1");
		long amel = create("A1", "Amel");
		create("B1", "Bilel");
		validate();
		one.beat();
		long id = one.seller("A1").getId();
		SellerAPI.ActiveForm off = new SellerAPI.ActiveForm();
		off.active = false;
		for (ResponseEntity<?> answer : Arrays.asList(one.page().create(form("N1", "Nour")), one.page().update(id, form("A1", "X")),
				one.page().active(id, off), one.page().newCard(id), one.page().delete(id))) {
			assertEquals("409 SELLER_HEAD_OFFICE_DECIDES", refusal(answer));
		}
		assertEquals(200, one.page().list().getStatusCodeValue());
		assertEquals(Arrays.asList("A1", "B1"), one.tillCodes());

		one.restart(false);
		one.beat();
		assertEquals("NOT_FOLLOWING", one.state());
		assertNull(one.shown().getToldAt(), "what it told while it followed is forgotten");
		assertEquals(Arrays.asList("A1", "B1"), one.tillCodes());
		ok(one.page().update(id, form("A1", "Amel (caisse)")));
		assertEquals("VND-000001", one.seller(sellerCode(one.own("N1", "Nour"), one)).getCardNumber(), "its own part of the range");
		ok(one.page().active(one.seller("B1").getId(), off));
		update(amel, "A1", "Amel Z");
		one.beat();
		assertEquals("Amel (caisse)", one.seller("A1").getName(), "nothing arrives any more");

		one.restart(true);
		one.beat();
		assertEquals(Arrays.asList("A1", "B1"), one.tillCodes(), "B1 active again, N1 absent from the list");
		assertEquals("A1 Amel Z Amel (caisse)", conflict(one.shown()), "given another name here: somebody else, until it is settled");
	}

	private static String sellerCode(long id, StoreSide store) {
		return store.sellers().findById(id).get().getCode();
	}

	@Test
	@DisplayName("A store without the new line: nothing told, nothing asked, its page works as before, its cards too; the head office"
			+ " only says that it does not follow")
	void withoutTheLine() {
		StoreSide one = open("S1", false);
		create("A1", "Amel");
		validate();
		assertEquals(1, one.beat());
		one.copiesDown.run();
		assertEquals(0, one.pulls);
		assertNull(one.told.get(0).getSellers());
		assertEquals("LOCAL", one.told.get(0).getOwnership().get("SELLERS"));
		assertNull(one.answers.get(0).getSellers());
		long id = one.own("L1", "Lina");
		assertEquals("VND-000001", one.seller("L1").getCardNumber());
		ok(one.page().update(id, form("L1", "Lina B")));
		ok(one.page().newCard(id));
		assertEquals(Collections.singletonList("L1 Lina B VND-000002"), one.till());
		ok(one.page().delete(id));
		assertEquals("NOT_FOLLOWING", one.state());
	}

	@Test
	@DisplayName("A head office without seller.enabled=true, or older than 3.12.0: the store keeps its sellers and sells with them")
	void headOfficeWithoutTheSellers() {
		StoreSide one = open("S1", false);
		one.own("L1", "Lina");
		one.restart(true);
		create("A1", "Amel");
		validate();
		kind = Office.OLDER;
		one.beat();
		assertEquals("HEAD_OFFICE_NOT_READY", String.valueOf(one.ownState().get("state")));
		kind = Office.OFF;
		one.beat();
		assertEquals("HEAD_OFFICE_OFF", String.valueOf(one.ownState().get("state")));
		assertEquals(Collections.singletonList("L1"), one.tillCodes());
		assertEquals(0, one.pulls);
		kind = Office.ON;
		one.beat();
		assertEquals(Collections.singletonList("A1"), one.tillCodes());
	}

	@Test
	@DisplayName("The store's database fails while the list is written: nothing half written, shown at the head office, tried again")
	void technicalError() {
		StoreSide one = open("S1");
		one.own("L1", "Lina");
		one.beat();
		create("A1", "Amel");
		validate();
		one.broken = true;
		one.beat();
		assertEquals(Collections.singletonList("L1"), one.tillCodes());
		assertEquals("ERROR TECHNICAL_ERROR", one.state() + " " + one.shown().getReason());
		assertNotNull(one.shown().getDetails().get("kind"));
		one.broken = false;
		one.beat();
		assertEquals(Collections.singletonList("A1"), one.tillCodes());
		assertEquals("RECEIVED", one.state());
	}

	/** The codes the page shows "En attente" at this store: "WAITING A1,B1"; "RECEIVED null" once it has its list. */
	private static String waiting(StoreSide store) {
		StoreSellersState shown = store.shown();
		return shown.getState() + " " + (shown.getWaiting() == null ? null : String.join(",", shown.getWaiting()));
	}

	@Test
	@DisplayName("3.13.0, while a store waits for its list: only the sellers it does not have as they are now are waiting: new, another"
			+ " name, another card, switched off or on, taken away or given back")
	void whichSellersWait() {
		StoreSide one = open("S1");
		StoreSide two = open("S2");
		one.own("L1", "Lina");
		long amel = create("A1", "Amel");
		long bilel = create("B1", "Bilel");
		long chiheb = create("C1", "Chiheb", "S1");
		opened.forEach(StoreSide::beat);
		assertEquals("NOT_VALIDATED null", waiting(one));
		validate();
		assertEquals("WAITING A1,B1,C1,L1", waiting(one), "it has its own seller only, and still sells with him");
		opened.forEach(StoreSide::beat);
		assertEquals("RECEIVED null", waiting(one));

		create("D1", "Dora");
		assertEquals("WAITING D1", waiting(one), "a new one, the others are there");
		update(amel, "A1", "Amel Trabelsi");
		ok(api().newCard(bilel));
		assertEquals("WAITING A1,B1,D1", waiting(one));
		assertEquals("WAITING A1,B1,D1", waiting(two));
		one.beat();
		assertEquals("RECEIVED null", waiting(one));
		assertEquals("WAITING A1,B1,D1", waiting(two), "each store its own");

		active(amel, false);
		update(chiheb, "C1", "Chiheb", "S2");
		assertEquals("WAITING A1,C1", waiting(one), "switched off, and taken away: until the store did it");
		one.beat();
		active(amel, true);
		update(chiheb, "C1", "Chiheb", "S1", "S2");
		assertEquals("WAITING A1,C1", waiting(one), "back again");
		one.beat();
		assertEquals("RECEIVED null", waiting(one));
	}

	@Test
	@DisplayName("3.13.0, a card replaced waits until the store has it: the store restarted, telling again, or refusing the list between;"
			+ " changed back to nothing else, a store that has everything again waits for nobody")
	void aCardWaits() {
		StoreSide one = open("S1");
		create("A1", "Amel");
		long bilel = create("B1", "Bilel");
		validate();
		one.beat();
		ok(api().newCard(bilel));
		one.offline = true;
		one.restart(true); // the evening: the store did not take it; the morning: it starts and tells its sellers again
		one.mandatory(true);
		one.offline = false;
		one.broken = true;
		one.beat();
		assertEquals("ERROR null", waiting(one));
		create("C1", "Chiheb");
		assertEquals("WAITING B1,C1", waiting(one), "told after the card was replaced, still without it");
		one.broken = false;
		one.beat();
		assertEquals("RECEIVED null", waiting(one));
		create("D1", "Dora");
		assertEquals("WAITING D1", waiting(one), "the new card is there now");
	}

	@Test
	@DisplayName("3.13.0, a store that told its sellers to a 3.12.0 headoffice: its cards are known at its next heartbeat, without telling"
			+ " again; until then all of them wait; another name in the store is not waiting")
	void cardsOfAnOlderReport() {
		StoreSide one = open("S1");
		one.own("X1", "Xavier");
		create("A1", "Amel");
		create("X1", "Xena");
		validate();
		one.beat();
		JdbcTemplate jdbc = office.getBean(JdbcTemplate.class);
		assertEquals(1, jdbc.update("update ho_seller_report set report = regexp_replace(report, ',\"cards\":\\{[^}]*\\}', '')"));
		assertFalse(jdbc.queryForObject("select report from ho_seller_report", String.class).contains("cards"));
		one.told.clear();
		one.beat();
		assertNull(one.told.get(0).getSellers());
		create("B1", "Bilel");
		assertEquals("WAITING B1", waiting(one));
		assertEquals(1, one.shown().getConflicts().size());
		jdbc.update("update ho_seller_report set report = regexp_replace(report, ',\"cards\":\\{[^}]*\\}', '')");
		assertEquals("WAITING A1,B1", waiting(one));
	}

	@Test
	@DisplayName("A list this version of the store cannot read (a newer head office): refused whole, nothing written")
	void unreadable() {
		StoreSide one = open("S1");
		one.own("L1", "Lina");
		SellerListDTO list = SellerListDTO.of(Arrays.asList(new SellerListDTO.Seller("k1", "A1", "Amel", "VND-900001"),
				new SellerListDTO.Seller("k2", "A1", "Amel", "VND-900002")));
		com.digithink.zsretail.store.holink.dto.DownApplyResult result = one.handler.apply(
				Collections.singletonList(new ObjectMapper().valueToTree(list)), Collections.emptyList());
		assertEquals(1, result.getErrors());
		assertEquals("REFUSED UNREADABLE", one.ownState().get("state") + " " + one.ownState().get("reason"));
		assertEquals(Collections.singletonList("L1"), one.tillCodes());
	}

	@Test
	@DisplayName("Older store, store never connected: said at the head office")
	void otherStores() {
		create("A1", "Amel");
		validate();
		store("NEW");
		StoreSide old = open("OLD", false);
		old.version = "3.11.0";
		old.restart(false);
		old.beat();
		assertEquals("TOO_OLD", old.state());
		assertEquals(Arrays.asList("NEW UNKNOWN", "OLD TOO_OLD"), ((List<?>) api().stores().getBody()).stream()
				.map(StoreSellersState.class::cast).map(one -> one.getCode() + " " + one.getState()).collect(Collectors.toList()));
	}

	@Test
	@DisplayName("The head office's page: its rules, each refusal with its code; what is locked once the list was validated")
	void theRules() {
		store("S1");
		assertEquals("409 SELLER_LIST_EMPTY", refusal(api().validate()));
		long amel = create(" a1 ", " Amel ");
		assertEquals("A1 Amel true true []", view(amel));
		assertEquals("409 SELLER_CODE_TAKEN", refusal(api().create(asked("A1", "Other"))));
		assertEquals("400 SELLER_CODE_REQUIRED", refusal(api().create(null)));
		assertEquals("400 SELLER_CODE_INVALID", refusal(api().create(asked("A 1", "X"))));
		assertEquals("400 SELLER_NAME_REQUIRED", refusal(api().create(asked("B1", " "))));
		HoSellers.Form form = asked("B1", "Bilel");
		form.allStores = false;
		assertEquals("400 SELLER_STORES", refusal(api().create(form)), "neither every store nor one");
		form.storeIds = Collections.singletonList(999L);
		assertEquals("400 SELLER_STORES", refusal(api().create(form)));
		assertEquals("404 SELLER_NOT_FOUND", refusal(api().get(999)));

		update(amel, "A2", "Amel", "S1"); // before the validation the code is still free
		assertEquals("A2 Amel true false [" + store("S1").getId() + "]", view(amel));
		HoSellers.Form nameOnly = new HoSellers.Form();
		nameOnly.code = "A2";
		nameOnly.name = "Amel B";
		ok(api().update(amel, nameOnly));
		assertEquals("A2 Amel B true false [" + store("S1").getId() + "]", view(amel), "no store named: unchanged");
		long gone = create("Z1", "Zied", "S1");
		ok(api().delete(gone));
		assertEquals("404 SELLER_NOT_FOUND", refusal(api().get(gone)));

		validate();
		validate(); // once
		assertEquals("409 SELLER_CODE_LOCKED", refusal(api().update(amel, asked("A3", "Amel"))));
		assertEquals("409 SELLER_DELETE_LOCKED", refusal(api().delete(amel)));
		assertEquals("A2 Amel B true false [" + store("S1").getId() + "]", view(amel), "nothing written");
	}

	private String view(long id) {
		Map<?, ?> one = ok(api().get(id));
		return one.get("code") + " " + one.get("name") + " " + one.get("active") + " " + one.get("allStores") + " " + one.get("storeIds");
	}

	@Test
	@DisplayName("The rights: reading and writing are apart; the Stores page's right reads the state of the stores only")
	void rights() {
		long amel = create("A1", "Amel");
		when(users.currentUserHasPermission(anyString())).thenReturn(false);
		for (ResponseEntity<?> answer : Arrays.asList(api().list(), api().get(amel), api().state(), api().stores(), api().history(0, 50),
				api().create(asked("B1", "B")), api().update(amel, asked("A1", "B")), api().active(amel, null), api().newCard(amel),
				api().delete(amel), api().validate())) {
			assertEquals("403 SELLER_FORBIDDEN", refusal(answer));
		}
		when(users.currentUserHasPermission("read:admin-headoffice-stores")).thenReturn(true);
		assertEquals(200, api().stores().getStatusCodeValue());
		assertEquals(403, api().list().getStatusCodeValue());
		when(users.currentUserHasPermission(SellerSettings.HEAD_OFFICE_READ)).thenReturn(true);
		assertEquals(200, api().list().getStatusCodeValue());
		assertEquals("403 SELLER_FORBIDDEN", refusal(api().newCard(amel)));
		when(users.currentUserHasPermission(SellerSettings.HEAD_OFFICE_WRITE)).thenReturn(true);
		assertEquals(200, api().newCard(amel).getStatusCodeValue());
	}

	@Test
	@DisplayName("Two sellers exchange their cards' numbers, and a store's own seller holds a card of the list: never two with the same")
	void cards() {
		StoreSide one = open("S1");
		SellerRepository sellers = one.sellers();
		Seller own = new Seller(); // a card of the head office's part, from a database copied from another store
		own.setCode("B1");
		own.setName("Sami");
		own.setCardNumber("VND-900001");
		sellers.save(own);
		long amel = create("A1", "Amel");
		create("B1", "Bilel");
		assertEquals("VND-900001", card(amel));
		validate();
		one.beat();
		assertEquals("RECEIVED", one.state());
		assertEquals("VND-900001", one.seller("A1").getCardNumber());
		assertEquals("VND-000001", one.seller("B1").getCardNumber(), "another card for the store's own seller, kept");
	}
}
