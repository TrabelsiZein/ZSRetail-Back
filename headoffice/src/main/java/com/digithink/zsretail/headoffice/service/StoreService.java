package com.digithink.zsretail.headoffice.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.core.model.enumeration.SalesUpstream;
import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.core.service.LoyaltyCardNumbers;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.headoffice.dto.CataloguePreparationDTO;
import com.digithink.zsretail.headoffice.dto.StoreListItemDTO;
import com.digithink.zsretail.headoffice.dto.StoreWithKeyDTO;
import com.digithink.zsretail.headoffice.enumeration.PriceListKind;
import com.digithink.zsretail.headoffice.enumeration.StoreKind;
import com.digithink.zsretail.headoffice.enumeration.StoreStatus;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.paymentmethod.StorePaymentMethodCodes;
import com.digithink.zsretail.headoffice.paymentmethod.StorePaymentMethodsState;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.extern.log4j.Log4j2;

/**
 * Head office stores list (task 1.2). Only the server writes the code normalisation, the API key hash,
 * lastContact and appVersion. The plain API key is returned once (create, regenerate) and never stored or logged.
 * See docs/modules/head-office.md.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
@Log4j2
public class StoreService extends _BaseService<Store, Long> {

	static final String CODE_REQUIRED = "The store code is required.";
	static final String NAME_REQUIRED = "The store name is required.";
	static final String CODE_IS_FINAL = "The store code cannot be changed after creation.";
	static final String DELETE_AFTER_CONTACT = "This store has already contacted the head office: deactivate it instead.";
	static final String CODE_RESERVED = "The code " + LoyaltyCardNumbers.HEAD_OFFICE_CODE
			+ " is kept for the head office's own loyalty cards (LYL-HO-...): choose another code.";

	static final String WEB_ADDRESS_INVALID = "The store's address must start with http:// or https://, followed by the"
			+ " server's name or IP address, without spaces (for example http://192.168.1.20:444).";

	/**
	 * http or https, a server (a name, an IPv4, an IPv6 in brackets), an optional port, then anything without spaces. A
	 * login in the address (user:password@) does not match. The page's twin: store-address.js.
	 */
	private static final java.util.regex.Pattern WEB_ADDRESS = java.util.regex.Pattern.compile(
			"https?://(\\[[0-9a-f:.]+\\]|[^\\s:@/?#\\[\\]\\\\]+)(:\\d{1,5})?([/?#]\\S*)?",
			java.util.regex.Pattern.CASE_INSENSITIVE);

	/** 32 random bytes: a 43-character URL-safe key. */
	static final int KEY_BYTES = 32;

	private static final SecureRandom RANDOM = new SecureRandom();

	/** Compared when the code is unknown, so the answer time does not tell which codes exist. */
	private static final String UNKNOWN_STORE_HASH = sha256Hex("unknown-store");

	/** Default of headoffice.offline-after-seconds: three missed heartbeats at the default 60 s interval. */
	/** Three missed heartbeats: 2.2.2, 3 x 180 s (the store's default heartbeat is 3 min since 2.2.2, 60 s before). */
	public static final long DEFAULT_OFFLINE_AFTER_SECONDS = 540;

	@Autowired
	private StoreRepository storeRepository;

	/** Step 6: the price lists, on a head office without an ERP only (no bean on a head office with an ERP). */
	@Autowired(required = false)
	private ObjectProvider<HoPriceListService> priceLists;

	/** Stock points (release 2.2): on a head office whose catalogue comes from the ERP only. */
	@Autowired(required = false)
	private ObjectProvider<HoStockPointService> stockPoints;

	/** 3.12.0: a large catalogue prepared in the background, on such a head office only. */
	@Autowired(required = false)
	private ObjectProvider<HoCataloguePreparations> preparations;

	/** A store whose last contact is older than this is OFFLINE (task 1.5). */
	@Value("${headoffice.offline-after-seconds:" + DEFAULT_OFFLINE_AFTER_SECONDS + "}")
	private long offlineAfterSeconds = DEFAULT_OFFLINE_AFTER_SECONDS;

	@Override
	protected _BaseRepository<Store, Long> getRepository() {
		return storeRepository;
	}

	/** Every store with its status, computed now with the head office clock (Stores page, task 1.5). */
	public List<StoreListItemDTO> findAllWithStatus() {
		LocalDateTime now = LocalDateTime.now();
		java.util.Map<Long, CataloguePreparationDTO> preparing = preparations();
		return findAll().stream().map(store -> listItem(store, now, preparing.get(store.getId()))).collect(Collectors.toList());
	}

	/** One store with its status; empty when it does not exist. */
	public Optional<StoreListItemDTO> findByIdWithStatus(Long id) {
		return storeRepository.findById(id).map(store -> listItem(store, LocalDateTime.now(), preparations().get(id)));
	}

	/** 3.12.0: the stores whose catalogue is being prepared; none on a head office without points de stock. */
	private java.util.Map<Long, CataloguePreparationDTO> preparations() {
		HoCataloguePreparations found = preparations == null ? null : preparations.getIfAvailable();
		return found == null ? java.util.Collections.emptyMap() : found.states();
	}

	StoreListItemDTO listItem(Store store, LocalDateTime now, CataloguePreparationDTO preparation) {
		Long seconds = store.getLastContact() == null ? null
				: Math.max(0, Duration.between(store.getLastContact(), now).getSeconds());
		return new StoreListItemDTO(store, statusOf(store, now, offlineAfterSeconds), seconds, preparation);
	}

	/**
	 * INACTIVE when deactivated, NEVER without a contact, otherwise ONLINE while the last contact is no older than
	 * the threshold (exactly at the threshold included) and OFFLINE after it.
	 */
	public static StoreStatus statusOf(Store store, LocalDateTime now, long offlineAfterSeconds) {
		if (!Boolean.TRUE.equals(store.getActive())) {
			return StoreStatus.INACTIVE;
		}
		if (store.getLastContact() == null) {
			return StoreStatus.NEVER;
		}
		Duration age = Duration.between(store.getLastContact(), now);
		return age.compareTo(Duration.ofSeconds(offlineAfterSeconds)) <= 0 ? StoreStatus.ONLINE : StoreStatus.OFFLINE;
	}

	/**
	 * New store with a server-generated key. Ignores lastContact, appVersion and any hash sent by the client. A store
	 * created with a stock point gets the items of its point recorded as an assignment does: in the same transaction when they
	 * are few, else in the background once it is created (3.12.0, HoCataloguePreparations).
	 */
	@Transactional
	public StoreWithKeyDTO create(Store input) throws Exception {
		String code = normalizeCode(input.getCode());
		if (code.isEmpty()) {
			throw new IllegalArgumentException(CODE_REQUIRED);
		}
		if (LoyaltyCardNumbers.HEAD_OFFICE_CODE.equals(code)) {
			throw new IllegalArgumentException(CODE_RESERVED); // step 4: its cards would take the head office's numbers
		}
		String name = input.getName() == null ? "" : input.getName().trim();
		if (name.isEmpty()) {
			throw new IllegalArgumentException(NAME_REQUIRED);
		}
		if (storeRepository.findByCodeIgnoreCase(code).isPresent()) {
			throw new IllegalStateException("A store with the code " + code + " already exists.");
		}

		Store store = new Store();
		store.setCode(code);
		store.setName(name);
		store.setKind(input.getKind() != null ? input.getKind() : StoreKind.OWN);
		store.setActive(input.getActive() != null ? input.getActive() : Boolean.TRUE);
		store.setCanEditMembers(Boolean.TRUE.equals(input.getCanEditMembers()));
		store.setCanAdjustPoints(Boolean.TRUE.equals(input.getCanAdjustPoints()));
		store.setRedeemRequiresOnline(Boolean.TRUE.equals(input.getRedeemRequiresOnline()));
		store.setEnrolRequiresOnline(Boolean.TRUE.equals(input.getEnrolRequiresOnline()));
		store.setConventionRequiresOnline(Boolean.TRUE.equals(input.getConventionRequiresOnline())); // 3.6.0, S1
		store.setForeignReturns(Boolean.TRUE.equals(input.getForeignReturns())); // 3.7.0, exchange 2a
		store.setForeignVouchers(Boolean.TRUE.equals(input.getForeignVouchers())); // 3.7.0, exchange 3a
		store.setMayChangePrices(Boolean.TRUE.equals(input.getMayChangePrices()));
		store.setCanPurchase(Boolean.TRUE.equals(input.getCanPurchase()));
		store.setManagesTicketTemplates(Boolean.TRUE.equals(input.getManagesTicketTemplates())); // 3.5.0, step 5
		store.setErpCustomerNo(erpCustomerNo(input.getErpCustomerNo(), null)); // invoices from the ERP
		store.setWebAddress(webAddress(input.getWebAddress())); // 3.10.0
		if (input.getSellingPriceListId() != null) {
			priceListService().checkAssignable(input.getSellingPriceListId());
			store.setSellingPriceListId(input.getSellingPriceListId()); // a new store has nothing to send again
		}
		HoStockPointService points = null;
		if (input.getStockPointId() != null) { // stock points: optional
			points = stockPointService();
			points.checkAssignable(input.getStockPointId());
			store.setStockPointId(input.getStockPointId());
		}
		applyInvoicing(store, input); // step 7B
		if (input.getSupplyPriceListId() != null) {
			priceListService().checkAssignable(input.getSupplyPriceListId(), PriceListKind.SUPPLY);
			store.setSupplyPriceListId(input.getSupplyPriceListId());
		}
		String key = newKey();
		store.setApiKeyHash(sha256Hex(key));
		Store saved = save(store);
		if (points != null) { // its items recorded for it, as for an assignment
			int sent = points.storeStockPointChanged(saved.getId(), null, saved.getStockPointId());
			log.info("Head office: store {} created with stock point {}, {} catalogue records written with it", saved.getCode(),
					saved.getStockPointId(), sent);
		} else {
			log.info("Head office: store {} created", saved.getCode());
		}
		return new StoreWithKeyDTO(saved, key);
	}

	/**
	 * Applies name, kind and active only (each when sent). A different code is refused; lastContact, appVersion
	 * and the key hash are never taken from the client. Empty when the store does not exist.
	 */
	public Optional<Store> update(Long id, Store input) throws Exception {
		Optional<Store> found = storeRepository.findById(id);
		if (!found.isPresent()) {
			return Optional.empty();
		}
		Store store = found.get();
		if (input.getCode() != null && !normalizeCode(input.getCode()).equals(store.getCode())) {
			throw new IllegalArgumentException(CODE_IS_FINAL);
		}
		if (input.getName() != null) {
			String name = input.getName().trim();
			if (name.isEmpty()) {
				throw new IllegalArgumentException(NAME_REQUIRED);
			}
			store.setName(name);
		}
		if (input.getKind() != null) {
			store.setKind(input.getKind());
		}
		if (input.getActive() != null) {
			store.setActive(input.getActive());
		}
		if (input.getCanEditMembers() != null) {
			store.setCanEditMembers(input.getCanEditMembers());
		}
		if (input.getCanAdjustPoints() != null) {
			store.setCanAdjustPoints(input.getCanAdjustPoints());
		}
		if (input.getRedeemRequiresOnline() != null) {
			store.setRedeemRequiresOnline(input.getRedeemRequiresOnline());
		}
		if (input.getEnrolRequiresOnline() != null) {
			store.setEnrolRequiresOnline(input.getEnrolRequiresOnline());
		}
		if (input.getConventionRequiresOnline() != null) { // 3.6.0, conventions S1
			store.setConventionRequiresOnline(input.getConventionRequiresOnline());
		}
		if (input.getForeignReturns() != null) { // 3.7.0, exchange 2a
			store.setForeignReturns(input.getForeignReturns());
		}
		if (input.getForeignVouchers() != null) { // 3.7.0, exchange 3a
			store.setForeignVouchers(input.getForeignVouchers());
		}
		if (input.getMayChangePrices() != null) {
			store.setMayChangePrices(input.getMayChangePrices());
		}
		if (input.getCanPurchase() != null) {
			store.setCanPurchase(input.getCanPurchase());
		}
		if (input.getManagesTicketTemplates() != null) { // 3.5.0, ticket templates step 5
			store.setManagesTicketTemplates(input.getManagesTicketTemplates());
		}
		if (input.getErpCustomerNo() != null) { // invoices from the ERP; blank clears it
			store.setErpCustomerNo(erpCustomerNo(input.getErpCustomerNo(), store.getId()));
		}
		if (input.getWebAddress() != null) { // 3.10.0; blank clears it
			store.setWebAddress(webAddress(input.getWebAddress()));
		}
		applyInvoicing(store, input); // step 7B; the supply price list has its own endpoint
		return Optional.of(save(store));
	}

	/**
	 * 3.10.0: "Adresse du magasin", trimmed; blank or null gives null. 400 (IllegalArgument) when it is not an http or
	 * https address, or is longer than {@value Store#WEB_ADDRESS_LENGTH} characters. Never called from here.
	 */
	static String webAddress(String value) {
		String trimmed = value == null ? "" : value.trim();
		if (trimmed.isEmpty()) {
			return null;
		}
		if (trimmed.length() > Store.WEB_ADDRESS_LENGTH) {
			throw new IllegalArgumentException(
					"The store's address is longer than " + Store.WEB_ADDRESS_LENGTH + " characters.");
		}
		if (!WEB_ADDRESS.matcher(trimmed).matches()) {
			throw new IllegalArgumentException(WEB_ADDRESS_INVALID);
		}
		return trimmed;
	}

	/**
	 * Invoices from the ERP: the store's ERP customer number, trimmed; blank or null gives null. 400 (IllegalArgument)
	 * when longer than {@value Store#ERP_CUSTOMER_NO_LENGTH} characters, 409 (IllegalState) when another store has it, at
	 * any case (the invoices of one customer go to one store). storeId: the store being changed, null for a new one.
	 */
	String erpCustomerNo(String value, Long storeId) {
		String trimmed = value == null ? "" : value.trim();
		if (trimmed.isEmpty()) {
			return null;
		}
		if (trimmed.length() > Store.ERP_CUSTOMER_NO_LENGTH) {
			throw new IllegalArgumentException(
					"The ERP customer number is longer than " + Store.ERP_CUSTOMER_NO_LENGTH + " characters.");
		}
		Optional<Store> other = storeRepository.findByErpCustomerNoIgnoreCase(trimmed);
		if (other.isPresent() && !other.get().getId().equals(storeId)) {
			throw new IllegalStateException("The ERP customer number " + trimmed + " is already the one of the store "
					+ other.get().getCode() + ".");
		}
		return trimmed;
	}

	/**
	 * Step 7B: the invoicing settings sent (each one when present; a blank billing field clears it). 400
	 * (IllegalArgument) for a billing field too long or a discount outside 0..100.
	 */
	static void applyInvoicing(Store store, Store input) {
		if (input.getDeliveriesInvoiced() != null) {
			store.setDeliveriesInvoiced(input.getDeliveriesInvoiced());
		}
		if (input.getBillingLegalName() != null) {
			store.setBillingLegalName(billing("legal name", input.getBillingLegalName(), Store.BILLING_NAME_LENGTH));
		}
		if (input.getBillingTaxNumber() != null) {
			store.setBillingTaxNumber(billing("tax number", input.getBillingTaxNumber(), Store.BILLING_TAX_NUMBER_LENGTH));
		}
		if (input.getBillingAddress() != null) {
			store.setBillingAddress(billing("address", input.getBillingAddress(), Store.BILLING_ADDRESS_LENGTH));
		}
		if (input.getSupplyPriceMode() != null) {
			store.setSupplyPriceMode(input.getSupplyPriceMode());
		}
		if (input.getSupplyDiscountPercent() != null) {
			double percent = input.getSupplyDiscountPercent();
			if (Double.isNaN(percent) || percent < 0 || percent > 100) {
				throw new IllegalArgumentException("The supply discount must be from 0 to 100 %.");
			}
			store.setSupplyDiscountPercent(percent);
		}
		if (input.getInvoiceRhythm() != null) {
			store.setInvoiceRhythm(input.getInvoiceRhythm());
		}
	}

	private static String billing(String what, String value, int length) {
		String trimmed = value.trim();
		if (trimmed.length() > length) {
			throw new IllegalArgumentException("The billing " + what + " is longer than " + length + " characters.");
		}
		return trimmed.isEmpty() ? null : trimmed;
	}

	/**
	 * Step 7B: the store's supply price list (a list of kind SUPPLY; null: none, the base supply price). Nothing is sent
	 * to the store: the supply price is used only when an invoice is created. 400 for an unknown, inactive or selling
	 * list, or on a head office with an ERP. Empty when the store does not exist.
	 */
	@Transactional
	public Optional<Store> setSupplyPriceList(Long id, Long priceListId) throws Exception {
		Optional<Store> found = storeRepository.findById(id);
		if (!found.isPresent()) {
			return Optional.empty();
		}
		Store store = found.get();
		HoPriceListService lists = priceListService();
		if (priceListId != null) {
			lists.checkAssignable(priceListId, PriceListKind.SUPPLY);
		}
		store.setSupplyPriceListId(priceListId);
		return Optional.of(save(store));
	}

	/**
	 * Task 6.4: the store's selling price list (null: none, the base price). The items of the old and the new list are
	 * sent again to this store only, in the same transaction. 400 (IllegalArgument) for an unknown or inactive list, or
	 * on a head office with an ERP (no price lists there). Empty when the store does not exist.
	 */
	@Transactional
	public Optional<Store> setSellingPriceList(Long id, Long priceListId) throws Exception {
		Optional<Store> found = storeRepository.findById(id);
		if (!found.isPresent()) {
			return Optional.empty();
		}
		Store store = found.get();
		HoPriceListService lists = priceListService();
		if (priceListId != null) {
			lists.checkAssignable(priceListId);
		}
		Long previous = store.getSellingPriceListId();
		if (java.util.Objects.equals(previous, priceListId)) {
			return Optional.of(store);
		}
		store.setSellingPriceListId(priceListId);
		Store saved = save(store);
		lists.storeListChanged(saved.getId(), previous, priceListId);
		log.info("Head office: store {} selling price list {} -> {}", saved.getCode(), previous, priceListId);
		return Optional.of(saved);
	}

	/**
	 * Stock points (release 2.2, step 3a): the store's point de stock (null: none, the catalogue as before). Every item
	 * and barcode of the two points is sent again to this store only (as for a creation, see {@link #create}). 400 (IllegalArgument) for an unknown or
	 * inactive point, a point without rows, or on a head office without stock points. Empty when the store does not
	 * exist.
	 */
	@Transactional
	public Optional<Store> setStockPoint(Long id, Long stockPointId) throws Exception {
		Optional<Store> found = storeRepository.findById(id);
		if (!found.isPresent()) {
			return Optional.empty();
		}
		Store store = found.get();
		HoStockPointService points = stockPointService();
		if (stockPointId != null) {
			points.checkAssignable(stockPointId);
		}
		Long previous = store.getStockPointId();
		if (java.util.Objects.equals(previous, stockPointId)) {
			return Optional.of(store);
		}
		store.setStockPointId(stockPointId);
		Store saved = save(store);
		int sent = points.storeStockPointChanged(saved.getId(), previous, stockPointId);
		log.info("Head office: store {} stock point {} -> {}, {} catalogue records written with it", saved.getCode(), previous,
				stockPointId, sent);
		return Optional.of(saved);
	}

	private HoStockPointService stockPointService() {
		HoStockPointService points = stockPoints == null ? null : stockPoints.getIfAvailable();
		if (points == null) {
			throw new IllegalArgumentException("Points de stock exist only on a head office whose catalogue comes from"
					+ " the ERP: this head office has none.");
		}
		return points;
	}

	private HoPriceListService priceListService() {
		HoPriceListService lists = priceLists == null ? null : priceLists.getIfAvailable();
		if (lists == null) {
			throw new IllegalArgumentException(
					"Price lists exist only on a head office without an ERP: this head office has none.");
		}
		return lists;
	}

	/** New key for the store; the old one stops working. Empty when the store does not exist. */
	public Optional<StoreWithKeyDTO> regenerateKey(Long id) throws Exception {
		Optional<Store> found = storeRepository.findById(id);
		if (!found.isPresent()) {
			return Optional.empty();
		}
		Store store = found.get();
		String key = newKey();
		store.setApiKeyHash(sha256Hex(key));
		Store saved = save(store);
		log.info("Head office: API key regenerated for store {}", saved.getCode());
		return Optional.of(new StoreWithKeyDTO(saved, key));
	}

	/** Allowed only before the first contact; afterwards the store is deactivated instead. */
	@Override
	public void deleteById(Long id) {
		storeRepository.findById(id).ifPresent(store -> {
			if (store.getLastContact() != null) {
				throw new IllegalStateException(DELETE_AFTER_CONTACT);
			}
		});
		storeRepository.deleteById(id);
	}

	/**
	 * Heartbeat (task 1.4): the store's last contact (head office clock) and the version it sent. Writes these two
	 * columns only, by id: the /ho/** principal is detached and is never saved. The version is trimmed; blank gives
	 * null, longer than the column is cut.
	 */
	@Transactional
	public void recordContact(Long id, String appVersion, LocalDateTime when) {
		recordContact(id, new HeadOfficeHeartbeatDTO(appVersion), when);
	}

	/**
	 * Task 3.6: the heartbeat with what the store owns, in the same update as the contact. Each owner is kept only when
	 * it is an owner its domain allows, otherwise null (unknown); an absent map leaves every domain unknown. Upstreams:
	 * the known names in enum order, "" for an empty list (nowhere), null when absent (unknown). Lenient: a value it
	 * cannot read never refuses the heartbeat.
	 */
	@Transactional
	public void recordContact(Long id, HeadOfficeHeartbeatDTO heartbeat, LocalDateTime when) {
		Map<String, String> ownership = heartbeat == null ? null : heartbeat.getOwnership();
		String version = normalizeVersion(heartbeat == null ? null : heartbeat.getAppVersion());
		HoPromotionService reserved = hoPromotions == null ? null : hoPromotions.getIfAvailable();
		// 3.6.0, conventions step 6, D4: the version before this heartbeat, to see it reach 3.6.0 (one read)
		// 3.10.0: or 3.10.0 (the loyalty levels' keys)
		HoLoyaltyService loyalty = hoLoyalty == null ? null : hoLoyalty.getIfAvailable();
		List<Object[]> reported = storeRepository.findReported(id);
		Object[] last = reported == null || reported.isEmpty() ? new Object[3] : reported.get(0);
		String before = (String) last[0];
		String loyaltyOwner = owner(ownership, DataDomain.LOYALTY);
		// 3.10.0: a heartbeat that does not say it (an older store, a setting it could not read) keeps the last value
		Boolean loyaltyOn = heartbeat == null || heartbeat.getLoyaltyEnabled() == null ? (Boolean) last[2]
				: heartbeat.getLoyaltyEnabled();
		HeadOfficeHeartbeatDTO.PaymentMethods payments = heartbeat == null ? null : heartbeat.getPaymentMethods();
		storeRepository.updateContact(id, when, version,
				owner(ownership, DataDomain.CATALOGUE), owner(ownership, DataDomain.CUSTOMERS),
				owner(ownership, DataDomain.PROMOTIONS), loyaltyOwner,
				owner(ownership, DataDomain.SUPPLY), upstreams(heartbeat == null ? null : heartbeat.getSalesUpstreams()),
				loyaltyOn, owner(ownership, DataDomain.PAYMENT_METHODS), StorePaymentMethodsState.version(payments),
				StorePaymentMethodsState.refusedVersion(payments), StorePaymentMethodsState.refusal(payments),
				// after the review: the codes of its fixed methods, and the one each had before (kept when it tells none)
				StorePaymentMethodCodes.merged(last.length > 3 ? (String) last[3] : null,
						payments == null ? null : payments.getCodes(), when),
				owner(ownership, DataDomain.SELLERS), // 3.12.0
				owner(ownership, DataDomain.USERS)); // 3.13.0
		if (heartbeat != null && heartbeat.getItemDiscountsVersion() != null) { // a store that says nothing keeps its last number
			storeRepository.updateItemDiscounts(id, heartbeat.getItemDiscountsVersion(), when);
		}
		if (reserved != null && !HoPromotionService.receivesReserved(before) && HoPromotionService.receivesReserved(version)) {
			// it got them as removed while older (or before its first heartbeat): its next pull brings them
			reserved.reservedForStore(id);
		}
		// 3.10.0: the store starts to receive the promotions for loyalty members (its version, its loyalty now the head
		// office's, switched on), or stops: its next pull brings them, or their removal
		if (reserved != null && HoPromotionService.receivesMembers(before, (String) last[1], (Boolean) last[2])
				!= HoPromotionService.receivesMembers(version, loyaltyOwner, loyaltyOn)) {
			reserved.membersForStore(id);
		}
		// 3.10.0: the same for the promotions on several targets, on a division or with a soldé condition (its version only)
		if (reserved != null && HoPromotionService.receivesTargets(before) != HoPromotionService.receivesTargets(version)) {
			reserved.targetsForStore(id);
		}
		// 3.11.0 (ZEN): the extra percentages of its promotions, which it had without them while older
		if (reserved != null && !HoPromotionService.receivesExtra(before) && HoPromotionService.receivesExtra(version)) {
			reserved.extrasForStore(id);
		}
		// 3.12.0, topic 3: the progressive promotions, held back from a store that does not know the kind
		if (reserved != null && HoPromotionService.receivesProgressive(before) != HoPromotionService.receivesProgressive(version)) {
			reserved.progressiveForStore(id);
		}
		if (loyalty != null && !HoLoyaltyService.keepsLevelKeys(before) && HoLoyaltyService.keepsLevelKeys(version)) {
			loyalty.levelKeysForStore(id);
		}
		if (loyalty != null && !HoLoyaltyService.keepsCardSetting(before) && HoLoyaltyService.keepsCardSetting(version)) {
			loyalty.cardSettingForStore(id); // 3.11.0
		}
	}

	/** 3.6.0, conventions step 6, D4: the promotions, for a store whose version reaches 3.6.0; 3.10.0: those for members. */
	@Autowired(required = false)
	private ObjectProvider<HoPromotionService> hoPromotions;

	/** 3.10.0: the loyalty programme, for a store whose version reaches 3.10.0 (the levels' keys, the suspension of points); 3.11.0: the card number setting. */
	@Autowired(required = false)
	private ObjectProvider<HoLoyaltyService> hoLoyalty;

	/** The owner reported for a domain (key and value trimmed, any case), when the domain allows it; null otherwise. */
	static String owner(Map<String, String> ownership, DataDomain domain) {
		if (ownership == null) {
			return null;
		}
		for (Map.Entry<String, String> entry : ownership.entrySet()) {
			if (entry.getKey() != null && entry.getValue() != null
					&& domain.name().equalsIgnoreCase(entry.getKey().trim())) {
				for (DataOwner owner : DataOwner.values()) {
					if (owner.name().equalsIgnoreCase(entry.getValue().trim()) && domain.allows(owner)) {
						return owner.name();
					}
				}
			}
		}
		return null;
	}

	/** Known SalesUpstream names, in enum order, comma-separated; "" for none; null when the list is absent. */
	static String upstreams(List<String> reported) {
		if (reported == null) {
			return null;
		}
		List<String> known = new ArrayList<>();
		for (SalesUpstream upstream : SalesUpstream.values()) {
			for (String value : reported) {
				if (value != null && upstream.name().equalsIgnoreCase(value.trim()) && !known.contains(upstream.name())) {
					known.add(upstream.name());
				}
			}
		}
		return String.join(",", known);
	}

	/**
	 * The active store with this code (trimmed, case-insensitive) whose key hash matches the presented key, compared
	 * in constant time. Empty otherwise.
	 */
	public Optional<Store> authenticate(String code, String presentedKey) {
		return Optional.ofNullable(check(code, presentedKey).getStore());
	}

	/**
	 * The key check of the /ho/** filter (task 1.3): the store when accepted, otherwise the reason, for the head
	 * office log only (the caller always gets the same 401). An unknown code is compared against a fixed hash, so
	 * the answer time does not tell which codes exist. An inactive store is reported only when its key is right.
	 */
	public KeyCheck check(String code, String presentedKey) {
		Optional<Store> found = code == null ? Optional.empty() : storeRepository.findByCodeIgnoreCase(code.trim());
		String expected = found.map(Store::getApiKeyHash).orElse(UNKNOWN_STORE_HASH);
		String presented = sha256Hex(presentedKey == null ? "" : presentedKey);
		boolean keyMatches = presentedKey != null && MessageDigest.isEqual(
				presented.getBytes(StandardCharsets.US_ASCII), expected.getBytes(StandardCharsets.US_ASCII));
		if (!found.isPresent()) {
			return new KeyCheck(KeyCheck.Outcome.UNKNOWN_STORE, null);
		}
		if (!keyMatches) {
			return new KeyCheck(KeyCheck.Outcome.WRONG_KEY, null);
		}
		if (!Boolean.TRUE.equals(found.get().getActive())) {
			return new KeyCheck(KeyCheck.Outcome.INACTIVE_STORE, null);
		}
		return new KeyCheck(KeyCheck.Outcome.ACCEPTED, found.get());
	}

	/** Result of {@link StoreService#check}: the store only when the outcome is ACCEPTED. */
	@Getter
	@AllArgsConstructor(access = AccessLevel.PRIVATE)
	public static final class KeyCheck {

		public enum Outcome {
			ACCEPTED("accepted"), UNKNOWN_STORE("unknown store"), WRONG_KEY("wrong key"), INACTIVE_STORE("inactive store");

			/** Written in the head office log. */
			@Getter
			private final String reason;

			Outcome(String reason) {
				this.reason = reason;
			}
		}

		private final Outcome outcome;
		private final Store store;

		public boolean isAccepted() {
			return outcome == Outcome.ACCEPTED;
		}
	}

	/** Trimmed and uppercase; empty when null. */
	static String normalizeCode(String code) {
		return code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
	}

	/** Trimmed; null when blank; cut to the column length. */
	static String normalizeVersion(String version) {
		if (version == null || version.trim().isEmpty()) {
			return null;
		}
		String trimmed = version.trim();
		return trimmed.length() > Store.APP_VERSION_LENGTH ? trimmed.substring(0, Store.APP_VERSION_LENGTH) : trimmed;
	}

	static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	static String sha256Hex(String value) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
			StringBuilder hex = new StringBuilder(digest.length * 2);
			for (byte b : digest) {
				hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
			}
			return hex.toString();
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 is not available", e);
		}
	}
}
