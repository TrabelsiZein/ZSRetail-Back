package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.paymentmethod.HoPaymentBed;
import com.digithink.zsretail.headoffice.paymentmethod.StorePaymentMethodsState;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, the two branches together: a store's heartbeat tells where it is with the head office's payment methods (and the codes
 * of its fixed methods) and the last change of the discounts per item it has. Both are saved from the same heartbeat, on the real
 * table; a store that tells one of them, or neither (older than 3.12.0), still works and loses nothing of what was known.
 */
class StoreHeartbeatPiecesTest {

	private static final LocalDateTime FIRST = LocalDateTime.parse("2026-12-25T09:00:00");

	private HoPaymentBed bed;
	private StoreService service;
	private StoreRepository rows;
	private TransactionTemplate transaction;
	private Long id;

	@BeforeEach
	void setUp() {
		bed = new HoPaymentBed("heartbeat_pieces");
		rows = bed.context.getBean(StoreRepository.class);
		service = new StoreService();
		Field field = ReflectionUtils.findField(StoreService.class, "storeRepository");
		ReflectionUtils.makeAccessible(field);
		ReflectionUtils.setField(field, service, rows);
		transaction = new TransactionTemplate(bed.context.getBean(PlatformTransactionManager.class));
		id = bed.store("S1").getId();
	}

	@AfterEach
	void tearDown() {
		bed.close();
	}

	/** The heartbeat as the store sends it: JSON, read by the head office. */
	private void heartbeat(String json, LocalDateTime when) throws Exception {
		HeadOfficeHeartbeatDTO body = new ObjectMapper().readValue(json, HeadOfficeHeartbeatDTO.class);
		transaction.execute(status -> {
			service.recordContact(id, body, when);
			return null;
		});
	}

	private Store row() {
		return rows.findById(id).get();
	}

	private static String owners(String paymentMethods) {
		Map<String, String> owners = new LinkedHashMap<>();
		owners.put("CATALOGUE", "HEAD_OFFICE");
		owners.put("PROMOTIONS", "HEAD_OFFICE");
		owners.put("PAYMENT_METHODS", paymentMethods);
		return owners.entrySet().stream().map(e -> "\"" + e.getKey() + "\":\"" + e.getValue() + "\"")
				.collect(java.util.stream.Collectors.joining(",", "{", "}"));
	}

	@Test
	@DisplayName("One heartbeat with both: the payment methods' version and codes, and the discounts' number with its date")
	void both() throws Exception {
		heartbeat("{\"appVersion\":\"3.12.0\",\"ownership\":" + owners("HEAD_OFFICE") + ",\"salesUpstreams\":[],"
				+ "\"paymentMethods\":{\"version\":\"a1b2c3d4e5f60718\",\"codes\":{\"CLIENT_ESPECES\":\"ESP\",\"CLIENT_CHEQUE\":\"CHQ\"}},"
				+ "\"itemDiscountsVersion\":12}", FIRST);
		Store store = row();
		assertEquals(FIRST, store.getLastContact());
		assertEquals("HEAD_OFFICE", store.getOwnerPaymentMethods());
		assertEquals("a1b2c3d4e5f60718", store.getPaymentMethodsVersion());
		assertEquals("{\"now\":{\"CLIENT_ESPECES\":\"ESP\",\"CLIENT_CHEQUE\":\"CHQ\"},\"before\":{}}", store.getPaymentMethodCodes());
		assertEquals(Long.valueOf(12), store.getItemDiscountsVersion());
		assertEquals(FIRST, store.getItemDiscountsReceivedAt());
		assertEquals(StorePaymentMethodsState.State.RECEIVED, StorePaymentMethodsState.of(store, "a1b2c3d4e5f60718").getState());

		// the next one: the same discounts (their date stays), a code replaced by the head office's list
		heartbeat("{\"appVersion\":\"3.12.0\",\"ownership\":" + owners("HEAD_OFFICE") + ",\"salesUpstreams\":[],"
				+ "\"paymentMethods\":{\"version\":\"a1b2c3d4e5f60718\",\"codes\":{\"CLIENT_ESPECES\":\"CLIENT_ESPECES\",\"CLIENT_CHEQUE\":\"CHQ\"}},"
				+ "\"itemDiscountsVersion\":12}", FIRST.plusMinutes(3));
		store = row();
		assertEquals(FIRST.plusMinutes(3), store.getLastContact());
		assertEquals(FIRST, store.getItemDiscountsReceivedAt(), "the date of the number, not of the contact");
		assertTrue(store.getPaymentMethodCodes().contains("\"before\":{\"CLIENT_ESPECES\":{\"code\":\"ESP\",\"at\":\"2026-12-25T09:03\"}}"),
				store.getPaymentMethodCodes());
	}

