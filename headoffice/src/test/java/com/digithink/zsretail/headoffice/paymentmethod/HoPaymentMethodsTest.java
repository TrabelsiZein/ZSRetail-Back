package com.digithink.zsretail.headoffice.paymentmethod;

import static com.digithink.zsretail.headoffice.paymentmethod.HoPaymentBed.reason;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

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
import com.digithink.zsretail.core.service.PaymentMethodService;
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
	@DisplayName("Once the list is validated, an added method keeps its code and its behaviour; its other fields change")
	void addedMethodFixed() {
		bed.lists.validate("Zein");
		PaymentMethod code = bed.sent("TR");
		code.setCode("TICKETS");
		assertEquals("CODE_LOCKED", reason(bed.update(code)));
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
		assertEquals("CODE_LOCKED", reason(bed.rename("TICKETS", "TR")), "confirmed or not");
		assertEquals(Collections.singletonMap("locked", true),
				bed.api.behaviourLocked(bed.sent("TICKETS").getId()).getBody());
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
