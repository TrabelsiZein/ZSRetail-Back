package com.digithink.zsretail.headoffice.paymentmethod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.headoffice.service.ChangeFilter;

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

	/** "action method/subject" of the changes a filter keeps, the last first; the total counts them. */
	private List<String> kept(Consumer<ChangeFilter> set) {
		ChangeFilter filter = new ChangeFilter();
		set.accept(filter);
		Map<?, ?> page = (Map<?, ?>) bed.list.history(0, 50, filter).getBody();
		List<String> kept = ((List<?>) page.get("rows")).stream().map(row -> (Map<?, ?>) row)
				.map(row -> row.get("action") + " " + row.get("methodCode") + "/" + row.get("subject")).collect(Collectors.toList());
		assertEquals((long) kept.size(), page.get("total"));
		return kept;
	}

	@Test
	@DisplayName("The filters, by the server: the period with both its days, the action, who did it, a part of the code, the name or"
			+ " the subject in any case, a % and a _ as letters; the count and the pages follow; who appears in the history")
	void filters() throws Exception {
		PaymentMethod cheque = bed.sent("CLIENT_CHEQUE");
		cheque.setName("Chèque 100%");
		bed.update(cheque);
		bed.ticket("TR", "Sodexo", "042");
		when(bed.users.getCurrentUserName()).thenReturn("amel");
		bed.api.saveSettings(bed.sent("CLIENT_ESPECES").getId(), Collections.singletonMap("PLAFOND_ESPECE", "5000"));
		bed.list.validate();
		String changed = "METHOD_CHANGED CLIENT_CHEQUE/null";
		String ticket = "TICKET_CREATED TR/042";
		String setting = "SETTING_CHANGED null/PLAFOND_ESPECE";
		String validated = "VALIDATED null/null";
		assertEquals(Arrays.asList(validated, setting, ticket, changed), kept(filter -> {
		}));

		assertEquals(Arrays.asList(ticket), kept(filter -> filter.setAction("TICKET_CREATED")));
		assertEquals(Collections.emptyList(), kept(filter -> filter.setAction("NOT_AN_ACTION")));
		assertEquals(Collections.emptyList(), kept(filter -> filter.setKind("USER")), "this history has no kind");
		assertEquals(Arrays.asList(validated, setting), kept(filter -> filter.setBy("amel")));
		assertEquals(Arrays.asList(ticket, changed), kept(filter -> filter.setBy(" zen ")));
		assertEquals(Arrays.asList(validated), kept(filter -> {
			filter.setBy("amel");
			filter.setAction("VALIDATED");
		}));

		assertEquals(Arrays.asList(changed), kept(filter -> filter.setText("cheq")), "the code, any case");
		assertEquals(Arrays.asList(changed), kept(filter -> filter.setText("CHÈQUE 100")), "the name, any case");
		assertEquals(Arrays.asList(ticket), kept(filter -> filter.setText("042")), "the subject");
		assertEquals(Arrays.asList(setting), kept(filter -> filter.setText(" plafond ")));
		assertEquals(Arrays.asList(changed), kept(filter -> filter.setText("%")), "a % is a letter");
		assertEquals(Arrays.asList(setting, changed), kept(filter -> filter.setText("_")), "a _ is a letter");
		assertEquals(Collections.emptyList(), kept(filter -> filter.setText("nobody")));

		LocalDate today = LocalDate.now();
		assertEquals(4, kept(filter -> {
			filter.setFrom(today.toString());
			filter.setTo(today.toString());
		}).size());
		assertEquals(Collections.emptyList(), kept(filter -> filter.setFrom(today.plusDays(1).toString())));
		assertEquals(Collections.emptyList(), kept(filter -> filter.setTo(today.minusDays(1).toString())));
		assertEquals(4, kept(filter -> filter.setFrom("yesterday")).size(), "a day that cannot be read is no filter");
		bed.jdbc.update("update ho_payment_method_change set changed_at = ? where action = 'METHOD_CHANGED'",
				Timestamp.valueOf(LocalDateTime.now().minusDays(3)));
		LocalDate before = today.minusDays(3);
		assertEquals(Arrays.asList(changed), kept(filter -> {
			filter.setFrom(before.toString());
			filter.setTo(before.toString());
		}));
		assertEquals(Arrays.asList(changed), kept(filter -> filter.setTo(today.minusDays(1).toString())));
		assertEquals(Arrays.asList(validated, setting, ticket), kept(filter -> filter.setFrom(today.minusDays(2).toString())));

		ChangeFilter zen = new ChangeFilter();
		zen.setBy("zen");
		Map<?, ?> second = (Map<?, ?>) bed.list.history(1, 1, zen).getBody();
		assertEquals(2L, second.get("total"));
		assertEquals("METHOD_CHANGED", String.valueOf(((Map<?, ?>) ((List<?>) second.get("rows")).get(0)).get("action")));
		assertEquals(Arrays.asList("amel", "zen"), second.get("people"), "of the whole history, whatever the filter");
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
