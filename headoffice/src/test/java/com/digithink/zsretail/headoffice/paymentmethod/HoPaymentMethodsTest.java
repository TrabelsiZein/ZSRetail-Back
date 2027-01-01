package com.digithink.zsretail.headoffice.paymentmethod;

import static com.digithink.zsretail.headoffice.paymentmethod.HoPaymentBed.reason;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.service.PaymentMethodOldCodes;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.HoConventionPaymentMethodSource;
import com.fasterxml.jackson.databind.JsonNode;

/** 3.12.0: the payment methods changed at the head office, through the API of the page, on a real database. */
class HoPaymentMethodsTest {

	private HoPaymentBed bed;

	@BeforeEach
	void setUp() {
		bed = new HoPaymentBed("ho_payment_rules").usual();
	}

	@AfterEach
	void tearDown() {
		bed.close();
	}

	@Test
	@DisplayName("The cash and the return voucher cannot be switched off; another fixed method can")
	void alwaysActive() {
		for (String code : Arrays.asList("CLIENT_ESPECES", "RETURN_VOUCHER")) {
			PaymentMethod sent = bed.sent(code);
			sent.setActive(false);
			ResponseEntity<?> answer = bed.update(sent);
			assertEquals(400, answer.getStatusCodeValue());
			assertEquals("ALWAYS_ACTIVE", reason(answer));
			assertTrue(bed.sent(code).getActive());
		}
		PaymentMethod cheque = bed.sent("CLIENT_CHEQUE");
		cheque.setActive(false);
		assertEquals(200, bed.update(cheque).getStatusCodeValue());
		assertFalse(bed.sent("CLIENT_CHEQUE").getActive());
	}

	@Test
	@DisplayName("Once the list is validated, an added method keeps its behaviour; its other fields change")
	void addedMethodFixed() {
		bed.lists.validate("Zein");
		PaymentMethod behaviour = bed.sent("TR");
		behaviour.setBehaviour(PaymentMethodBehaviour.AMOUNT);
		assertEquals("BEHAVIOUR_LOCKED", reason(bed.update(behaviour)));
		assertEquals(Collections.singletonMap("locked", true),
				bed.api.behaviourLocked(bed.sent("TR").getId()).getBody());
		PaymentMethod name = bed.sent("TR");
		name.setName("Tickets");
		assertEquals(200, bed.update(name).getStatusCodeValue());
		assertEquals("Tickets", bed.sent("TR").getName());
	}

	@Test
	@DisplayName("Before the first validation, an added method's code (once confirmed, the conventions following) and behaviour can be corrected")
	void addedMethodCorrectedBeforeValidation() {
		bed.convention("CNAM", "TR", "CLIENT_CHEQUE");
		assertEquals(Collections.singletonMap("locked", false), bed.api.behaviourLocked(bed.sent("TR").getId()).getBody());
		PaymentMethod code = bed.sent("TR");
		code.setCode("TICKETS");
		ResponseEntity<?> unconfirmed = bed.update(code);
		assertEquals(409, unconfirmed.getStatusCodeValue());
		assertEquals("CODE_CHANGE_UNCONFIRMED", reason(unconfirmed));
		assertTrue(bed.methods.findByCode("TR").isPresent(), "nothing written");
		ResponseEntity<?> renamed = bed.rename("TR", "TICKETS");
		assertEquals(200, renamed.getStatusCodeValue());
		assertEquals(1, ((JsonNode) renamed.getBody()).get("conventionsChanged").asInt());
		assertEquals(Arrays.asList("CLIENT_CHEQUE", "TICKETS"), accepted("CNAM"));

		PaymentMethodBehaviour wanted = bed.sent("TICKETS").getBehaviour() == PaymentMethodBehaviour.SCANNED_TICKETS
				? PaymentMethodBehaviour.AMOUNT : PaymentMethodBehaviour.SCANNED_TICKETS;
		PaymentMethod behaviour = bed.sent("TICKETS");
		behaviour.setBehaviour(wanted);
		assertEquals(200, bed.update(behaviour).getStatusCodeValue());
		assertEquals(wanted, bed.sent("TICKETS").getBehaviour());

		bed.lists.validate("Zein");
		assertEquals(Collections.singletonMap("locked", true),
				bed.api.behaviourLocked(bed.sent("TICKETS").getId()).getBody());
	}

