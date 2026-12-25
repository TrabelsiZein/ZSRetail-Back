package com.digithink.zsretail.headoffice.paymentmethod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.service.PaymentMethodService;

/** 3.12.0: the history of the head office's payment methods, on its real API and database. */
class HoPaymentMethodHistoryTest {

	private HoPaymentBed bed;

	@BeforeEach
	void setUp() {
		bed = new HoPaymentBed("ho_payment_history").usual();
	}

	@AfterEach
	void tearDown() {
		bed.close();
	}

	private Map<?, ?> page(int page, int size) {
		return (Map<?, ?>) bed.list.history(page, size).getBody();
	}

	/** Each row, the last first: "action method/subject [changes]". */
	private List<String> rows() {
		return ((List<?>) page(0, 50).get("rows")).stream().map(row -> (Map<?, ?>) row).map(row -> {
			assertEquals("zen", row.get("changedBy"));
			assertTrue(row.get("changedAt") != null);
			return row.get("action") + " " + row.get("methodCode") + "/" + row.get("subject") + " " + row.get("changes");
		}).collect(Collectors.toList());
	}

	@Test
	@DisplayName("Who, when, before and after: a method, its new code, an accepted ticket, a setting, the validation; a save that"
			+ " changes nothing, or refused, writes nothing")
	void everyChange() throws Exception {
		bed.convention("C1", "CLIENT_CHEQUE");
		PaymentMethod cheque = bed.sent("CLIENT_CHEQUE");
		assertEquals(200, bed.update(cheque).getStatusCodeValue()); // the page sends back what it read
		PaymentMethod cash = bed.sent("CLIENT_ESPECES");
		cash.setActive(false);
		assertEquals(400, bed.update(cash).getStatusCodeValue());
		assertEquals(Collections.emptyList(), rows());

		cheque = bed.sent("CLIENT_CHEQUE");
		cheque.setName("Chèque bancaire");
		cheque.setSendToErp(false);
		bed.update(cheque);
		bed.rename("CLIENT_CHEQUE", "CHQ");
		assertEquals(201, bed.ticket("TR", "Sodexo", "042").getStatusCodeValue());
		for (String value : new String[] { "3000", "5000" }) { // the first: the same
			bed.api.saveSettings(bed.sent("CLIENT_ESPECES").getId(), Collections.singletonMap("PLAFOND_ESPECE", value));
		}
		bed.list.validate();
		bed.list.validate();
		List<String> rows = rows();
		assertEquals("VALIDATED null/null []", rows.get(0));
		assertEquals("SETTING_CHANGED null/PLAFOND_ESPECE [{field=value, old=3000, new=5000}]", rows.get(1));
		assertTrue(rows.get(2).startsWith("TICKET_CREATED TR/042 [{field=active, new=true}, {field=deductionPercent, new=0.00},"
				+ " {field=issuerName, new=Sodexo}, {field=layout.barcodeLength, new=28}"), rows.get(2));
		assertEquals("METHOD_CHANGED CHQ/null [{field=code, old=CLIENT_CHEQUE, new=CHQ}]", rows.get(3));
		assertEquals("METHOD_CHANGED CLIENT_CHEQUE/null [{field=name, old=Chèque, new=Chèque bancaire}, {field=sendToErp,"
				+ " old=true, new=false}]", rows.get(4));
		assertEquals(5, rows.size());
	}

	@Test
	@DisplayName("A method created, its ticket, both deleted; the pages, the last change first")
	void createdDeletedPages() throws Exception {
		PaymentMethod transfer = new PaymentMethod();
		transfer.setCode("TR2");
		transfer.setName("Tickets 2");
		transfer.setBehaviour(PaymentMethodBehaviour.SCANNED_TICKETS);
		ResponseEntity<?> created = bed.api.create(transfer);
		assertTrue(created.getStatusCode().is2xxSuccessful());
		bed.ticket("TR2", "Sodexo", "042");
		bed.tickets.delete(bed.sent("TR2").getId(),
				bed.jdbc.queryForObject("select id from accepted_ticket where ticket_code = '042'", Long.class));
		assertTrue(bed.api.deleteById(bed.sent("TR2").getId()).getStatusCode().is2xxSuccessful());
		List<String> actions = rows().stream().map(row -> row.substring(0, row.indexOf(" ["))).collect(Collectors.toList());
		assertEquals(Arrays.asList("METHOD_DELETED TR2/null", "TICKET_DELETED TR2/042", "TICKET_CREATED TR2/042", "METHOD_CREATED TR2/null"), actions);

		Map<?, ?> second = page(1, 3);
		assertEquals(4L, second.get("total"));
		assertEquals(1, ((List<?>) second.get("rows")).size());
		assertEquals(200, page(0, 100000).get("size"));
		assertEquals(1, page(-1, 0).get("size"));
	}

	@Test
	@DisplayName("Rights: the history and the state need the page's right; the state of the stores, the Stores page's one is enough")
	void rights() {
		when(bed.users.currentUserHasPermission(PaymentMethodService.WRITE_PERMISSION)).thenReturn(false);
		assertEquals(403, bed.list.history(0, 50).getStatusCodeValue());
		assertEquals(403, bed.list.stores().getStatusCodeValue());
		when(bed.users.currentUserHasPermission("read:admin-headoffice-stores")).thenReturn(true);
		assertEquals(200, bed.list.stores().getStatusCodeValue());
		assertEquals(403, bed.list.state().getStatusCodeValue());
		when(bed.users.currentUserHasPermission("read:admin-headoffice-payment-methods")).thenReturn(true);
		assertEquals(200, bed.list.history(0, 50).getStatusCodeValue());
	}
}
