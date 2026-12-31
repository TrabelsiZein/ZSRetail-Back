package com.digithink.zsretail.store.holink.client;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.LocalDate;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ConventionUsageAnswerDTO;
import com.digithink.zsretail.core.link.dto.VoucherSnapshotDTO;
import com.digithink.zsretail.core.link.dto.ForeignVoucherDTO;
import com.digithink.zsretail.core.link.dto.VoucherUseRequestDTO;
import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.core.link.dto.DeliveryConfirmationDTO;
import com.digithink.zsretail.core.link.dto.ForeignTicketDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberAnswerDTO;
import com.digithink.zsretail.core.link.dto.CommunicationEventAnswerDTO;
import com.digithink.zsretail.core.link.dto.CommunicationEventCopyDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberEditDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMovementCopyDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyPhoneCheckDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyPointsAdjustDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyAnswerDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyResultDTO;
import com.digithink.zsretail.core.link.dto.StockReportDTO;
import com.digithink.zsretail.core.link.dto.StoreOrderDTO;
import com.digithink.zsretail.core.link.dto.VariantStockDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.SalesUpstream;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.store.holink.dto.CommunicationPushAnswer;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.dto.LoyaltyMemberPushAnswer;
import com.digithink.zsretail.store.holink.dto.PullAnswer;
import com.digithink.zsretail.store.holink.dto.SalesPushAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.enumeration.SalesCopyType;
import com.digithink.zsretail.store.holink.model.DownCursor;
import com.digithink.zsretail.store.holink.service.ItemDiscountDownHandler;
import com.digithink.zsretail.store.holink.service.PaymentMethodsDownHandler;
import com.digithink.zsretail.store.holink.service.SellersDownHandler;
import com.digithink.zsretail.store.holink.service.CompanyInfoDownHandler;
import com.digithink.zsretail.store.holink.service.UsersDownHandler;
import com.digithink.zsretail.store.holink.service.StoreJobsDownHandler;
import com.digithink.zsretail.store.holink.service.StoreSettingsDownHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * Store side of the head office link (task 1.4): calls the head office on /ho/** with the store code
 * (DEFAULT_LOCATION, read at each call) and the API key. Never throws: every outcome is a
 * {@link HeadOfficeCallResult}. Called only by the ho-link thread (heartbeat, the sales push of task 2.4 and the pull
 * of copies down of step 3). The key
 * is never logged.
 * See docs/modules/head-office.md, "Head office link".
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
public class HeadOfficeClient {

	static final String STORE_CODE_HEADER = "X-Store-Code";
	static final String STORE_KEY_HEADER = "X-Store-Key";
	static final String HEARTBEAT_PATH = "/ho/heartbeat";
	static final String SALES_PATH = "/ho/sales";
	static final String DOWN_PATH = "/ho/down";
	static final String STORE_CODE_SETTING = "DEFAULT_LOCATION";
	static final String LOYALTY_SETTING = "LOYALTY_ENABLED";

	static final int CONNECT_TIMEOUT_MS = 5_000;
	static final int READ_TIMEOUT_MS = 10_000;
	/** 3.1.0: the pull of copies down's own read timeout, in seconds, while headoffice.copies-down.read-timeout-seconds is not set. */
	public static final int DOWN_READ_TIMEOUT_SECONDS = 60;
	static final String DOWN_READ_TIMEOUT_KEY = "headoffice.copies-down.read-timeout-seconds";
	static final int LIVE_CONNECT_TIMEOUT_MS = 2_000;
	static final int LIVE_READ_TIMEOUT_MS = 3_000;
	static final String LOYALTY_PATH = "/ho/loyalty";
	/** 3.3.0, communication step 6: the events of a store whose loyalty is the head office's. */
	static final String COMMUNICATION_PATH = "/ho/communication/events";
	static final String SUPPLY_PATH = "/ho/supply";
	/** 3.1.1: the orders to the head office; their two calls wait for NAV at the head office: connect 2 s, read 15 s. */
	static final String ORDERS_PATH = "/ho/orders";
	static final int ORDER_READ_TIMEOUT_MS = 15_000;
	/** 3.6.0, conventions N1/N2: a card's use in the other stores; connect 1 s, read 2 s. */
	static final String CONVENTION_USAGE_PATH = "/ho/conventions/usage";
	/** 3.7.0, exchange 2c: call 1, a ticket of the network by its number (GET /ho/tickets/{number}). */
	static final String FOREIGN_TICKETS_PATH = "/ho/tickets";
	/** 3.7.0, exchange 2c: call 2, a return of another store's ticket checked and saved (POST /ho/returns/live). */
	static final String FOREIGN_RETURNS_PATH = "/ho/returns/live";
	/** 3.7.0, exchange 3c: the head office's voucher registry (the snapshot of the open vouchers). */
	static final String VOUCHER_SNAPSHOT_PATH = "/ho/vouchers/snapshot";
	/** 3.7.0, exchange 3d + 3e: a voucher by its number (GET), its hold and its release (POST {number}/hold, /release). */
	static final String VOUCHERS_PATH = "/ho/vouchers";
	public static final int CONVENTION_CONNECT_TIMEOUT_MS = 1_000;
	public static final int CONVENTION_READ_TIMEOUT_MS = 2_000;

	static final String KEY_REFUSED = "store code or key refused by the head office";
	static final String NO_LICENSE = "the head office has no valid license";
	static final String NO_STORE_CODE = "DEFAULT_LOCATION is empty in the general setup: no call to the head office";

	/** Writes the request bodies: java.time as ISO strings (e.g. 2026-10-03T10:15:30), like the head office expects. */
	private static final ObjectMapper WIRE_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

	private final RestTemplate restTemplate;

	/** Step 4: the live questions (enrol phone check, member edit), on a request thread: short timeouts. */
	private final RestTemplate liveTemplate;

	/** 3.1.0: the pull of copies down (pages of up to 1,000 records): its own read timeout, the connect timeout as above. */
	private final RestTemplate downTemplate;
	private final int downReadTimeoutSeconds;

	/** 3.1.1: the orders' live calls (variant stock, send), on a request thread: the head office asks NAV meanwhile. */
	private final RestTemplate orderTemplate;

	/** 3.6.0, conventions N2: the card window's question on the network's counts, which a cashier waits for: 1 s, 2 s. */
	private final RestTemplate conventionTemplate;

	private final GeneralSetupService generalSetupService;
	private final String baseUrl;
	private final String apiKey;
	private final String appVersion;

	/** Task 3.6: what this store owns, sent with each heartbeat; null sends the version only. */
	private final ApplicationModeService ownership;

	@Autowired
	public HeadOfficeClient(GeneralSetupService generalSetupService, ApplicationModeService applicationModeService,
			@Value("${headoffice.url}") String url, @Value("${headoffice.api-key:}") String apiKey,
			@Value("${app.version:unknown}") String appVersion,
			@Value("${" + DOWN_READ_TIMEOUT_KEY + ":" + DOWN_READ_TIMEOUT_SECONDS + "}") int downReadTimeoutSeconds) {
		this(newRestTemplate(), newLiveRestTemplate(), newDownRestTemplate(downReadTimeoutSeconds),
				positive(downReadTimeoutSeconds), newOrderRestTemplate(), newConventionRestTemplate(), generalSetupService,
				url, apiKey, appVersion, applicationModeService);
	}

	/** With a given RestTemplate: used by the tests (MockRestServiceServer). The heartbeat sends the version only. */
	public HeadOfficeClient(RestTemplate restTemplate, GeneralSetupService generalSetupService, String url,
			String apiKey, String appVersion) {
		this(restTemplate, generalSetupService, url, apiKey, appVersion, null);
	}

	/**
	 * With a given RestTemplate and the store's ownership: used by the tests. The live questions, the pull and the orders
	 * use it too.
	 */
	public HeadOfficeClient(RestTemplate restTemplate, GeneralSetupService generalSetupService, String url,
			String apiKey, String appVersion, ApplicationModeService ownership) {
		this(restTemplate, restTemplate, restTemplate, DOWN_READ_TIMEOUT_SECONDS, restTemplate, restTemplate,
				generalSetupService, url, apiKey, appVersion, ownership);
	}

	private HeadOfficeClient(RestTemplate restTemplate, RestTemplate liveTemplate, RestTemplate downTemplate,
			int downReadTimeoutSeconds, RestTemplate orderTemplate, RestTemplate conventionTemplate,
			GeneralSetupService generalSetupService, String url, String apiKey, String appVersion,
			ApplicationModeService ownership) {
		this.conventionTemplate = conventionTemplate;
		this.ownership = ownership;
		this.restTemplate = restTemplate;
		this.liveTemplate = liveTemplate;
		this.downTemplate = downTemplate;
		this.downReadTimeoutSeconds = downReadTimeoutSeconds;
		this.orderTemplate = orderTemplate;
		this.generalSetupService = generalSetupService;
		this.baseUrl = withoutTrailingSlash(url.trim());
		this.apiKey = apiKey == null ? "" : apiKey.trim();
		this.appVersion = appVersion;
	}

	/** Own instance, not the shared RestTemplate bean: connect 5 s, read 10 s. */
	static RestTemplate newRestTemplate() {
		return newRestTemplate(CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
	}

	/** Step 4: the live questions, which a user's request waits for: connect 2 s, read 3 s. */
	static RestTemplate newLiveRestTemplate() {
		return newRestTemplate(LIVE_CONNECT_TIMEOUT_MS, LIVE_READ_TIMEOUT_MS);
	}

	/** 3.1.0: the pull of copies down: connect 5 s, read the given seconds (0 or less: the default 60 s). */
	static RestTemplate newDownRestTemplate(int readTimeoutSeconds) {
		return newRestTemplate(CONNECT_TIMEOUT_MS, positive(readTimeoutSeconds) * 1000);
	}

	/** 3.1.1: the orders' live calls: connect 2 s, read 15 s (the head office answers after asking NAV). */
	static RestTemplate newOrderRestTemplate() {
		return newRestTemplate(LIVE_CONNECT_TIMEOUT_MS, ORDER_READ_TIMEOUT_MS);
	}

	/** 3.6.0, conventions N2: the card window's question: connect 1 s, read 2 s (a cashier waits for it). */
	static RestTemplate newConventionRestTemplate() {
		return newRestTemplate(CONVENTION_CONNECT_TIMEOUT_MS, CONVENTION_READ_TIMEOUT_MS);
	}

	private static int positive(int seconds) {
		return seconds > 0 ? seconds : DOWN_READ_TIMEOUT_SECONDS;
	}

	/** 3.1.0: the read timeout of the pull of copies down, in seconds. */
	public int getDownReadTimeoutSeconds() {
		return downReadTimeoutSeconds;
	}

	private static RestTemplate newRestTemplate(int connectMs, int readMs) {
		HttpComponentsClientHttpRequestFactory factory = new HttpComponentsClientHttpRequestFactory();
		factory.setConnectTimeout(connectMs);
		factory.setConnectionRequestTimeout(connectMs);
		factory.setReadTimeout(readMs);
		return new RestTemplate(factory);
	}

	/** headoffice.url without its trailing slashes, e.g. http://localhost:888/zsretail/api. */
	public String getBaseUrl() {
		return baseUrl;
	}

	/** The store code sent to the head office: DEFAULT_LOCATION, trimmed; null when empty. Read at each call. */
	public String readStoreCode() {
		String storeCode = generalSetupService.findValueByCode(STORE_CODE_SETTING);
		return storeCode == null || storeCode.trim().isEmpty() ? null : storeCode.trim();
	}

	/**
	 * POST /ho/heartbeat with the application version and (task 3.6) the owner of each domain and the sales upstreams,
	 * as GET /config gives them. 3.1.1: a 409 with an {"error"} text is REFUSED with that text (a head office that
	 * supplies no store refuses a store whose goods come from it), so the Communications log shows why.
	 */
	public HeadOfficeCallResult heartbeat() {
		Answer<HeadOfficeHeartbeatAnswerDTO> answer = post(HEARTBEAT_PATH, heartbeatBody(),
				HeadOfficeHeartbeatAnswerDTO.class);
		if (answer.conflict != null) {
			return HeadOfficeCallResult.failure(HeadOfficeLinkState.REFUSED, answer.conflict);
		}
		return answer.failure != null ? answer.failure
				: HeadOfficeCallResult.online(answer.body.getServerTime(), answer.body.getCanEditMembers(),
						answer.body.getCanAdjustPoints(), answer.body.getRedeemRequiresOnline(),
						answer.body.getEnrolRequiresOnline())
						.withCatalogueRights(answer.body.getMayChangePrices(), answer.body.getCanPurchase())
						.withTicketTemplatesManaged(answer.body.getTicketTemplatesManaged()) // 3.5.0, step 5
						.withConventionRequiresOnline(answer.body.getConventionRequiresOnline()) // 3.6.0, S1
						.withForeignReturns(answer.body.getForeignReturns()) // 3.7.0, exchange 2a
						.withForeignVouchers(answer.body.getForeignVouchers()) // 3.7.0, exchange 3a
						.withVoucherUsesVersion(answer.body.getVoucherUsesVersion()) // 3.7.0, exchange 3f
						.withItemDiscountsVersion(answer.body.getItemDiscountsVersion()) // 3.12.0
						.withPaymentMethodsVersion(answer.body.getPaymentMethodsVersion()) // 3.12.0
						.withPaymentMethodsOff(answer.body.getPaymentMethodsOff())
						.withStoreSettings(answer.body.getStoreSettings()) // 3.12.0
						.withSellers(answer.body.getSellers()) // 3.12.0
						.withCompanyInfo(answer.body.getCompanyInfo()) // 3.13.0
						.withUsers(answer.body.getUsers()) // 3.13.0
						.withStoreJobs(answer.body.getStoreJobs()); // 3.14.0
	}

	/** 3.13.0: the company information the head office sends, on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<CompanyInfoDownHandler> companyInfo;

	/** 3.14.0: the ERP jobs of the store, seen and changed from the head office, on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<StoreJobsDownHandler> storeJobs;

	/** 3.12.0: the head office's sellers; no bean on a store that decides its own. */
	@Autowired(required = false)
	private ObjectProvider<SellersDownHandler> sellers;

	/** 3.13.0: the head office's users and roles; no bean on a store that decides its own. */
	@Autowired(required = false)
	private ObjectProvider<UsersDownHandler> users;

	/** 3.12.0: the settings the head office sends, on every linked store. */
	@Autowired(required = false)
	private ObjectProvider<StoreSettingsDownHandler> storeSettings;

	/** 3.12.0: where the store is with the head office's payment methods; no bean on a store that decides itself. */
	@Autowired(required = false)
	private ObjectProvider<PaymentMethodsDownHandler> paymentMethods;

	/** 3.12.0: the discounts per item received; no bean on a store whose promotions are its own. */
	@Autowired(required = false)
	private ObjectProvider<ItemDiscountDownHandler> itemDiscounts;

	HeadOfficeHeartbeatDTO heartbeatBody() {
		HeadOfficeHeartbeatDTO body = new HeadOfficeHeartbeatDTO(appVersion);
		if (ownership != null) {
			Map<String, String> owners = new LinkedHashMap<>();
			for (DataDomain domain : DataDomain.ownershipDomains()) {
				owners.put(domain.name(), ownership.ownerOf(domain).name());
			}
			List<String> upstreams = new ArrayList<>();
			for (SalesUpstream upstream : ownership.salesUpstreams()) {
				upstreams.add(upstream.name());
			}
			body.setOwnership(owners);
			body.setSalesUpstreams(upstreams);
			body.setLoyaltyEnabled(loyaltyEnabled());
			PaymentMethodsDownHandler payments = paymentMethods == null ? null : paymentMethods.getIfAvailable();
			if (payments != null) {
				body.setPaymentMethods(payments.report());
			}
			ItemDiscountDownHandler discounts = itemDiscounts == null ? null : itemDiscounts.getIfAvailable();
			if (discounts != null) {
				body.setItemDiscountsVersion(discounts.received());
			}
			StoreSettingsDownHandler settings = storeSettings == null ? null : storeSettings.getIfAvailable();
			if (settings != null) {
				body.setStoreSettings(settings.report()); // null when the head office has them
			}
			CompanyInfoDownHandler company = companyInfo == null ? null : companyInfo.getIfAvailable();
			if (company != null) {
				body.setCompanyInfo(company.report()); // the same
			}
			SellersDownHandler followed = sellers == null ? null : sellers.getIfAvailable();
			if (followed != null) {
				body.setSellers(followed.report()); // the same
			}
			UsersDownHandler staff = users == null ? null : users.getIfAvailable();
			if (staff != null) {
				body.setUsers(staff.report()); // the same
			}
			StoreJobsDownHandler jobs = storeJobs == null ? null : storeJobs.getIfAvailable();
			if (jobs != null) {
				body.setStoreJobs(jobs.heartbeat()); // null when the head office does not ask for them
			}
			MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
			body.setMemory(new HeadOfficeHeartbeatDTO.Memory(heap.getUsed() >> 20, heap.getMax() < 0 ? null : heap.getMax() >> 20));
		}
		return body;
	}

	/**
	 * 3.10.0: the store's loyalty switch, read as LoyaltyService.isLoyaltyEnabled does (no setting: off); null when it
	 * cannot be read: the heartbeat leaves without it and the head office keeps the last value.
	 */
	private Boolean loyaltyEnabled() {
		try {
			return "true".equalsIgnoreCase(generalSetupService.findValueByCode(LOYALTY_SETTING));
		} catch (RuntimeException e) {
			return null;
		}
	}

	/**
	 * Task 2.4: POST one batch of copies of one type to /ho/sales/tickets, /returns or /sessions. Delivered (state
	 * ONLINE) with one result per document; otherwise the state and message of the heartbeat table, and no result.
	 */
	public SalesPushAnswer push(SalesCopyType type, List<?> copies) {
		Answer<SalesCopyAnswerDTO> answer = post(salesPath(type), copies, SalesCopyAnswerDTO.class);
		if (answer.failure != null) {
			return SalesPushAnswer.failed(answer.failure);
		}
		if (answer.body.getResults() == null) {
			return SalesPushAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"unreadable answer from the head office (no results)"));
		}
		return SalesPushAnswer.delivered(answer.body.getResults());
	}

	static String salesPath(SalesCopyType type) {
		switch (type) {
			case TICKET:
				return SALES_PATH + "/tickets";
			case RETURN:
				return SALES_PATH + "/returns";
			default:
				return SALES_PATH + "/sessions";
		}
	}

	/**
	 * Step 3: GET one page of copies down of a domain, /ho/down/&lt;domain&gt;?limit=&amp;cursor= with the cursor of the last
	 * answer, sent back unchanged (empty for the first pull). Delivered with the page; otherwise the state and message of
	 * the heartbeat table, and no page. A page of another domain or without a cursor is unreadable.
	 */
	public PullAnswer pull(DataDomain domain, String cursor, int limit) {
		URI uri;
		try {
			// The cursor is encoded strictly (+, = and & too): the head office reads back exactly what it sent
			uri = UriComponentsBuilder.fromHttpUrl(baseUrl + DOWN_PATH + "/" + domain.name().toLowerCase(Locale.ROOT))
					.queryParam("limit", limit).queryParam("cursor", "{cursor}").encode()
					.buildAndExpand(cursor == null ? "" : cursor).toUri();
		} catch (RuntimeException e) {
			return PullAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
		Answer<CopiesDownAnswerDTO> answer = call(HttpMethod.GET, null, uri, null, CopiesDownAnswerDTO.class,
				downTemplate, downReadTimeoutSeconds);
		if (answer.failure != null) {
			return PullAnswer.failed(answer.failure);
		}
		CopiesDownAnswerDTO page = answer.body;
		if (page.getCursor() == null || page.getCursor().trim().isEmpty()
				|| page.getCursor().length() > DownCursor.CURSOR_LENGTH || !domain.name().equals(page.getDomain())) {
			return PullAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"unreadable answer from the head office (no cursor, or another domain)"));
		}
		if (page.getRecords() == null) {
			page.setRecords(new ArrayList<>());
		}
		if (page.getRemoved() == null) {
			page.setRemoved(new ArrayList<>());
		}
		return PullAnswer.delivered(page);
	}

	// ─── Shared loyalty (step 4) ─────────────────────────────────

	/** Step 4: POST one batch of members enrolled at this store to /ho/loyalty/members; one result per member. */
	public LoyaltyMemberPushAnswer pushLoyaltyMembers(List<LoyaltyMemberCopyDTO> copies) {
		Answer<LoyaltyMemberAnswerDTO> answer = post(LOYALTY_PATH + "/members", copies, LoyaltyMemberAnswerDTO.class);
		if (answer.failure != null) {
			return LoyaltyMemberPushAnswer.failed(answer.failure);
		}
		if (answer.body.getResults() == null) {
			return LoyaltyMemberPushAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"unreadable answer from the head office (no results)"));
		}
		return LoyaltyMemberPushAnswer.delivered(answer.body.getResults());
	}

	/**
	 * 3.3.0, communication step 6: POST one batch of events to /ho/communication/events; one result per event, by dedup
	 * key. Not taken: the head office's module is off, or an older head office without the endpoint (404).
	 */
	public CommunicationPushAnswer pushCommunicationEvents(List<CommunicationEventCopyDTO> copies) {
		Answer<CommunicationEventAnswerDTO> answer = post(COMMUNICATION_PATH, copies, CommunicationEventAnswerDTO.class);
		if (answer.failure != null) {
			return answer.status == 404 ? CommunicationPushAnswer.notTaken(NO_COMMUNICATION_ENDPOINT)
					: CommunicationPushAnswer.failed(answer.failure);
		}
		if (!answer.body.isTaken()) {
			return CommunicationPushAnswer.notTaken(COMMUNICATION_OFF);
		}
		if (answer.body.getResults() == null) {
			return CommunicationPushAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"unreadable answer from the head office (no results)"));
		}
		return CommunicationPushAnswer.delivered(answer.body.getResults());
	}

	static final String NO_COMMUNICATION_ENDPOINT = "the head office has no communication endpoint (an older version)";
	static final String COMMUNICATION_OFF = "the head office's communication module is off";

	/** Step 4: POST one batch of loyalty movements to /ho/loyalty/movements; one result per movement, by key. */
	public SalesPushAnswer pushLoyaltyMovements(List<LoyaltyMovementCopyDTO> copies) {
		Answer<SalesCopyAnswerDTO> answer = post(LOYALTY_PATH + "/movements", copies, SalesCopyAnswerDTO.class);
		if (answer.failure != null) {
			return SalesPushAnswer.failed(answer.failure);
		}
		if (answer.body.getResults() == null) {
			return SalesPushAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"unreadable answer from the head office (no results)"));
		}
		return SalesPushAnswer.delivered(answer.body.getResults());
	}

	// ─── Supply (step 7A) ────────────────────────────────────────

	/** Step 7A: POST one batch of BL confirmations to /ho/supply/confirmations; one result per BL, by its number. */
	public SalesPushAnswer pushDeliveryConfirmations(List<DeliveryConfirmationDTO> confirmations) {
		Answer<SalesCopyAnswerDTO> answer = post(SUPPLY_PATH + "/confirmations", confirmations, SalesCopyAnswerDTO.class);
		if (answer.failure != null) {
			return SalesPushAnswer.failed(answer.failure);
		}
		if (answer.body.getResults() == null) {
			return SalesPushAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"unreadable answer from the head office (no results)"));
		}
		return SalesPushAnswer.delivered(answer.body.getResults());
	}

	/**
	 * Step 7A: POST one batch of this store's stock to /ho/supply/stock (items changed, codes removed). Delivered (no
	 * per-item result: the batch is saved as a whole) or the state and message of the failed call.
	 */
	public SalesPushAnswer pushStock(StockReportDTO report) {
		Answer<StockReportDTO.Answer> answer = post(SUPPLY_PATH + "/stock", report, StockReportDTO.Answer.class);
		if (answer.failure != null) {
			return SalesPushAnswer.failed(answer.failure);
		}
		if (answer.body.getSaved() == null) {
			return SalesPushAnswer.failed(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"unreadable answer from the head office (no saved count)"));
		}
		return SalesPushAnswer.delivered(Collections.emptyList());
	}

	/**
	 * 3.7.0, exchange step 3, part 3c: this store's open vouchers to the head office's registry, POST
	 * /ho/vouchers/snapshot (the push's timeouts). ONLINE when the head office acknowledged them, else the state and
	 * message of the failed call (a 400 included).
	 */
	public HeadOfficeCallResult pushVoucherSnapshot(VoucherSnapshotDTO snapshot) {
		Answer<VoucherSnapshotDTO.Answer> answer = post(VOUCHER_SNAPSHOT_PATH, snapshot, VoucherSnapshotDTO.Answer.class);
		if (answer.failure != null) {
			return answer.failure;
		}
		if (answer.body.getReceived() == null) {
			return HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"unreadable answer from the head office (no received count)");
		}
		return HeadOfficeCallResult.online(null);
	}

	/** Step 4, live question: the card holding this phone in the network, GET /ho/loyalty/members/by-phone. */
	public LiveAnswer<LoyaltyPhoneCheckDTO> findLoyaltyMemberByPhone(String phone) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + LOYALTY_PATH + "/members/by-phone")
					.queryParam("phone", "{phone}").encode().buildAndExpand(phone == null ? "" : phone).toUri();
			return live(HttpMethod.GET, uri, null, LoyaltyPhoneCheckDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/** Step 4, live question: a member changed at this store, PUT /ho/loyalty/members/{cardNumber}. */
	public LiveAnswer<LoyaltyMemberCopyDTO> editLoyaltyMember(String cardNumber, LoyaltyMemberEditDTO edit) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + LOYALTY_PATH + "/members/{card}").encode()
					.buildAndExpand(cardNumber).toUri();
			return live(HttpMethod.PUT, uri, edit, LoyaltyMemberCopyDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/** Step 5, live question: the member as the head office holds it now, GET /ho/loyalty/members/{cardNumber}. */
	public LiveAnswer<LoyaltyMemberCopyDTO> fetchLoyaltyMember(String cardNumber) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + LOYALTY_PATH + "/members/{card}").encode()
					.buildAndExpand(cardNumber).toUri();
			return live(HttpMethod.GET, uri, null, LoyaltyMemberCopyDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/** Step 5, live question: a manual adjustment, POST /ho/loyalty/members/{cardNumber}/adjust. */
	public LiveAnswer<LoyaltyMemberCopyDTO> adjustLoyaltyPoints(String cardNumber, LoyaltyPointsAdjustDTO request) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + LOYALTY_PATH + "/members/{card}/adjust").encode()
					.buildAndExpand(cardNumber).toUri();
			return live(HttpMethod.POST, uri, request, LoyaltyMemberCopyDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	// ─── Orders to the head office (3.1.1) ───────────────────────

	/**
	 * 3.1.1, live question: NAV's stock of every variant of a NAV item for this store, GET
	 * /ho/orders/variant-stock?navItemNo= (the head office reads the store from X-Store-Code), [{itemNo, variantCode,
	 * quantity, details, sizeOrder}]; 409 with its reason for a store it will not answer (no ERP customer number).
	 */
	public LiveAnswer<VariantStockDTO[]> variantStock(String navItemNo) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + ORDERS_PATH + "/variant-stock")
					.queryParam("navItemNo", "{navItemNo}").encode().buildAndExpand(navItemNo == null ? "" : navItemNo)
					.toUri();
			return live(orderTemplate, HttpMethod.GET, uri, null, VariantStockDTO[].class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/**
	 * 3.1.1, live question: one order sent, POST /ho/orders; the head office's answer for it (accepted, or refused with
	 * its reason). The head office takes an order number once.
	 */
	public LiveAnswer<SalesCopyResultDTO> sendOrder(StoreOrderDTO order) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + ORDERS_PATH).build().toUri();
			return live(orderTemplate, HttpMethod.POST, uri, order, SalesCopyResultDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	// ─── Conventions (3.6.0) ─────────────────────────────────────

	/**
	 * 3.6.0, conventions N2, live question: a card's use in the other stores of the network on the store's day, GET
	 * /ho/conventions/usage?convention=&card=&day= (N1; the head office reads the asking store from X-Store-Code and
	 * never counts it). Its own timeouts: connect 1 s, read 2 s.
	 */
	public LiveAnswer<ConventionUsageAnswerDTO> conventionUsage(String conventionCode, String cardNumber,
			LocalDate day) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + CONVENTION_USAGE_PATH)
					.queryParam("convention", "{convention}").queryParam("card", "{card}").queryParam("day", "{day}")
					.encode().buildAndExpand(conventionCode == null ? "" : conventionCode,
							cardNumber == null ? "" : cardNumber, day == null ? "" : day.toString())
					.toUri();
			return live(conventionTemplate, HttpMethod.GET, uri, null, ConventionUsageAnswerDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	// ─── Exchanges between stores (3.7.0) ──────────────────────

	/**
	 * 3.7.0, exchange step 2, part 2c, call 1: a ticket of another store by its number, with what is left to return of
	 * each line, GET /ho/tickets/{number} (part 2b). Refusals carry their code (FOREIGN_TICKET_UNKNOWN...). Live timeouts.
	 */
	public LiveAnswer<ForeignTicketDTO> foreignTicket(String salesNumber) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + FOREIGN_TICKETS_PATH + "/{number}").encode()
					.buildAndExpand(salesNumber == null ? "" : salesNumber).toUri();
			return live(HttpMethod.GET, uri, null, ForeignTicketDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/**
	 * 3.7.0, exchange step 2, part 2c, call 2: the copy of a return of another store's ticket, checked against what is
	 * left and saved by the head office under its lock, POST /ho/returns/live (part 2b). Live timeouts.
	 */
	public LiveAnswer<SalesCopyResultDTO> foreignReturn(ReturnCopyDTO copy) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + FOREIGN_RETURNS_PATH).build().toUri();
			return live(HttpMethod.POST, uri, copy, SalesCopyResultDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/**
	 * 3.7.0, exchange step 2, part 2d: call 1 for this store's own ticket, on the return screen (what the other stores
	 * returned of it). The cashier does not wait for it: the shorter timeouts of the convention question (1 s, 2 s).
	 */
	public LiveAnswer<ForeignTicketDTO> ownTicket(String salesNumber) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + FOREIGN_TICKETS_PATH + "/{number}").encode()
					.buildAndExpand(salesNumber == null ? "" : salesNumber).toUri();
			return live(conventionTemplate, HttpMethod.GET, uri, null, ForeignTicketDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/**
	 * 3.7.0, exchange step 2, part 2d: call 2 for a return of this store's own ticket, checked against the other stores'
	 * returns and saved at once. The return goes on without an answer: the convention question's timeouts (1 s, 2 s).
	 */
	public LiveAnswer<SalesCopyResultDTO> ownReturn(ReturnCopyDTO copy) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + FOREIGN_RETURNS_PATH).build().toUri();
			return live(conventionTemplate, HttpMethod.POST, uri, copy, SalesCopyResultDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/**
	 * 3.7.0, exchange step 3, parts 3d + 3e: a voucher by its number, whatever its store, with what is left of it, GET
	 * /ho/vouchers/{number} (part 3c). Refusals carry their code (FOREIGN_VOUCHER_UNKNOWN...). Live timeouts.
	 */
	public LiveAnswer<ForeignVoucherDTO> foreignVoucher(String voucherNumber) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + VOUCHERS_PATH + "/{number}").encode()
					.buildAndExpand(voucherNumber == null ? "" : voucherNumber).toUri();
			return live(HttpMethod.GET, uri, null, ForeignVoucherDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/**
	 * 3.7.0, exchange step 3, parts 3d + 3e: the amount of a voucher held for a sale of this store, keyed (this store, sale
	 * number, voucher), POST /ho/vouchers/{number}/hold (part 3c); the same key sent again is the same hold. Live timeouts.
	 */
	public LiveAnswer<ForeignVoucherDTO> holdVoucher(String voucherNumber, String salesNumber, double amount) {
		return voucherUse(voucherNumber, "/hold", new VoucherUseRequestDTO(salesNumber, amount));
	}

	/** 3.7.0, exchange step 3, parts 3d + 3e: a sale's hold given back after its rollback, POST .../release. */
	public LiveAnswer<ForeignVoucherDTO> releaseVoucher(String voucherNumber, String salesNumber) {
		return voucherUse(voucherNumber, "/release", new VoucherUseRequestDTO(salesNumber, null));
	}

	private LiveAnswer<ForeignVoucherDTO> voucherUse(String voucherNumber, String action, VoucherUseRequestDTO body) {
		try {
			URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + VOUCHERS_PATH + "/{number}" + action).encode()
					.buildAndExpand(voucherNumber == null ? "" : voucherNumber).toUri();
			return live(HttpMethod.POST, uri, body, ForeignVoucherDTO.class);
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/** A live question on the live RestTemplate (short timeouts), as {@link #live(RestTemplate, HttpMethod, URI, Object, Class)}. */
	private <T> LiveAnswer<T> live(HttpMethod method, URI uri, Object body, Class<T> answerType) {
		return live(liveTemplate, method, uri, body, answerType);
	}

	/**
	 * A live question on the given RestTemplate: the 200 body, the head office's refusal with its status and {"error"}
	 * text, or why there is no answer (401 and 402 as for the heartbeat). Never throws.
	 */
	private <T> LiveAnswer<T> live(RestTemplate template, HttpMethod method, URI uri, Object body,
			Class<T> answerType) {
		String storeCode;
		try {
			storeCode = readStoreCode();
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					STORE_CODE_SETTING + " could not be read (" + cause(e) + ")"));
		}
		if (storeCode == null) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.NOT_CONFIGURED, NO_STORE_CODE));
		}
		HttpHeaders headers = new HttpHeaders();
		if (body != null) {
			headers.setContentType(MediaType.APPLICATION_JSON);
		}
		headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
		headers.set(STORE_CODE_HEADER, storeCode);
		headers.set(STORE_KEY_HEADER, apiKey);
		try {
			HttpEntity<?> entity = body == null ? new HttpEntity<>(headers)
					: new HttpEntity<>(WIRE_MAPPER.writeValueAsBytes(body), headers);
			ResponseEntity<T> response = template.exchange(uri, method, entity, answerType);
			if (response.getStatusCodeValue() != 200 || response.getBody() == null) {
				return LiveAnswer.notAnswered(response.getStatusCodeValue() != 200
						? fromStatus(response.getStatusCodeValue())
						: HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
								"unreadable answer from the head office (empty body)"));
			}
			return LiveAnswer.ok(response.getBody());
		} catch (JsonProcessingException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"request could not be written (" + cause(e) + ")"));
		} catch (RestClientResponseException e) {
			int status = e.getRawStatusCode();
			if (status == 401 || status == 402 || status >= 500) {
				return LiveAnswer.notAnswered(fromStatus(status));
			}
			return refusal(status, e.getResponseBodyAsString());
		} catch (ResourceAccessException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.OFFLINE,
					"head office unreachable (" + cause(e) + ")"));
		} catch (RestClientException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"unreadable answer from the head office (" + cause(e) + ")"));
		} catch (RuntimeException e) {
			return LiveAnswer.notAnswered(HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR,
					"head office call failed (" + cause(e) + ")"));
		}
	}

	/** A refusal's {error, code, params} (3.7.0, exchange 2c: the code and params too; absent: null and empty). */
	@SuppressWarnings("unchecked")
	static <T> LiveAnswer<T> refusal(int status, String body) {
		String code = null;
		java.util.Map<String, Object> params = null;
		try {
			JsonNode tree = WIRE_MAPPER.readTree(body == null ? "" : body);
			JsonNode codeNode = tree == null ? null : tree.get("code");
			code = codeNode == null || codeNode.isNull() ? null : codeNode.asText();
			JsonNode paramsNode = tree == null ? null : tree.get("params");
			if (paramsNode != null && paramsNode.isObject()) {
				params = WIRE_MAPPER.convertValue(paramsNode, java.util.LinkedHashMap.class);
			}
		} catch (Exception e) {
			// not JSON: the error text alone (null)
		}
		return LiveAnswer.refused(status, errorText(body), code, params);
	}

	/** The "error" of a {"error": "..."} body; null when there is none. */
	private static String errorText(String body) {
		try {
			JsonNode error = WIRE_MAPPER.readTree(body == null ? "" : body).get("error");
			return error == null || error.isNull() ? null : error.asText();
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * POST to the head office with the store code and key; the answer body, or why there is none (the state table of
	 * docs/modules/head-office.md). Never throws.
	 */
	private <T> Answer<T> post(String path, Object body, Class<T> answerType) {
		return call(HttpMethod.POST, path, null, body, answerType);
	}

	/**
	 * A call to the head office with the store code and key: POST with a JSON body, or GET without one (body null).
	 * The address is the base URL plus {@code path}, or {@code uri} when given (already encoded). Never throws.
	 */
	private <T> Answer<T> call(HttpMethod method, String path, URI uri, Object body, Class<T> answerType) {
		return call(method, path, uri, body, answerType, restTemplate, null);
	}

	/**
	 * The same with a given RestTemplate. 3.1.0: with {@code readTimeoutSeconds} (the pull of copies down), a read
	 * timeout is {@link HeadOfficeLinkState#TIMEOUT} "head office answered too slowly (read timeout 60 s)", not OFFLINE;
	 * without it (the heartbeat, the pushes) every I/O error stays OFFLINE as before.
	 */
	private <T> Answer<T> call(HttpMethod method, String path, URI uri, Object body, Class<T> answerType,
			RestTemplate template, Integer readTimeoutSeconds) {
		String storeCode;
		try {
			storeCode = readStoreCode();
		} catch (RuntimeException e) {
			return Answer.failed(HeadOfficeLinkState.ERROR, STORE_CODE_SETTING + " could not be read (" + cause(e) + ")");
		}
		if (storeCode == null) {
			return Answer.failed(HeadOfficeLinkState.NOT_CONFIGURED, NO_STORE_CODE);
		}
		HttpHeaders headers = new HttpHeaders();
		if (method != HttpMethod.GET) {
			headers.setContentType(MediaType.APPLICATION_JSON);
		}
		headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
		headers.set(STORE_CODE_HEADER, storeCode);
		headers.set(STORE_KEY_HEADER, apiKey);
		try {
			// The body is written here (UTF-8, dates as ISO strings), whatever the RestTemplate's converters
			HttpEntity<?> entity = method == HttpMethod.GET ? new HttpEntity<>(headers)
					: new HttpEntity<>(WIRE_MAPPER.writeValueAsBytes(body), headers);
			ResponseEntity<T> response = uri != null ? template.exchange(uri, method, entity, answerType)
					: template.exchange(baseUrl + path, method, entity, answerType);
			if (response.getStatusCodeValue() != 200) {
				return new Answer<>(null, fromStatus(response.getStatusCodeValue()), null, response.getStatusCodeValue());
			}
			if (response.getBody() == null) {
				return Answer.failed(HeadOfficeLinkState.ERROR, "unreadable answer from the head office (empty body)");
			}
			return new Answer<>(response.getBody(), null);
		} catch (JsonProcessingException e) {
			return Answer.failed(HeadOfficeLinkState.ERROR, "request could not be written (" + cause(e) + ")");
		} catch (RestClientResponseException e) {
			return new Answer<>(null, fromStatus(e.getRawStatusCode()),
					e.getRawStatusCode() == 409 ? errorText(e.getResponseBodyAsString()) : null, e.getRawStatusCode());
		} catch (ResourceAccessException e) {
			if (readTimeoutSeconds != null && isReadTimeout(e)) {
				return Answer.failed(HeadOfficeLinkState.TIMEOUT, slowAnswer(readTimeoutSeconds));
			}
			return Answer.failed(HeadOfficeLinkState.OFFLINE, "head office unreachable (" + cause(e) + ")");
		} catch (RestClientException e) {
			return Answer.failed(HeadOfficeLinkState.ERROR, "unreadable answer from the head office (" + cause(e) + ")");
		} catch (RuntimeException e) {
			return Answer.failed(HeadOfficeLinkState.ERROR, "head office call failed (" + cause(e) + ")");
		}
	}

	/** 3.1.0: the message of a read timeout of the pull, e.g. "head office answered too slowly (read timeout 60 s)". */
	static String slowAnswer(int readTimeoutSeconds) {
		return "head office answered too slowly (read timeout " + readTimeoutSeconds + " s)";
	}

	/**
	 * 3.1.0: the connection was made but no answer came in time (SocketTimeoutException "Read timed out"). A connect
	 * timeout ("connect timed out", ConnectTimeoutException), a refused connection or an unknown host is not one.
	 */
	static boolean isReadTimeout(Exception e) {
		Throwable cause = NestedExceptionUtils.getMostSpecificCause(e);
		if (!(cause instanceof SocketTimeoutException)) {
			return false;
		}
		String message = cause.getMessage() == null ? "" : cause.getMessage().toLowerCase(Locale.ROOT);
		return !message.contains("connect");
	}

	/**
	 * The body of a 200 answer, or the failure; exactly one of the two is set. 3.1.1: with a 409, also the head office's
	 * {"error"} text (null otherwise), read by the heartbeat only.
	 */
	private static final class Answer<T> {

		final T body;
		final HeadOfficeCallResult failure;
		final String conflict;
		/** 3.3.0: the HTTP status of a refused call (0 otherwise), e.g. 404 from an older head office. */
		final int status;

		Answer(T body, HeadOfficeCallResult failure) {
			this(body, failure, null);
		}

		Answer(T body, HeadOfficeCallResult failure, String conflict) {
			this(body, failure, conflict, 0);
		}

		Answer(T body, HeadOfficeCallResult failure, String conflict, int status) {
			this.body = body;
			this.failure = failure;
			this.conflict = conflict;
			this.status = status;
		}

		static <T> Answer<T> failed(HeadOfficeLinkState state, String message) {
			return new Answer<>(null, HeadOfficeCallResult.failure(state, message));
		}
	}

	/** Any status but 200: 401 and 402 are refusals, the rest is an error. */
	private static HeadOfficeCallResult fromStatus(int status) {
		switch (status) {
			case 401:
				return HeadOfficeCallResult.failure(HeadOfficeLinkState.REFUSED, KEY_REFUSED);
			case 402:
				return HeadOfficeCallResult.failure(HeadOfficeLinkState.REFUSED, NO_LICENSE);
			default:
				return HeadOfficeCallResult.failure(HeadOfficeLinkState.ERROR, UNEXPECTED_STATUS + status);
		}
	}

	static final String UNEXPECTED_STATUS = "unexpected answer from the head office: HTTP ";

	/**
	 * 3.7.0, loyalty members step 2c: the message of an answer of status 500 or more (the head office failed on its
	 * side, e.g. a transaction timed out); a call worth trying again shortly, unlike a refusal or a 4xx.
	 */
	public static boolean isServerError(String message) {
		if (message == null || !message.startsWith(UNEXPECTED_STATUS)) {
			return false;
		}
		try {
			return Integer.parseInt(message.substring(UNEXPECTED_STATUS.length()).trim()) >= 500;
		} catch (NumberFormatException e) {
			return false;
		}
	}

	/** The most specific cause, e.g. "ConnectException: Connection refused". */
	private static String cause(Exception e) {
		Throwable cause = NestedExceptionUtils.getMostSpecificCause(e);
		return cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : ": " + cause.getMessage());
	}

	private static String withoutTrailingSlash(String url) {
		String result = url;
		while (result.endsWith("/")) {
			result = result.substring(0, result.length() - 1);
		}
		return result;
	}
}
