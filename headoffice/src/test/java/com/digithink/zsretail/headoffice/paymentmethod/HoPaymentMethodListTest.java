package com.digithink.zsretail.headoffice.paymentmethod;

import static com.digithink.zsretail.headoffice.paymentmethod.HoPaymentBed.reason;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.headoffice.controller.HeadOfficeHeartbeatAPI;
import com.digithink.zsretail.headoffice.paymentmethod.HoReceivedPaymentCodes.Missing;
import com.digithink.zsretail.headoffice.service.StoreService;
import com.fasterxml.jackson.databind.JsonNode;

/** 3.12.0: the list sent to the stores: validated once, a new version at each change, the codes of the tickets it lacks. */
class HoPaymentMethodListTest {

	private HoPaymentBed bed;

	@BeforeEach
	void setUp() {
		bed = new HoPaymentBed("ho_payment_list").usual();
	}

	@AfterEach
	void tearDown() {
		bed.close();
	}

	@Test
	@DisplayName("Before the validation nothing is announced nor sent, whatever changes; after it the whole list is, in one record")
	void nothingBeforeTheValidation() throws Exception {
		bed.ticket("TR", "Sodexo", "52");
		bed.feed.initialise();
		assertNull(bed.lists.version());
		assertEquals(0, pull().getRecords().size());
		assertEquals(false, state().get("validated"));

		assertEquals(200, bed.list.validate().getStatusCodeValue());
		assertEquals(true, state().get("validated"));
		assertEquals("zen", state().get("validatedBy"));
		CopiesDownAnswerDTO page = pull();
		assertEquals(1, page.getRecords().size());
		JsonNode list = page.getRecords().get(0);
		assertEquals("ALL", list.get("code").asText());
		assertEquals(bed.lists.version(), list.get("version").asText());
		assertEquals(4, list.get("methods").size());
		assertEquals("3000", list.get("settings").get("PLAFOND_ESPECE").asText());
		assertEquals(4, list.get("settings").size());
		JsonNode scanned = list.get("methods").get(3);
		assertEquals("TR", scanned.get("code").asText());
		assertEquals("52", scanned.get("tickets").get(0).get("ticketCode").asText());
	}

	@Test
	@DisplayName("The validation needs an active cash and return voucher; a second one changes nothing")
	void validation() {
		bed.jdbc.update("update payment_method set active = false where code = 'RETURN_VOUCHER'");
		ResponseEntity<?> refused = bed.list.validate();
		assertEquals(409, refused.getStatusCodeValue());
		assertEquals("REQUIRED_METHOD", reason(refused));
		assertEquals(Collections.singletonMap("type", "RETURN_VOUCHER"), ((Map<?, ?>) refused.getBody()).get("details"));
		assertNull(bed.lists.version());

		bed.jdbc.update("update payment_method set active = true");
		bed.list.validate();
		LocalDateTime at = bed.lists.validated().get().getValidatedAt();
		when(bed.users.getCurrentUserName()).thenReturn("another");
		bed.list.validate();
		assertEquals("zen", bed.lists.validated().get().getValidatedBy());
		assertEquals(at, bed.lists.validated().get().getValidatedAt());
		assertEquals(1, changes());

		when(bed.users.currentUserHasPermission(any())).thenReturn(false);
		assertEquals(403, bed.list.validate().getStatusCodeValue());
		assertEquals(403, bed.list.state().getStatusCodeValue());
	}

	@Test
	@DisplayName("Each change of a method, a ticket or a setting is one new version; a save that changes nothing, a refusal and another setting are none")
	void oneChangeOneVersion() throws Exception {
		bed.list.validate();
		String first = bed.lists.version();
		PaymentMethod name = bed.sent("CLIENT_CHEQUE");
		bed.update(name);
		assertEquals(first, bed.lists.version(), "saved as it was");
		name = bed.sent("CLIENT_CHEQUE");
		name.setName("Chèque bancaire");
		bed.update(name);
		String second = bed.lists.version();
		assertNotEquals(first, second);
		assertEquals(2, changes());

		bed.ticket("TR", "Sodexo", "52");
		assertEquals(3, changes());
		bed.ticket("TR", "Sodexo", "52"); // refused: the code is taken
		assertEquals(3, changes());
		bed.api.saveSettings(bed.sent("CLIENT_ESPECES").getId(), Collections.singletonMap("PLAFOND_ESPECE", "1000"));
		assertEquals(4, changes(), "on the card of the method");
		general("RETURN_VOUCHER_VALIDITY_DAYS", "45");
		assertEquals(5, changes(), "in General setup");
		bed.setting("DEFAULT_LOCATION", "A", com.digithink.zsretail.core.model.enumeration.ConfigType.STRING);
		general("DEFAULT_LOCATION", "B");
		assertEquals(5, changes());

		// The same list again has the same version: a store that has it does nothing
		general("RETURN_VOUCHER_VALIDITY_DAYS", "90");
		bed.api.saveSettings(bed.sent("CLIENT_ESPECES").getId(), Collections.singletonMap("PLAFOND_ESPECE", "3000"));
		bed.tickets.delete(bed.sent("TR").getId(), bed.jdbc.queryForObject("select id from accepted_ticket", Long.class));
		assertEquals(second, bed.lists.version());
		assertEquals(bed.lists.version(), pull().getRecords().get(0).get("version").asText());
	}