	@Test
	@DisplayName("A store that tells only one of the two, then a store older than 3.12.0 that tells neither: the heartbeat is saved,"
			+ " what was known of the other piece is kept")
	void oneOrNeither() throws Exception {
		// the payment methods only (a store whose promotions are its own has no discounts per item)
		heartbeat("{\"appVersion\":\"3.12.0\",\"ownership\":" + owners("HEAD_OFFICE") + ",\"salesUpstreams\":[],"
				+ "\"paymentMethods\":{\"version\":\"a1b2c3d4e5f60718\",\"codes\":{\"CLIENT_ESPECES\":\"ESP\"}}}", FIRST);
		assertNull(row().getItemDiscountsVersion(), "never said");
		assertEquals("a1b2c3d4e5f60718", row().getPaymentMethodsVersion());

		// the discounts only (a store that decides its payment methods itself)
		heartbeat("{\"appVersion\":\"3.12.0\",\"ownership\":" + owners("LOCAL") + ",\"salesUpstreams\":[],\"itemDiscountsVersion\":7}",
				FIRST.plusMinutes(3));
		Store store = row();
		assertEquals(Long.valueOf(7), store.getItemDiscountsVersion());
		assertEquals(FIRST.plusMinutes(3), store.getItemDiscountsReceivedAt());
		assertEquals("LOCAL", store.getOwnerPaymentMethods());
		assertNull(store.getPaymentMethodsVersion(), "it no longer follows: no version");
		assertEquals("{\"now\":{\"CLIENT_ESPECES\":\"ESP\"},\"before\":{}}", store.getPaymentMethodCodes(), "its codes kept, not shown");
		assertEquals(StorePaymentMethodsState.State.NOT_FOLLOWING, StorePaymentMethodsState.of(store, "a1b2c3d4e5f60718").getState());

		// older than 3.12.0: the version, its owners of before, nothing of the two
		heartbeat("{\"appVersion\":\"3.11.0\",\"ownership\":{\"CATALOGUE\":\"HEAD_OFFICE\",\"PROMOTIONS\":\"HEAD_OFFICE\"},"
				+ "\"salesUpstreams\":[],\"loyaltyEnabled\":true}", FIRST.plusMinutes(6));
		store = row();
		assertEquals(FIRST.plusMinutes(6), store.getLastContact());
		assertEquals("3.11.0", store.getAppVersion());
		assertNull(store.getOwnerPaymentMethods(), "unknown: shown as a version too old");
		assertEquals(StorePaymentMethodsState.State.TOO_OLD, StorePaymentMethodsState.of(store, "a1b2c3d4e5f60718").getState());
		assertEquals(Long.valueOf(7), store.getItemDiscountsVersion(), "a store that says nothing keeps its last number");
		assertEquals(FIRST.plusMinutes(3), store.getItemDiscountsReceivedAt());
		assertEquals("{\"now\":{\"CLIENT_ESPECES\":\"ESP\"},\"before\":{}}", store.getPaymentMethodCodes());

		// before task 3.6: the version only
		heartbeat("{\"appVersion\":\"2.2.2\"}", FIRST.plusMinutes(9));
		assertEquals("2.2.2", row().getAppVersion());
		assertEquals(FIRST.plusMinutes(9), row().getLastContact());
	}
}