	@Test
	@DisplayName("3.14.0: after the validation too an added method's code changes once confirmed: the conventions follow, its old codes are"
			+ " kept in order; it takes one back")
	void addedMethodsCodeAfterTheValidation() {
		bed.convention("CNAM", "TR");
		bed.lists.validate("Zein");
		PaymentMethod code = bed.sent("TR");
		code.setCode("TICKETS");
		ResponseEntity<?> unconfirmed = bed.update(code);
		assertEquals(409, unconfirmed.getStatusCodeValue());
		assertEquals("{oldCode=TR, newCode=TICKETS, conventions=1}", details(unconfirmed));
		assertEquals(Collections.emptyList(), old("TR"), "nothing written");

		ResponseEntity<?> renamed = bed.rename("TR", "TICKETS");
		assertEquals(200, renamed.getStatusCodeValue());
		assertFalse(((JsonNode) renamed.getBody()).has("oldCodes"), "not in the API");
		assertEquals(Arrays.asList("TICKETS"), accepted("CNAM"));
		assertEquals(Arrays.asList("TR"), old("TICKETS"));
		bed.rename("TICKETS", "RESTO");
		assertEquals(Arrays.asList("TR", "TICKETS"), old("RESTO"));
		PaymentMethod name = bed.sent("RESTO");
		name.setName("Resto");
		name.setOldCodes(null); // what the page sends back
		assertEquals(200, bed.update(name).getStatusCodeValue());
		assertEquals(Arrays.asList("TR", "TICKETS"), old("RESTO"), "another change keeps them");

		assertEquals(200, bed.rename("RESTO", "TR").getStatusCodeValue(), "its own code of before");
		assertEquals(Arrays.asList("TICKETS", "RESTO"), old("TR"));
		assertEquals(Arrays.asList("TR"), accepted("CNAM"));
		assertEquals(200, bed.rename("TR", "tr").getStatusCodeValue());
		assertEquals(Arrays.asList("TICKETS", "RESTO"), old("tr"), "another writing of the same code is no old code");
	}

	@Test
	@DisplayName("3.14.0: a fixed method's old code is kept here but never sent nor reserved: the stores find the method by its type")
	void fixedMethodsOldCode() {
		bed.lists.validate("Zein");
		bed.rename("CLIENT_CHEQUE", "CHQ");
		assertEquals(Arrays.asList("CLIENT_CHEQUE"), old("CHQ"));
		assertFalse(bed.lists.content().toString().contains("oldCodes=[CLIENT_CHEQUE"), "not in the list for the stores");
		assertEquals(200, bed.rename("TR", "CLIENT_CHEQUE").getStatusCodeValue(), "so its code of before is free");
		assertEquals(Collections.emptyList(), old("CHQ"));
		assertEquals(Arrays.asList("TR"), old("CLIENT_CHEQUE"));
	}