	@Test
	@DisplayName("With the request's session open (as in the application): the version and the conventions see what was changed")
	void openSessionInView() {
		bed.convention("CNAM", "CLIENT_ESPECES");
		bed.list.validate();
		String before = bed.lists.version();
		EntityManagerFactory factory = bed.context.getBean(EntityManagerFactory.class);
		EntityManager session = factory.createEntityManager();
		TransactionSynchronizationManager.bindResource(factory, new EntityManagerHolder(session));
		try {
			PaymentMethod sent = new PaymentMethod();
			org.springframework.beans.BeanUtils.copyProperties(bed.sent("CLIENT_ESPECES"), sent);
			sent.setCode("ENCAISS-ESPECE");
			bed.request.setParameter("confirmCodeChange", "true");
			ResponseEntity<?> answer = bed.update(sent);
			assertEquals(200, answer.getStatusCodeValue());
			assertEquals(1, ((JsonNode) answer.getBody()).get("conventionsChanged").asInt());
		} finally {
			TransactionSynchronizationManager.unbindResource(factory);
			session.close();
		}
		assertNotEquals(before, bed.lists.version());
		assertTrue(bed.methods.findByCode("ENCAISS-ESPECE").isPresent());
	}

	@Test
	@DisplayName("A backup put back, or a table changed by a script: the start announces the content as it is, only when it differs")
	void restoredOrChangedByHand() {
		bed.list.validate();
		String version = bed.lists.version();
		bed.lists.initialise();
		assertEquals(1, changes());
		bed.jdbc.update("update payment_method set name = 'Cash' where code = 'CLIENT_ESPECES'");
		bed.lists.initialise();
		assertNotEquals(version, bed.lists.version());
		assertEquals(2, changes());
	}

	@Test
	@DisplayName("The heartbeat tells the version, or that they are not managed here, to a store that asks for the payment methods only;"
			+ " to another one, no field and no query")
	void announcement() {
		StoreService stores = mock(StoreService.class);
		HeadOfficeHeartbeatAPI heartbeat = new HeadOfficeHeartbeatAPI(stores);
		ReflectionTestUtils.setField(heartbeat, "paymentMethods", bed.lists);
		HeadOfficeHeartbeatDTO follows = new HeadOfficeHeartbeatDTO("3.12.0",
				Collections.singletonMap("PAYMENT_METHODS", "HEAD_OFFICE"), null);
		assertNull(heartbeat.heartbeat(bed.store("S1"), follows).getPaymentMethodsVersion(), "not validated");
		bed.list.validate();
		HeadOfficeHeartbeatAnswerDTO answer = heartbeat.heartbeat(bed.store("S1"), follows);
		assertEquals(bed.lists.version(), answer.getPaymentMethodsVersion());
		verify(stores, org.mockito.Mockito.times(2)).recordContact(any(), any(HeadOfficeHeartbeatDTO.class), any());

		assertNull(answer.getPaymentMethodsOff());
		ReflectionTestUtils.setField(heartbeat, "paymentMethods", null); // paymentmethod.enabled is not true: no such bean
		HeadOfficeHeartbeatAnswerDTO hidden = heartbeat.heartbeat(bed.store("S1"), follows);
		assertEquals(true, hidden.getPaymentMethodsOff());
		assertNull(hidden.getPaymentMethodsVersion(), "validated, and yet nothing is announced");

		ReflectionTestUtils.setField(heartbeat, "paymentMethods", bed.lists);
		bed.jdbc.execute("alter table ho_payment_method_list rename to gone");
		HeadOfficeHeartbeatAnswerDTO unread = heartbeat.heartbeat(bed.store("S1"), follows);
		assertEquals("S1", unread.getStoreCode(), "not read: the heartbeat works all the same");
		assertNull(unread.getPaymentMethodsVersion());
		assertNull(unread.getPaymentMethodsOff(), "it is not said to be off");
		bed.jdbc.execute("alter table gone rename to ho_payment_method_list");
		assertEquals(bed.lists.version(), heartbeat.heartbeat(bed.store("S1"), follows).getPaymentMethodsVersion());

		HoPaymentMethodLists unasked = mock(HoPaymentMethodLists.class);
		ReflectionTestUtils.setField(heartbeat, "paymentMethods", unasked);
		for (HeadOfficeHeartbeatDTO other : new HeadOfficeHeartbeatDTO[] { null, new HeadOfficeHeartbeatDTO("3.11.0"),
				new HeadOfficeHeartbeatDTO("3.11.0", Collections.singletonMap("PROMOTIONS", "HEAD_OFFICE"), null),
				new HeadOfficeHeartbeatDTO("3.12.0", Collections.singletonMap("PAYMENT_METHODS", "LOCAL"), null) }) {
			assertNull(heartbeat.heartbeat(bed.store("S1"), other).getPaymentMethodsVersion());
		}
		verifyNoInteractions(unasked);
	}

