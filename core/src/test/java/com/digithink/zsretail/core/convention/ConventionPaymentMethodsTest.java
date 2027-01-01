package com.digithink.zsretail.core.convention;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.controller.ConventionAPI;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.service.ConventionEvents;
import com.digithink.zsretail.core.convention.service.ConventionService;
import com.digithink.zsretail.core.link.dto.ConventionCopyDTO;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.service.PaymentMethodOldCodes;

/**
 * 3.6.0 (ZEN): a convention's accepted payment methods on the convention's side: the rule (ConventionPaymentMethods),
 * the save (trimmed, each code once, case ignored, the length; PUT replaces; empty: every method), the page's view, the
 * event, the copy down (a change is a copy to send), the query the till and the sale read, and the form's choices.
 */
class ConventionPaymentMethodsTest {

	private final ConventionTestBed bed = new ConventionTestBed();

	@AfterEach
	void close() {
		bed.close();
	}

	// ─── The rule ───────────────────────────────────────────────────

	@Test
	@DisplayName("Empty: every method; filled: its codes only, trimmed and case ignored")
	void accepts() {
		assertTrue(ConventionPaymentMethods.accepts(null, "ESP"));
		assertTrue(ConventionPaymentMethods.accepts(Collections.emptyList(), "ESP"));
		List<String> tpe = Arrays.asList("TPE", "Ticket-Resto");
		assertTrue(ConventionPaymentMethods.accepts(tpe, "TPE"));
		assertTrue(ConventionPaymentMethods.accepts(tpe, " tpe "));
		assertTrue(ConventionPaymentMethods.accepts(tpe, "TICKET-RESTO"));
		assertFalse(ConventionPaymentMethods.accepts(tpe, "ESP"));
		assertFalse(ConventionPaymentMethods.accepts(tpe, null), "a method without a code is not in a filled list");
	}

	@Test
	@DisplayName("Normalised: trimmed, the blanks dropped, each code once whatever its case (the first spelling), sorted")
	void normalise() {
		assertEquals(Arrays.asList("CHQ", "esp", "TPE"),
				ConventionPaymentMethods.normalise(Arrays.asList(" TPE ", "", null, "esp", "ESP", "CHQ", "tpe")));
		assertEquals(Collections.emptyList(), ConventionPaymentMethods.normalise(null));
	}

	// ─── The save, the view, the event, the copy ────────────────────

	@Test
	@DisplayName("Created with its methods: kept normalised, shown sorted, said in the event; without: empty (every method)")
	void created() {
		ConventionService.Form f = ConventionTestBed.form("MIN");
		f.acceptedPaymentMethodCodes = Arrays.asList(" TPE", "ESP", "tpe", " ");
		long id = bed.create(f);
		assertEquals(Arrays.asList("ESP", "TPE"), bed.tx(() -> bed.service.get(id)).get("acceptedPaymentMethodCodes"));
		assertEquals(Arrays.asList("ESP", "TPE"), ConventionPaymentMethods.sorted(bed.row(id).getAcceptedPaymentMethodCodes()));
		assertTrue(bed.log.only("CONVENTION_CREATED").getDetails().contains("Modes de paiement acceptés ESP, TPE"),
				bed.log.only("CONVENTION_CREATED").getDetails());

		long other = bed.create(ConventionTestBed.form("BANQUE"));
		assertEquals(Collections.emptyList(), bed.tx(() -> bed.service.get(other)).get("acceptedPaymentMethodCodes"));
		assertEquals(Collections.emptyList(), bed.conventions.findAcceptedPaymentMethodCodes(other));
	}

	@Test
	@DisplayName("Changed by the form (PUT replaces the list): the event says before and after; emptied: every method again")
	void updated() {
		ConventionService.Form f = ConventionTestBed.form("MIN");
		f.acceptedPaymentMethodCodes = Collections.singletonList("TPE");
		long id = bed.create(f);
		f.acceptedPaymentMethodCodes = Arrays.asList("TPE", "CHQ");
		bed.tx(() -> bed.service.update(id, f, "manager"));
		List<String> read = new ArrayList<>(bed.conventions.findAcceptedPaymentMethodCodes(id));
		read.sort(String.CASE_INSENSITIVE_ORDER);
		assertEquals(Arrays.asList("CHQ", "TPE"), read, "the query the till and the sale read");
		String details = bed.log.only("CONVENTION_UPDATED").getDetails();
		assertTrue(details.contains("Modes de paiement acceptés") && details.contains("CHQ, TPE"), details);
		assertEquals("manager", bed.row(id).getUpdatedBy());

		f.acceptedPaymentMethodCodes = null;
		bed.tx(() -> bed.service.update(id, f, "manager"));
		assertTrue(bed.conventions.findAcceptedPaymentMethodCodes(id).isEmpty(), "absent: every method");
	}

	@Test
	@DisplayName("The same methods again (another case, another order): nothing changes, no event")
	void sameAgain() {
		ConventionService.Form f = ConventionTestBed.form("MIN");
		f.acceptedPaymentMethodCodes = Arrays.asList("TPE", "ESP");
		long id = bed.create(f);
		f.acceptedPaymentMethodCodes = Arrays.asList("ESP", "TPE");
		bed.tx(() -> bed.service.update(id, f, "manager"));
		assertTrue(bed.log.all("CONVENTION_UPDATED").isEmpty(), "no event");
	}