	@Test
	@DisplayName("3.14.0: while an active store manages its own methods, a convention keeps the old code beside the new one, of a fixed"
			+ " method and of an added one; without such a store the new one replaces it")
	void conventionKeepsBothCodes() {
		store("M1", "3.14.0", "HEAD_OFFICE", "HEAD_OFFICE", true);
		store("M5", "3.14.0", "LOCAL", "HEAD_OFFICE", true);
		bed.lists.validate("Zein");
		bed.convention("CNAM", "TR", "CLIENT_CHEQUE");
		bed.convention("STEG", "CLIENT_ESPECES");
		assertEquals(1, ((JsonNode) bed.rename("CLIENT_CHEQUE", "CHQ").getBody()).get("conventionsChanged").asInt());
		bed.rename("TR", "RESTO");
		assertEquals(Arrays.asList("CHQ", "CLIENT_CHEQUE", "RESTO", "TR"), accepted("CNAM"));
		assertEquals(Arrays.asList("CLIENT_ESPECES"), accepted("STEG"));
		bed.rename("RESTO", "TICKETS");
		assertEquals(Arrays.asList("CHQ", "CLIENT_CHEQUE", "RESTO", "TICKETS", "TR"), accepted("CNAM"), "a second change keeps them all");
		bed.rename("TICKETS", "tickets");
		assertEquals(Arrays.asList("CHQ", "CLIENT_CHEQUE", "RESTO", "tickets", "TR"), accepted("CNAM").stream()
				.sorted(String.CASE_INSENSITIVE_ORDER).collect(java.util.stream.Collectors.toList()), "another writing is no second code");

		bed.jdbc.update("update ho_store set active = false where code = 'M5'");
		bed.rename("CLIENT_ESPECES", "ESPECES");
		assertEquals(Arrays.asList("ESPECES"), accepted("STEG"), "only stores that follow: the old code says nothing any more");
	}

	@Test
	@DisplayName("3.14.0: an old code that another method takes is never kept: two codes exchanged, a code taken later, a method created with it")
	void oldCodeTakenLeavesTheConventions() {
		store("M5", "3.14.0", "LOCAL", "HEAD_OFFICE", true);
		bed.convention("CHEQUES", "CLIENT_CHEQUE");
		bed.convention("CASH", "CLIENT_ESPECES");
		bed.rename("CLIENT_CHEQUE", "TMP");
		assertEquals(Arrays.asList("CLIENT_CHEQUE", "TMP"), accepted("CHEQUES"));
		bed.rename("CLIENT_ESPECES", "CLIENT_CHEQUE");
		assertEquals(Arrays.asList("TMP"), accepted("CHEQUES"), "CLIENT_CHEQUE is the cash now");
		assertEquals(Arrays.asList("CLIENT_CHEQUE", "CLIENT_ESPECES"), accepted("CASH"));
		bed.rename("TMP", "CLIENT_ESPECES");
		assertEquals(Arrays.asList("CLIENT_ESPECES", "TMP"), accepted("CHEQUES"));
		assertEquals(Arrays.asList("CLIENT_CHEQUE"), accepted("CASH"));

		PaymentMethod created = new PaymentMethod();
		created.setCode("tmp");
		created.setName("Autre");
		assertEquals(201, bed.api.create(created).getStatusCodeValue());
		assertEquals(Arrays.asList("CLIENT_ESPECES"), accepted("CHEQUES"), "a method created with the old code");
	}

	@Test
	@DisplayName("3.14.0: a convention left with the old code alone gets the present one when another method takes it: never empty, which"
			+ " would accept every method")
	void onlyTheOldCodeLeft() {
		store("M5", "3.14.0", "LOCAL", "HEAD_OFFICE", true);
		bed.rename("CLIENT_CHEQUE", "CHQ");
		bed.convention("VIEUX", "CLIENT_CHEQUE");
		bed.rename("TR", "CLIENT_CHEQUE");
		assertEquals(Arrays.asList("CHQ"), accepted("VIEUX"));
	}