	@Test
	@DisplayName("The codes of the tickets received that the list does not have: their payments, last name and last date")
	void missingCodes() {
		assertTrue(missing().isEmpty());
		bed.received("CLIENT_ESPECES", "Espèces", "2026-12-20");
		bed.received("client_cheque", "Chèque", "2026-12-20");
		bed.received("ENCAISS-ESPECE", "Encaissement", "2026-11-02");
		bed.received("ENCAISS-ESPECE", "Espèces ZEN", "2026-12-15");
		bed.received("ENCAISS-ESPECE", "Espèces ZEN", "2026-12-14");
		bed.received("KDO", "Chèque cadeau", "2025-06-01");
		List<Missing> missing = missing();
		assertEquals(2, missing.size(), missing.toString());
		assertEquals(new Missing("ENCAISS-ESPECE", "Espèces ZEN", 3, LocalDateTime.parse("2026-12-15T10:00")), missing.get(0));
		assertEquals(new Missing("KDO", "Chèque cadeau", 1, LocalDateTime.parse("2025-06-01T10:00")), missing.get(1));
		bed.method("KDO", "Chèque cadeau", null, null);
		assertEquals(1, missing().size());
		assertNotNull(bed.sent("KDO"));
		assertFalse(missing().stream().anyMatch(code -> "KDO".equals(code.getCode())));
	}

	@Test
	@DisplayName("3.14.0: an old code is in the list with its method, absent without one; a ticket received with it is not missing")
	void oldCodesInTheList() {
		bed.list.validate();
		assertFalse(pull().getRecords().get(0).toString().contains("oldCodes"), "the same record, so the same version, as before 3.14.0");
		String version = bed.lists.version();
		bed.received("TR", "Ticket restaurant", "2026-12-01");
		bed.rename("TR", "TICKETS");
		bed.rename("TICKETS", "RESTO");
		assertNotEquals(version, bed.lists.version());
		JsonNode methods = pull().getRecords().get(0).get("methods");
		for (JsonNode method : methods) {
			assertEquals(method.get("code").asText().equals("RESTO") ? "[\"TR\",\"TICKETS\"]" : "null",
					String.valueOf(method.get("oldCodes")), method.get("code").asText());
		}
		assertTrue(missing().isEmpty());
	}

	@Test
	@DisplayName("3.14.0: before the validation, the methods the list has switched off and the stores use, with their payments, the old"
			+ " codes' included; after it none")
	void switchedOffButUsed() {
		bed.method("KDO", "Chèque cadeau", null, null);
		bed.received("TR", "Ticket restaurant", "2026-12-01");
		bed.received("TR", "Ticket restaurant", "2026-12-03");
		bed.rename("TR", "RESTO");
		bed.received("RESTO", "Ticket restaurant", "2026-12-02");
		bed.received("CLIENT_CHEQUE", "Chèque", "2026-12-02");
		assertEquals(Collections.emptyList(), state().get("switchedOff"));
		bed.jdbc.update("update payment_method set active = false where code in ('RESTO', 'KDO')");
		assertEquals(Collections.singletonList(new Missing("RESTO", "Ticket restaurant", 3, LocalDateTime.parse("2026-12-03T10:00"))),
				state().get("switchedOff"), "the gift cheque was never used");
		assertTrue(missing().isEmpty());
		bed.list.validate();
		assertEquals(Collections.emptyList(), state().get("switchedOff"));
	}

	@Test
	@DisplayName("Only the methods of the list: a fixed method not sent to the ERP keeps it, an empty column has the application's value")
	void emptyColumns() {
		bed.jdbc.update("update payment_method set send_to_erp = null, gives_loyalty_points = null, behaviour = null");
		for (com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Method method : bed.lists.content().getMethods()) {
			assertEquals(!PaymentMethodType.RETURN_VOUCHER.name().equals(method.getType()), method.isSendToErp());
			assertTrue(method.isGivesLoyaltyPoints());
			assertEquals("AMOUNT", method.getBehaviour());
		}
	}

	private CopiesDownAnswerDTO pull() {
		return bed.feed.pull(bed.store("S1"), "PAYMENT_METHODS", "", 100);
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> state() {
		return (Map<String, Object>) bed.list.state().getBody();
	}

	@SuppressWarnings("unchecked")
	private List<Missing> missing() {
		return (List<Missing>) state().get("missingCodes");
	}

	/** The number of the last change of the domain. */
	private long changes() {
		return bed.jdbc.queryForObject("select max(change_version) from ho_down_change where domain = 'PAYMENT_METHODS'",
				Long.class);
	}

	private void general(String code, String value) throws Exception {
		GeneralSetup sent = new GeneralSetup();
		sent.setValeur(value);
		bed.context.getBean(GeneralSetupService.class).updateFromAdmin(bed.settings.findByCode(code).get().getId(), sent, null);
	}
}
