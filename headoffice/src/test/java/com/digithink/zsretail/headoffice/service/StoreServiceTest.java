package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.headoffice.dto.StoreWithKeyDTO;
import com.digithink.zsretail.headoffice.enumeration.StoreKind;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.StoreService.KeyCheck;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Head office plan, task 1.2: the stores list. Server-generated key stored as a hash, the key check and its reason
 * (task 1.3), the code rules, the fields the client cannot write, the delete rule. Plain JUnit with an in-memory
 * repository (no Spring context).
 */
class StoreServiceTest {

	/** In-memory ho_store, by id. */
	private final Map<Long, Store> table = new LinkedHashMap<>();
	private StoreService service;

	@BeforeEach
	void setUp() throws Exception {
		StoreRepository repository = stub(StoreRepository.class, (method, args) -> {
			switch (method) {
				case "findByCodeIgnoreCase":
					return table.values().stream().filter(s -> s.getCode().equalsIgnoreCase((String) args[0])).findFirst();
				case "findByErpCustomerNoIgnoreCase":
					return table.values().stream().filter(
							s -> s.getErpCustomerNo() != null && s.getErpCustomerNo().equalsIgnoreCase((String) args[0]))
							.findFirst();
				case "findById":
					return Optional.ofNullable(table.get(args[0]));
				case "save":
					Store store = (Store) args[0];
					if (store.getId() == null) {
						store.setId((long) table.size() + 1);
					}
					table.put(store.getId(), store);
					return store;
				case "deleteById":
					table.remove(args[0]);
					return null;
				case "findReported": { // 3.6.0, D4; 3.10.0: the loyalty values
					Store known = table.get(args[0]);
					return known == null ? java.util.Collections.emptyList()
							: java.util.Collections.singletonList(new Object[] { known.getAppVersion(),
									known.getOwnerLoyalty(), known.getLoyaltyEnabled() });
				}
				case "updateContact": {
					Store contacted = table.get(args[0]);
					if (contacted == null) {
						return 0;
					}
					contacted.setLastContact((LocalDateTime) args[1]);
					contacted.setAppVersion((String) args[2]);
					contacted.setOwnerLoyalty((String) args[6]);
					contacted.setLoyaltyEnabled((Boolean) args[9]);
					return 1;
				}
				default:
					return UNHANDLED;
			}
		});
		service = new StoreService();
		inject(service, StoreService.class, "storeRepository", repository);
		inject(service, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "admin";
			}
		});
	}

	private static Store input(String code, String name) {
		Store store = new Store();
		store.setCode(code);
		store.setName(name);
		return store;
	}

	// --- Create and key ---

	@Test
	@DisplayName("Create generates a 43-character URL-safe key and stores only its SHA-256 hash")
	void createStoresOnlyTheHash() throws Exception {
		StoreWithKeyDTO created = service.create(input("RS01", "Store Sousse"));
		String key = created.getApiKey();

		assertTrue(key.matches("[A-Za-z0-9_-]{43}"), key);
		Store saved = table.get(created.getStore().getId());
		assertEquals(StoreService.sha256Hex(key), saved.getApiKeyHash());
		assertNotEquals(key, saved.getApiKeyHash());
		assertFalse(saved.toString().contains(key), "toString shows the key");
		assertFalse(saved.toString().contains(saved.getApiKeyHash()), "toString shows the hash");
		assertFalse(created.toString().contains(key), "DTO toString shows the key");
		assertNotEquals(key, service.create(input("RS02", "Store Sfax")).getApiKey(), "keys must differ");
	}

	@Test
	@DisplayName("Create: code trimmed and uppercase, kind OWN and active by default")
	void createDefaults() throws Exception {
		Store store = service.create(input("  rs01 ", " Store Sousse ")).getStore();
		assertEquals("RS01", store.getCode());
		assertEquals("Store Sousse", store.getName());
		assertEquals(StoreKind.OWN, store.getKind());
		assertTrue(store.getActive());
		assertNull(store.getLastContact());
		assertNull(store.getAppVersion());
	}

	@Test
	@DisplayName("Create ignores lastContact, appVersion and a hash sent by the client")
	void createIgnoresClientFields() throws Exception {
		Store input = input("RS01", "Store Sousse");
		input.setLastContact(LocalDateTime.now());
		input.setAppVersion("9.9.9");
		input.setApiKeyHash("client-hash");
		input.setKind(StoreKind.FRANCHISE);

		StoreWithKeyDTO created = service.create(input);
		Store saved = table.get(created.getStore().getId());
		assertNull(saved.getLastContact());
		assertNull(saved.getAppVersion());
		assertEquals(StoreService.sha256Hex(created.getApiKey()), saved.getApiKeyHash());
		assertEquals(StoreKind.FRANCHISE, saved.getKind());
	}

	@Test
	@DisplayName("Create needs a code and a name; a duplicate code is refused (trimmed, case-insensitive)")
	void createValidation() throws Exception {
		assertEquals(StoreService.CODE_REQUIRED,
				assertThrows(IllegalArgumentException.class, () -> service.create(input("  ", "Name"))).getMessage());
		assertEquals(StoreService.NAME_REQUIRED,
				assertThrows(IllegalArgumentException.class, () -> service.create(input("RS01", null))).getMessage());
		service.create(input("RS01", "Store Sousse"));
		IllegalStateException duplicate = assertThrows(IllegalStateException.class,
				() -> service.create(input(" rs01 ", "Other")));
		assertTrue(duplicate.getMessage().contains("RS01"), duplicate.getMessage());
		assertEquals(1, table.size());
	}

	// --- Key check (task 1.3) ---

	@Test
	@DisplayName("Key check: good key, bad key, inactive store, unknown code, missing key")
	void authenticate() throws Exception {
		String key = service.create(input("RS01", "Store Sousse")).getApiKey();

		assertTrue(service.authenticate("RS01", key).isPresent(), "good key");
		assertTrue(service.authenticate(" rs01 ", key).isPresent(), "code trimmed, case-insensitive");
		assertFalse(service.authenticate("RS01", key + "x").isPresent(), "bad key");
		assertFalse(service.authenticate("RS01", null).isPresent(), "missing key");
		assertFalse(service.authenticate("RS99", key).isPresent(), "unknown code");
		assertFalse(service.authenticate(null, key).isPresent(), "missing code");

		table.values().iterator().next().setActive(false);
		assertFalse(service.authenticate("RS01", key).isPresent(), "inactive store");
	}

	@Test
	@DisplayName("Key check reason (task 1.3): unknown store, wrong key, inactive store only with its right key")
	void checkReason() throws Exception {
		String key = service.create(input("RS01", "Store Sousse")).getApiKey();

		KeyCheck accepted = service.check(" rs01 ", key);
		assertEquals(KeyCheck.Outcome.ACCEPTED, accepted.getOutcome());
		assertTrue(accepted.isAccepted());
		assertEquals("RS01", accepted.getStore().getCode());

		assertRefused(KeyCheck.Outcome.UNKNOWN_STORE, service.check("RS99", key));
		assertRefused(KeyCheck.Outcome.UNKNOWN_STORE, service.check(null, key));
		assertRefused(KeyCheck.Outcome.WRONG_KEY, service.check("RS01", key + "x"));
		assertRefused(KeyCheck.Outcome.WRONG_KEY, service.check("RS01", null));

		table.values().iterator().next().setActive(false);
		assertRefused(KeyCheck.Outcome.INACTIVE_STORE, service.check("RS01", key));
		assertRefused(KeyCheck.Outcome.WRONG_KEY, service.check("RS01", key + "x"));
	}

	private static void assertRefused(KeyCheck.Outcome expected, KeyCheck check) {
		assertEquals(expected, check.getOutcome());
		assertFalse(check.isAccepted());
		assertNull(check.getStore());
	}

	@Test
	@DisplayName("Regenerate: a new key works, the old one stops working")
	void regenerateKey() throws Exception {
		StoreWithKeyDTO created = service.create(input("RS01", "Store Sousse"));
		String oldKey = created.getApiKey();

		String newKey = service.regenerateKey(created.getStore().getId()).get().getApiKey();

		assertNotEquals(oldKey, newKey);
		assertTrue(service.authenticate("RS01", newKey).isPresent());
		assertFalse(service.authenticate("RS01", oldKey).isPresent());
		assertFalse(service.regenerateKey(99L).isPresent());
	}

	// --- Update ---

	@Test
	@DisplayName("3.5.0, ticket templates step 5: \"Le headoffice gère les modèles de tickets\" off by default, set on create,"
			+ " changed by an update, kept by an update that does not send it")
	void managesTicketTemplates() throws Exception {
		Store created = service.create(input("RS01", "Store Sousse")).getStore();
		assertFalse(created.getManagesTicketTemplates());
		Store on = input("RS02", "Store Sfax");
		on.setManagesTicketTemplates(true);
		Long id = service.create(on).getStore().getId();
		assertTrue(table.get(id).getManagesTicketTemplates());
		assertTrue(service.update(id, input(null, "Store Sfax 2")).get().getManagesTicketTemplates(), "not sent: kept");
		Store off = input(null, "Store Sfax 2");
		off.setManagesTicketTemplates(false);
		assertFalse(service.update(id, off).get().getManagesTicketTemplates());
	}

	@Test
	@DisplayName("Update refuses a different code; the same code in another case or spacing is accepted")
	void codeCannotChange() throws Exception {
		Long id = service.create(input("RS01", "Store Sousse")).getStore().getId();

		assertEquals(StoreService.CODE_IS_FINAL,
				assertThrows(IllegalArgumentException.class, () -> service.update(id, input("RS02", "X"))).getMessage());
		assertEquals("RS01", table.get(id).getCode());
		assertEquals("Store Sousse 2", service.update(id, input(" rs01 ", "Store Sousse 2")).get().getName());
	}

	@Test
	@DisplayName("Update applies name, kind and active only; lastContact, appVersion and the hash are kept")
	void updateIgnoresClientFields() throws Exception {
		StoreWithKeyDTO created = service.create(input("RS01", "Store Sousse"));
		Long id = created.getStore().getId();
		LocalDateTime contact = LocalDateTime.of(2026, 10, 1, 9, 30);
		table.get(id).setLastContact(contact);
		table.get(id).setAppVersion("1.13.0");
		String hash = table.get(id).getApiKeyHash();

		Store input = input(null, "Store Sousse Centre");
		input.setKind(StoreKind.FRANCHISE);
		input.setActive(false);
		input.setLastContact(LocalDateTime.now());
		input.setAppVersion("0.0.1");
		input.setApiKeyHash("client-hash");
		Store updated = service.update(id, input).get();

		assertEquals("Store Sousse Centre", updated.getName());
		assertEquals(StoreKind.FRANCHISE, updated.getKind());
		assertFalse(updated.getActive());
		assertEquals(contact, updated.getLastContact());
		assertEquals("1.13.0", updated.getAppVersion());
		assertEquals(hash, updated.getApiKeyHash());
		assertFalse(service.authenticate("RS01", created.getApiKey()).isPresent(), "inactive now");
	}

	@Test
	@DisplayName("Update with only active=false keeps the name (deactivate action); unknown id gives empty")
	void partialUpdate() throws Exception {
		Long id = service.create(input("RS01", "Store Sousse")).getStore().getId();
		Store input = new Store();
		input.setActive(false);
		input.setKind(null);

		Store updated = service.update(id, input).get();

		assertEquals("Store Sousse", updated.getName());
		assertEquals(StoreKind.OWN, updated.getKind());
		assertFalse(updated.getActive());
		assertFalse(service.update(99L, input).isPresent());
	}

	// --- The conventions' "online only" switch (3.6.0, conventions step 6, S1) ---

	@Test
	@DisplayName("3.6.0, S1: convention_requires_online off by default, set on create and update; absent: kept")
	void conventionRequiresOnline() throws Exception {
		Store created = service.create(input("RS01", "Store Sousse")).getStore();
		assertFalse(created.getConventionRequiresOnline(), "off by default");
		Store on = input("RS02", "Store Tunis");
		on.setConventionRequiresOnline(true);
		assertTrue(service.create(on).getStore().getConventionRequiresOnline());
		Store strict = new Store();
		strict.setConventionRequiresOnline(true);
		assertTrue(service.update(created.getId(), strict).get().getConventionRequiresOnline());
		assertTrue(service.update(created.getId(), new Store()).get().getConventionRequiresOnline(), "kept when absent");
		assertFalse(service.update(created.getId(), new Store()).get().getRedeemRequiresOnline(), "loyalty's unchanged");
		strict.setConventionRequiresOnline(false);
		assertFalse(service.update(created.getId(), strict).get().getConventionRequiresOnline());
	}

	// --- Exchanges between stores (3.7.0, exchange step 2, part 2a) ---

	@Test
	@DisplayName("3.7.0, exchange 2a: foreign_returns off by default, set on create and update; absent: kept, others kept")
	void foreignReturns() throws Exception {
		Store created = service.create(input("RS01", "Store Sousse")).getStore();
		assertFalse(created.getForeignReturns(), "off by default");
		Store on = input("RS02", "Store Tunis");
		on.setForeignReturns(true);
		assertTrue(service.create(on).getStore().getForeignReturns());
		Store takesPart = new Store();
		takesPart.setForeignReturns(true);
		assertTrue(service.update(created.getId(), takesPart).get().getForeignReturns());
		Store kept = service.update(created.getId(), new Store()).get();
		assertTrue(kept.getForeignReturns(), "kept when absent");
		assertFalse(kept.getConventionRequiresOnline(), "the conventions' switch unchanged");
		takesPart.setForeignReturns(false);
		assertFalse(service.update(created.getId(), takesPart).get().getForeignReturns());
	}

	@Test
	@DisplayName("3.7.0, exchange 3a: foreign_vouchers off by default, set on create and update; absent: kept; independent")
	void foreignVouchers() throws Exception {
		Store created = service.create(input("RV01", "Store Sfax")).getStore();
		assertFalse(created.getForeignVouchers(), "off by default");
		Store on = input("RV02", "Store Bizerte");
		on.setForeignVouchers(true);
		Store createdOn = service.create(on).getStore();
		assertTrue(createdOn.getForeignVouchers());
		assertFalse(createdOn.getForeignReturns(), "the exchanges switch is another one");
		Store takesPart = new Store();
		takesPart.setForeignVouchers(true);
		assertTrue(service.update(created.getId(), takesPart).get().getForeignVouchers());
		Store kept = service.update(created.getId(), new Store()).get();
		assertTrue(kept.getForeignVouchers(), "kept when absent");
		assertFalse(kept.getForeignReturns(), "the exchanges switch unchanged");
		takesPart.setForeignVouchers(false);
		assertFalse(service.update(created.getId(), takesPart).get().getForeignVouchers());
	}

	// --- Loyalty rights (step 4) ---

	@Test
	@DisplayName("Step 4: loyalty rights false by default, set on create and update; an update without them keeps them")
	void loyaltyRights() throws Exception {
		Store created = service.create(input("RS01", "Store Sousse")).getStore();
		assertFalse(created.getCanEditMembers());
		assertFalse(created.getCanAdjustPoints());
		assertFalse(created.getRedeemRequiresOnline(), "step 5: lenient by default");
		Store strict = new Store();
		strict.setRedeemRequiresOnline(true);
		assertTrue(service.update(created.getId(), strict).get().getRedeemRequiresOnline());
		strict.setRedeemRequiresOnline(false);
		assertFalse(service.update(created.getId(), strict).get().getRedeemRequiresOnline());
		assertFalse(created.getEnrolRequiresOnline(), "enrol switch: off by default");
		Store enrol = new Store();
		enrol.setEnrolRequiresOnline(true);
		assertTrue(service.update(created.getId(), enrol).get().getEnrolRequiresOnline());
		assertFalse(service.update(created.getId(), new Store()).get().getRedeemRequiresOnline(), "others kept");
		assertTrue(service.update(created.getId(), new Store()).get().getEnrolRequiresOnline(), "kept when absent");

		Store rights = new Store();
		rights.setCanEditMembers(true);
		Store updated = service.update(created.getId(), rights).get();
		assertTrue(updated.getCanEditMembers());
		assertFalse(updated.getCanAdjustPoints());

		Store rename = new ObjectMapper().findAndRegisterModules().readValue("{\"name\":\"Sousse 2\"}", Store.class);
		updated = service.update(created.getId(), rename).get();
		assertEquals("Sousse 2", updated.getName());
		assertTrue(updated.getCanEditMembers(), "a PUT without the rights leaves them as they are");

		Store withRights = input("RS02", "Store Tunis");
		withRights.setCanAdjustPoints(true);
		assertTrue(service.create(withRights).getStore().getCanAdjustPoints());
		String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(updated);
		assertTrue(json.contains("\"canEditMembers\":true") && json.contains("\"canAdjustPoints\":false"), json);
	}

	@Test
	@DisplayName("Step 6: mayChangePrices and canPurchase false by default, set on create and update, kept when absent;"
			+ " a selling price list needs the price lists (none on a head office with an ERP)")
	void catalogueSettings() throws Exception {
		Store created = service.create(input("RS01", "Store Sousse")).getStore();
		assertFalse(created.getMayChangePrices());
		assertFalse(created.getCanPurchase());
		assertNull(created.getSellingPriceListId());
		Store prices = new Store();
		prices.setMayChangePrices(true);
		assertTrue(service.update(created.getId(), prices).get().getMayChangePrices());
		Store purchase = new Store();
		purchase.setCanPurchase(true);
		Store updated = service.update(created.getId(), purchase).get();
		assertTrue(updated.getCanPurchase());
		assertTrue(updated.getMayChangePrices(), "kept when absent");
		Store list = new Store();
		list.setSellingPriceListId(3L);
		assertNull(service.update(created.getId(), list).get().getSellingPriceListId(), "the generic PUT ignores the list");

		Store withList = input("RS02", "Store Tunis");
		withList.setSellingPriceListId(3L);
		assertThrows(IllegalArgumentException.class, () -> service.create(withList), "no price lists here");
		assertThrows(IllegalArgumentException.class, () -> service.setSellingPriceList(created.getId(), 3L));
		assertFalse(service.setSellingPriceList(999L, null).isPresent());
	}

	@Test
	@DisplayName("Step 4: the code HO is kept for the head office's loyalty cards (LYL-HO-...)")
	void headOfficeCodeReserved() {
		for (String code : new String[] { "HO", " ho " }) {
			IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
					() -> service.create(input(code, "Store")));
			assertEquals(StoreService.CODE_RESERVED, e.getMessage());
		}
		assertTrue(table.isEmpty());
	}

	// --- Delete ---

	@Test
	@DisplayName("Delete is allowed before the first contact and refused after it")
	void deleteRule() throws Exception {
		Long fresh = service.create(input("RS01", "Store Sousse")).getStore().getId();
		Long contacted = service.create(input("RS02", "Store Sfax")).getStore().getId();
		table.get(contacted).setLastContact(LocalDateTime.now());

		service.deleteById(fresh);
		assertFalse(table.containsKey(fresh));

		IllegalStateException e = assertThrows(IllegalStateException.class, () -> service.deleteById(contacted));
		assertEquals(StoreService.DELETE_AFTER_CONTACT, e.getMessage());
		assertTrue(table.containsKey(contacted));
	}

	// --- JSON (what the endpoints send and accept) ---

	@Test
	@DisplayName("JSON: the hash is never sent; lastContact, appVersion and the hash are never read from the client")
	void json() throws Exception {
		ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
		StoreWithKeyDTO created = service.create(input("RS01", "Store Sousse"));
		Store saved = table.get(created.getStore().getId());
		saved.setLastContact(LocalDateTime.of(2026, 10, 1, 9, 30));

		String sent = mapper.writeValueAsString(saved);
		assertFalse(sent.contains("apiKeyHash"), sent);
		assertFalse(sent.contains(saved.getApiKeyHash()), sent);
		assertTrue(sent.contains("\"lastContact\""), sent);
		assertTrue(mapper.writeValueAsString(created).contains("\"apiKey\":\"" + created.getApiKey() + "\""));

		Store received = mapper.readValue("{\"code\":\"RS09\",\"name\":\"N\",\"lastContact\":\"2026-10-01T09:30:00\","
				+ "\"appVersion\":\"9.9.9\",\"apiKeyHash\":\"client-hash\"}", Store.class);
		assertEquals("RS09", received.getCode());
		assertNull(received.getLastContact());
		assertNull(received.getAppVersion());
		assertNull(received.getApiKeyHash());
	}

	// --- Stubs ---

	// --- ERP customer number (invoices from the ERP) ---

	@Test
	@DisplayName("ERP customer number: trimmed, blank is none; another store with it at any case: 409 naming that store")
	void erpCustomerNoUnique() throws Exception {
		Store first = input("s1", "Store 1");
		first.setErpCustomerNo("  C-0001 ");
		Store saved = service.create(first).getStore();
		assertEquals("C-0001", saved.getErpCustomerNo());
		Store blank = input("s2", "Store 2");
		blank.setErpCustomerNo("   ");
		assertNull(service.create(blank).getStore().getErpCustomerNo(), "blank: none");
		Store none = input("s3", "Store 3");
		assertNull(service.create(none).getStore().getErpCustomerNo(), "two stores without one");

		Store twin = input("s4", "Store 4");
		twin.setErpCustomerNo("c-0001");
		IllegalStateException refused = assertThrows(IllegalStateException.class, () -> service.create(twin));
		assertEquals("The ERP customer number c-0001 is already the one of the store S1.", refused.getMessage());
		assertFalse(table.values().stream().anyMatch(s -> "S4".equals(s.getCode())), "not saved");

		Store tooLong = input("s5", "Store 5");
		tooLong.setErpCustomerNo(new String(new char[101]).replace('\0', 'x'));
		assertThrows(IllegalArgumentException.class, () -> service.create(tooLong));
	}

	@Test
	@DisplayName("ERP customer number on update: kept when not sent, its own number again accepted, another store's refused, blank clears")
	void erpCustomerNoUpdate() throws Exception {
		Store first = input("s1", "Store 1");
		first.setErpCustomerNo("C-0001");
		Long id1 = service.create(first).getStore().getId();
		Long id2 = service.create(input("s2", "Store 2")).getStore().getId();

		Store rename = new Store();
		rename.setName("Store one");
		assertEquals("C-0001", service.update(id1, rename).get().getErpCustomerNo(), "not sent: kept");
		Store same = new Store();
		same.setErpCustomerNo("c-0001 ");
		assertEquals("c-0001", service.update(id1, same).get().getErpCustomerNo(), "its own number at another case");

		Store taken = new Store();
		taken.setErpCustomerNo("C-0001");
		assertThrows(IllegalStateException.class, () -> service.update(id2, taken));
		assertNull(table.get(id2).getErpCustomerNo());

		Store clear = new Store();
		clear.setErpCustomerNo(" ");
		assertNull(service.update(id1, clear).get().getErpCustomerNo(), "blank clears");
		Store reuse = new Store();
		reuse.setErpCustomerNo("C-0001");
		assertEquals("C-0001", service.update(id2, reuse).get().getErpCustomerNo(), "free again");
	}

	private interface Handler {
		Object handle(String method, Object[] args);
	}

	private static final Object UNHANDLED = new Object();

	@SuppressWarnings("unchecked")
	private static <T> T stub(Class<T> type, Handler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
				case "hashCode": return System.identityHashCode(proxy);
				case "equals": return proxy == args[0];
				case "toString": return type.getSimpleName() + "Stub";
				default: break;
			}
			Object result = handler.handle(method.getName(), args == null ? new Object[0] : args);
			if (result == UNHANDLED) {
				throw new UnsupportedOperationException("Unexpected call: " + type.getSimpleName() + "." + method.getName());
			}
			return result;
		});
	}

	@org.junit.jupiter.api.Test
	@DisplayName("3.6.0, D4: a heartbeat whose version reaches 3.6.0 records the store's reserved promotions again, once;"
			+ " the same version again, or an older one, nothing")
	void versionReachingReservedPromotions() throws Exception {
		Store store = service.create(input("RS01", "Tunis")).getStore();
		HoPromotionService promotions = org.mockito.Mockito.mock(HoPromotionService.class);
		inject(service, StoreService.class, "hoPromotions",
				new org.springframework.beans.factory.support.StaticListableBeanFactory(
						java.util.Collections.singletonMap("promotions", promotions)).getBeanProvider(HoPromotionService.class));
		LocalDateTime now = LocalDateTime.now();

		service.recordContact(store.getId(), "3.5.0", now); // never reported before, older
		service.recordContact(store.getId(), "3.5.0", now);
		org.mockito.Mockito.verify(promotions, org.mockito.Mockito.never()).reservedForStore(store.getId());
		service.recordContact(store.getId(), "3.6.0", now); // reaches 3.6.0
		org.mockito.Mockito.verify(promotions, org.mockito.Mockito.times(1)).reservedForStore(store.getId());
		service.recordContact(store.getId(), "3.6.0", now);
		service.recordContact(store.getId(), "3.6.1", now);
		org.mockito.Mockito.verify(promotions, org.mockito.Mockito.times(1)).reservedForStore(store.getId());
		assertEquals("3.6.1", table.get(store.getId()).getAppVersion());

		Store fresh = service.create(input("RS02", "Sfax")).getStore();
		service.recordContact(fresh.getId(), "3.6.0", now); // its first heartbeat, already 3.6.0
		org.mockito.Mockito.verify(promotions, org.mockito.Mockito.times(1)).reservedForStore(fresh.getId());
	}

	@org.junit.jupiter.api.Test
	@DisplayName("3.10.0: a heartbeat whose version reaches 3.10.0 sends the loyalty programme again, once (3.9.1 is older,"
			+ " as numbers)")
	void versionReachingTheLevelKeys() throws Exception {
		Store store = service.create(input("RS01", "Tunis")).getStore();
		HoLoyaltyService loyalty = org.mockito.Mockito.mock(HoLoyaltyService.class);
		inject(service, StoreService.class, "hoLoyalty",
				new org.springframework.beans.factory.support.StaticListableBeanFactory(
						java.util.Collections.singletonMap("loyalty", loyalty)).getBeanProvider(HoLoyaltyService.class));
		LocalDateTime now = LocalDateTime.now();
		service.recordContact(store.getId(), "3.9.1", now);
		org.mockito.Mockito.verify(loyalty, org.mockito.Mockito.never()).levelKeysForStore(store.getId());
		service.recordContact(store.getId(), "3.10.0", now);
		service.recordContact(store.getId(), "3.10.0", now);
		service.recordContact(store.getId(), "3.10.1", now);
		org.mockito.Mockito.verify(loyalty, org.mockito.Mockito.times(1)).levelKeysForStore(store.getId());
		// 3.11.0: the same for the card number setting
		org.mockito.Mockito.verify(loyalty, org.mockito.Mockito.never()).cardSettingForStore(store.getId());
		service.recordContact(store.getId(), "3.11.0", now);
		service.recordContact(store.getId(), "3.11.0", now);
		org.mockito.Mockito.verify(loyalty, org.mockito.Mockito.times(1)).cardSettingForStore(store.getId());
		org.mockito.Mockito.verify(loyalty, org.mockito.Mockito.times(1)).levelKeysForStore(store.getId());
	}

	@org.junit.jupiter.api.Test
	@DisplayName("3.10.0, B5: the loyalty switch of a heartbeat saved with the contact, kept when a heartbeat does not say it;"
			+ " never in the JSON; ho_store.loyalty_enabled as db/3.10.0/update.sql adds it, guarded")
	void loyaltyEnabledReported() throws Exception {
		Store store = service.create(input("RS01", "Tunis")).getStore();
		com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO heartbeat =
				new com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO("3.10.0",
						java.util.Collections.singletonMap("LOYALTY", "HEAD_OFFICE"), java.util.Collections.emptyList());
		service.recordContact(store.getId(), heartbeat, LocalDateTime.now());
		org.junit.jupiter.api.Assertions.assertNull(table.get(store.getId()).getLoyaltyEnabled(), "never said: unknown");
		heartbeat.setLoyaltyEnabled(true);
		service.recordContact(store.getId(), heartbeat, LocalDateTime.now());
		heartbeat.setLoyaltyEnabled(null);
		service.recordContact(store.getId(), heartbeat, LocalDateTime.now());
		assertEquals(Boolean.TRUE, table.get(store.getId()).getLoyaltyEnabled());
		org.junit.jupiter.api.Assertions.assertFalse(new com.fasterxml.jackson.databind.ObjectMapper()
				.findAndRegisterModules().valueToTree(table.get(store.getId())).has("loyaltyEnabled"));

		assertEquals("loyalty_enabled", Store.class.getDeclaredField("loyaltyEnabled")
				.getAnnotation(javax.persistence.Column.class).name());
		try (java.io.InputStream in = getClass().getResourceAsStream("/db/3.10.0/update.sql")) {
			String script = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).replaceAll("\\s+", " ");
			String statement = "IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'loyalty_enabled')"
					+ " IS NULL alter table ho_store add loyalty_enabled bit;";
			org.junit.jupiter.api.Assertions.assertTrue(script.contains(statement), statement);
		}
	}

	@Test
	@DisplayName("3.11.0 (ZEN): promotionExtraIgnored in the store's JSON: its promotions the head office's and a version before"
			+ " 3.11.0; false for its own promotions, a store never heard; not read from a client")
	void promotionExtraIgnored() throws Exception {
		com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper()
				.findAndRegisterModules();
		String[][] cases = { { "3.10.0", "HEAD_OFFICE", "true" }, { "3.9.1", "HEAD_OFFICE", "true" },
				{ "3.11.0", "HEAD_OFFICE", "false" }, { "3.11.1", "HEAD_OFFICE", "false" }, { "4.0.0", "HEAD_OFFICE", "false" },
				{ "3.10.0", "LOCAL", "false" }, { "3.10.0", null, "false" }, { null, "HEAD_OFFICE", "false" } };
		for (String[] one : cases) {
			Store store = new Store();
			store.setAppVersion(one[0]);
			store.setOwnerPromotions(one[1]);
			com.fasterxml.jackson.databind.JsonNode node = json.readTree(json.writeValueAsString(store));
			assertEquals(one[2], node.get("promotionExtraIgnored").asText(), java.util.Arrays.toString(one));
		}
		assertFalse(json.readValue("{\"promotionExtraIgnored\":true}", Store.class).isPromotionExtraIgnored());
	}

	@Test
	@DisplayName("3.10.0: the store's address: trimmed, kept when not sent, cleared by a blank; only http or https, refused"
			+ " before anything is saved")
	void webAddress() throws Exception {
		Store typed = input("RS01", "Tunis");
		typed.setWebAddress("  http://192.168.1.20:444/ ");
		Store saved = service.create(typed).getStore();
		assertEquals("http://192.168.1.20:444/", saved.getWebAddress());
		assertNull(service.create(input("RS02", "Franchise")).getStore().getWebAddress(), "optional");

		Store rename = new Store();
		rename.setName("Tunis centre");
		assertEquals("http://192.168.1.20:444/", service.update(saved.getId(), rename).get().getWebAddress(), "not sent: kept");

		for (String bad : new String[] { "192.168.1.20:444", "ftp://store", "javascript:alert(1)", "file:///c:/x", "http://",
				"http:///x", "https://:444", "http://store:abc", "http://my store", "http://store/a b",
				"http://admin:secret@store", "store http://x", "http://store\nhttp://x" }) {
			Store wrong = new Store();
			wrong.setName("Not saved");
			wrong.setWebAddress(bad);
			assertEquals(StoreService.WEB_ADDRESS_INVALID,
					assertThrows(IllegalArgumentException.class, () -> service.update(saved.getId(), wrong), bad).getMessage());
			assertEquals("http://192.168.1.20:444/", table.get(saved.getId()).getWebAddress());
		}
		Store refused = input("RS03", "Refused");
		refused.setWebAddress("rs03.local");
		assertThrows(IllegalArgumentException.class, () -> service.create(refused));
		assertEquals(2, table.size(), "nothing created");
		assertThrows(IllegalArgumentException.class,
				() -> StoreService.webAddress("http://store/" + new String(new char[255]).replace('\0', 'x')));

		for (String good : new String[] { "HTTPS://Magasin.zen.tn", "http://127.0.0.1:8082", "http://PC_CAISSE1:40/zs?a=b#c",
				"http://[fe80::1]:444/" }) {
			Store change = new Store();
			change.setWebAddress(good);
			assertEquals(good, service.update(saved.getId(), change).get().getWebAddress());
		}
		Store clear = new Store();
		clear.setWebAddress("  ");
		assertNull(service.update(saved.getId(), clear).get().getWebAddress(), "blank clears");
	}

	@Test
	@DisplayName("3.10.0: ho_store.web_address as db/3.10.0/update.sql adds it, guarded")
	void webAddressColumn() throws Exception {
		javax.persistence.Column column = Store.class.getDeclaredField("webAddress")
				.getAnnotation(javax.persistence.Column.class);
		assertEquals("web_address", column.name());
		try (java.io.InputStream in = getClass().getResourceAsStream("/db/3.10.0/update.sql")) {
			String script = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).replaceAll("\\s+", " ");
			String statement = "IF OBJECT_ID(N'ho_store', N'U') IS NOT NULL AND COL_LENGTH(N'ho_store', N'web_address')"
					+ " IS NULL alter table ho_store add web_address varchar(" + column.length() + ");";
			assertTrue(script.contains(statement), statement);
		}
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