	@Test
	@DisplayName("3.14.0: after the validation an old code is refused to another method, new or not, with the name of the method that had it")
	void oldCodeOfAnother() {
		bed.method("KDO", "Chèque cadeau", null, null);
		bed.lists.validate("Zein");
		bed.rename("TR", "TICKETS");
		for (String code : Arrays.asList("KDO", "CLIENT_CHEQUE")) {
			ResponseEntity<?> refused = bed.rename(code, "tr");
			assertEquals(400, refused.getStatusCodeValue());
			assertEquals("OLD_CODE", reason(refused));
			assertEquals("{code=tr, name=Ticket restaurant}", details(refused));
		}
		PaymentMethod created = new PaymentMethod();
		created.setCode("TR");
		created.setName("Autre");
		assertEquals("OLD_CODE", reason(bed.api.create(created)));
		assertEquals(5, bed.methods.count());
		assertEquals(Arrays.asList("TR"), old("TICKETS"));
	}

	@Test
	@DisplayName("3.14.0: before the validation the old code is kept but not reserved: another method that takes it, new or not, takes it away")
	void oldCodeBeforeTheValidation() {
		bed.rename("TR", "TICKETS");
		assertEquals(Arrays.asList("TR"), old("TICKETS"));
		PaymentMethod created = new PaymentMethod();
		created.setCode("TR");
		created.setName("Autre");
		assertEquals(201, bed.api.create(created).getStatusCodeValue());
		assertEquals(Collections.emptyList(), old("TICKETS"));
		bed.rename("TICKETS", "RESTO");
		assertEquals(Arrays.asList("TICKETS"), old("RESTO"));
		assertEquals(200, bed.rename("CLIENT_CHEQUE", "TICKETS").getStatusCodeValue());
		assertEquals(Collections.emptyList(), old("RESTO"));
	}

	@Test
	@DisplayName("3.14.0: the confirmation names the stores that do not know old codes, and those that manage their own methods, for which"
			+ " the conventions keep both codes")
	void storesOfTheConfirmation() {
		store("M1", "3.13.1", "HEAD_OFFICE", "HEAD_OFFICE", true);
		store("M2", "3.14.0", "HEAD_OFFICE", "HEAD_OFFICE", true);
		store("M3", "3.12.0", "HEAD_OFFICE", null, true);
		store("M4", "3.12.0", "HEAD_OFFICE", "HEAD_OFFICE", false);
		store("M5", "3.14.0", "LOCAL", "HEAD_OFFICE", true);
		store("M6", "3.11.0", null, "HEAD_OFFICE", true);
		store("M7", "3.14.0", "LOCAL", "LOCAL", true);
		bed.store("M8"); // never called: nothing is known of it

		PaymentMethod code = bed.sent("TR");
		code.setCode("TICKETS");
		assertEquals("{oldCode=TR, newCode=TICKETS, conventions=0, olderStores=M1 · Store M1, M3 · Store M3}",
				details(bed.update(code)), "before the validation too; no convention follows");
		bed.lists.validate("Zein");
		bed.convention("CNAM", "TR", "CLIENT_CHEQUE");
		code = bed.sent("TR");
		code.setCode("TICKETS");
		assertEquals("{oldCode=TR, newCode=TICKETS, conventions=1, olderStores=M1 · Store M1, M3 · Store M3, ownStores=M5 · Store M5,"
				+ " M6 · Store M6, M7 · Store M7}", details(bed.update(code)));
		code = bed.sent("CLIENT_CHEQUE");
		code.setCode("CHQ");
		assertEquals("{oldCode=CLIENT_CHEQUE, newCode=CHQ, conventions=1, ownStores=M5 · Store M5, M6 · Store M6, M7 · Store M7}",
				details(bed.update(code)), "a fixed method: every store finds it by its type");
		code = bed.sent("TR");
		code.setCode("tr");
		assertEquals("{oldCode=TR, newCode=tr, conventions=1}", details(bed.update(code)), "the same code for every store");
		assertEquals(200, bed.rename("TR", "TICKETS").getStatusCodeValue(), "a warning, no refusal");

		HoConventionPaymentMethodSource source = new HoConventionPaymentMethodSource(bed.jdbc, bed.context.getBean(StoreRepository.class));
		assertTrue(source.storesWithOwnMethods());
		bed.jdbc.update("update ho_store set active = false where code in ('M5', 'M6', 'M7')");
		assertFalse(source.storesWithOwnMethods(), "the one that never called does not count");
	}