	@Test
	@DisplayName("A code over 255 characters: CONVENTION_TOO_LONG (field acceptedPaymentMethodCodes)")
	void tooLong() {
		ConventionService.Form f = ConventionTestBed.form("MIN");
		StringBuilder code = new StringBuilder();
		for (int i = 0; i < 256; i++) {
			code.append('A');
		}
		f.acceptedPaymentMethodCodes = Collections.singletonList(code.toString());
		ConventionException refused = assertThrows(ConventionException.class, () -> bed.create(f));
		assertEquals("CONVENTION_TOO_LONG", refused.getCode());
		assertEquals("acceptedPaymentMethodCodes", refused.getParams().get("field"));
	}

	@Test
	@DisplayName("The copy down carries the list sorted; a change of the list alone is a different copy (sent to the stores)")
	void copy() {
		Convention c = new Convention();
		c.setCode("MIN");
		c.getAcceptedPaymentMethodCodes().addAll(Arrays.asList("TPE", "ESP"));
		ConventionCopyDTO copy = ConventionCopyDTO.of(c);
		assertEquals(Arrays.asList("ESP", "TPE"), copy.getAcceptedPaymentMethodCodes());
		ConventionCopyDTO before = ConventionCopyDTO.of(c);
		c.getAcceptedPaymentMethodCodes().remove("ESP");
		assertNotEquals(before, ConventionCopyDTO.of(c));
		assertEquals(Collections.emptyList(), new ConventionCopyDTO().getAcceptedPaymentMethodCodes(),
				"a copy of before (no field): every method");
	}

	@Test
	@DisplayName("The event's values: none said when the list is empty")
	void describe() {
		Convention c = new Convention();
		c.setCode("MIN");
		assertEquals(null, ConventionEvents.describe(c).get("Modes de paiement acceptés"));
		c.getAcceptedPaymentMethodCodes().add("TPE");
		assertEquals("TPE", ConventionEvents.describe(c).get("Modes de paiement acceptés"));
	}

	// ─── The form's choices ─────────────────────────────────────────

	@Test
	@DisplayName("Choices: the active methods in the till's order, then the stores' codes not known here (latest name)")
	void choices() {
		List<PaymentMethod> own = Arrays.asList(method("TPE", "Carte", 2, true), method("ESP", "Espèces", 1, true),
				method("OLD", "Ancien", 0, false), method("chq", "Chèque", null, true));
		Map<String, String> stores = new LinkedHashMap<>();
		stores.put("TICKET-RESTO", "Ticket Restaurant");
		stores.put("ESP", "Espèces magasin");
		stores.put("CHQ", null);
		stores.put("BON", "");
		List<Map<String, Object>> choices = ConventionAPI.paymentMethodChoices(own, stores, false);
		assertEquals(Arrays.asList("ESP/Espèces/METHOD", "TPE/Carte/METHOD", "chq/Chèque/METHOD", "BON/BON/STORES",
				"TICKET-RESTO/Ticket Restaurant/STORES"), shown(choices), "the inactive method left out, a code once");
	}

	@Test
	@DisplayName("3.14.0: a code a method had before is this method, not a method of the stores: left out, or shown as its old code"
			+ " while a store manages its own methods")
	void oldCodes() {
		PaymentMethod meal = method("TR", "Ticket restaurant", 1, true);
		PaymentMethodOldCodes.set(meal, Arrays.asList("TICKET", "TICKET_RESTAURANT"));
		List<PaymentMethod> own = Arrays.asList(meal, method("ESP", "Espèces", 2, true));
		Map<String, String> stores = new LinkedHashMap<>();
		stores.put("ticket_restaurant", "Ticket Restaurant magasin");
		stores.put("KDO", "Chèque cadeau");
		assertEquals(Arrays.asList("TR/Ticket restaurant/METHOD", "ESP/Espèces/METHOD", "KDO/Chèque cadeau/STORES"),
				shown(ConventionAPI.paymentMethodChoices(own, stores, false)));
		assertEquals(Arrays.asList("TR/Ticket restaurant/METHOD", "ESP/Espèces/METHOD", "TICKET/Ticket restaurant/OLD_CODE",
				"TICKET_RESTAURANT/Ticket restaurant/OLD_CODE", "KDO/Chèque cadeau/STORES"),
				shown(ConventionAPI.paymentMethodChoices(own, stores, true)));
	}

	private static List<String> shown(List<Map<String, Object>> choices) {
		List<String> codes = new ArrayList<>();
		for (Map<String, Object> choice : choices) {
			codes.add(choice.get("code") + "/" + choice.get("name") + "/" + choice.get("source"));
		}
		return codes;
	}

	private static PaymentMethod method(String code, String name, Integer order, boolean active) {
		PaymentMethod m = new PaymentMethod();
		m.setCode(code);
		m.setName(name);
		m.setDisplayOrder(order);
		m.setActive(active);
		return m;
	}
}