	private void store(String code, String version, String paymentMethods, String promotions, boolean active) {
		Store store = bed.store(code);
		store.setAppVersion(version);
		store.setOwnerPaymentMethods(paymentMethods);
		store.setOwnerPromotions(promotions);
		store.setActive(active);
		store.setLastContact(LocalDateTime.now());
		bed.context.getBean(StoreRepository.class).save(store);
	}

	private List<String> old(String code) {
		return PaymentMethodOldCodes.of(bed.sent(code));
	}

	private static String details(ResponseEntity<?> answer) {
		return String.valueOf(((Map<?, ?>) answer.getBody()).get("details"));
	}

	@Test
	@DisplayName("3.14.0: a method used under its old code only is used: its behaviour stays, it is not deleted")
	void usedUnderItsOldCode() {
		bed.method("KDO", "Chèque cadeau", null, null);
		bed.received("KDO", "Chèque cadeau", "2026-12-01");
		bed.rename("KDO", "CADEAU");
		assertEquals("IN_USE", reason(bed.api.deleteById(bed.sent("CADEAU").getId())));
		PaymentMethod behaviour = bed.sent("CADEAU");
		behaviour.setBehaviour(PaymentMethodBehaviour.SCANNED_TICKETS);
		assertEquals("BEHAVIOUR_LOCKED", reason(bed.update(behaviour)));
	}

	@Test
	@DisplayName("Before the validation too, the behaviour of a method that has tickets or payments stays, as on a store")
	void behaviourWithUses() throws Exception {
		PaymentMethod scanned = bed.sent("TR");
		scanned.setBehaviour(PaymentMethodBehaviour.SCANNED_TICKETS);
		bed.update(scanned);
		assertEquals(201, bed.ticket("TR", "Sodexo", "52").getStatusCodeValue());
		PaymentMethod back = bed.sent("TR");
		back.setBehaviour(PaymentMethodBehaviour.AMOUNT);
		assertEquals("BEHAVIOUR_LOCKED", reason(bed.update(back)));
	}

	@Test
	@DisplayName("A fixed method's code: 409 with the number of conventions until confirmed, then the conventions follow and the answer counts them")
	void codeChangeConfirmed() {
		bed.convention("CNAM", "client_especes", "CLIENT_CHEQUE");
		bed.convention("STEG", "CLIENT_CHEQUE");
		bed.convention("TOUS");
		PaymentMethod sent = bed.sent("CLIENT_ESPECES");
		sent.setCode("ENCAISS-ESPECE");
		ResponseEntity<?> refused = bed.update(sent);
		assertEquals(409, refused.getStatusCodeValue());
		assertEquals("CODE_CHANGE_UNCONFIRMED", reason(refused));
		Map<?, ?> details = (Map<?, ?>) ((Map<?, ?>) refused.getBody()).get("details");
		assertEquals("1", details.get("conventions"));
		assertEquals("CLIENT_ESPECES", details.get("oldCode"));
		assertEquals("ENCAISS-ESPECE", details.get("newCode"));
		assertTrue(bed.methods.findByCode("ENCAISS-ESPECE").isPresent() == false, "nothing written");

		ResponseEntity<?> saved = bed.rename("CLIENT_ESPECES", "ENCAISS-ESPECE");
		assertEquals(200, saved.getStatusCodeValue());
		assertEquals(1, ((JsonNode) saved.getBody()).get("conventionsChanged").asInt());
		assertEquals("ENCAISS-ESPECE", ((JsonNode) saved.getBody()).get("code").asText());
		assertEquals(PaymentMethodType.CLIENT_ESPECES, bed.sent("ENCAISS-ESPECE").getType());
		assertEquals(Arrays.asList("CLIENT_CHEQUE", "ENCAISS-ESPECE"), accepted("CNAM"));
		assertEquals(Arrays.asList("CLIENT_CHEQUE"), accepted("STEG"));
		assertEquals(Collections.emptyList(), accepted("TOUS"));
		assertEquals(Arrays.asList("CONV:CNAM"), bed.jdbc.queryForList(
				"select record_code from ho_down_change where domain = 'CONVENTIONS'", String.class),
				"its stores receive the convention changed, and only it");
	}

	@Test
	@DisplayName("A code already taken: refused as before, nothing written, the conventions unchanged")
	void codeTaken() {
		bed.convention("CNAM", "CLIENT_ESPECES");
		assertEquals("CODE_TAKEN", reason(bed.rename("CLIENT_ESPECES", "CLIENT_CHEQUE")));
		assertEquals(Arrays.asList("CLIENT_ESPECES"), accepted("CNAM"));
		assertEquals(4, bed.methods.count());
	}

	@Test
	@DisplayName("A method used by a ticket received is never deleted; one never used is")
	void deletion() {
		bed.method("KDO", "Chèque cadeau", null, null);
		bed.received("KDO", "Chèque cadeau", "2026-12-01");
		ResponseEntity<?> used = bed.api.deleteById(bed.sent("KDO").getId());
		assertEquals(409, used.getStatusCodeValue());
		assertEquals("IN_USE", reason(used));
		assertEquals("FIXED_TYPE", reason(bed.api.deleteById(bed.sent("CLIENT_ESPECES").getId())));
		assertEquals(204, bed.api.deleteById(bed.sent("TR").getId()).getStatusCodeValue());
		assertFalse(bed.methods.findByCode("TR").isPresent());
	}

	@Test
	@DisplayName("Create, accepted tickets and settings: written through the same transaction; without the right 403")
	void otherWrites() throws Exception {
		PaymentMethod created = new PaymentMethod();
		created.setCode("FLOUCI");
		created.setName("Flouci");
		assertEquals(201, bed.api.create(created).getStatusCodeValue());
		assertNull(bed.sent("FLOUCI").getType());
		assertEquals(201, bed.ticket("TR", "Sodexo", "52").getStatusCodeValue());
		assertEquals("CODE_CONFLICT", reason(bed.ticket("TR", "Pluxee", "521")));
		assertEquals("HAS_TICKETS", reason(bed.api.deleteById(bed.sent("TR").getId())));
		assertEquals(200, bed.api.saveSettings(bed.sent("RETURN_VOUCHER").getId(),
				Collections.singletonMap("RETURN_VOUCHER_VALIDITY_DAYS", "30")).getStatusCodeValue());
		assertEquals("30", bed.settings.findByCode("RETURN_VOUCHER_VALIDITY_DAYS").get().getValeur());
		assertEquals("SETTING_INVALID", reason(bed.api.saveSettings(bed.sent("RETURN_VOUCHER").getId(),
				Collections.singletonMap("RETURN_VOUCHER_VALIDITY_DAYS", "un an"))));

		when(bed.users.currentUserHasPermission(PaymentMethodService.WRITE_PERMISSION)).thenReturn(false);
		assertEquals(403, bed.api.create(new PaymentMethod()).getStatusCodeValue());
		assertEquals(403, bed.tickets.list(bed.sent("TR").getId()).getStatusCodeValue());
		when(bed.users.currentUserHasPermission("read:admin-headoffice-payment-methods")).thenReturn(true);
		assertEquals(200, bed.tickets.list(bed.sent("TR").getId()).getStatusCodeValue(), "the read right of the head office page");
	}

	private List<String> accepted(String convention) {
		return bed.jdbc.queryForList("select payment_method_code from convention_payment_method where convention_id ="
				+ " (select id from convention where code = ?) order by payment_method_code", String.class, convention);
	}
}
