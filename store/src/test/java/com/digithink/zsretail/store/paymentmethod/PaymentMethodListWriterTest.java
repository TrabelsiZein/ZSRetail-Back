package com.digithink.zsretail.store.paymentmethod;

import static com.digithink.zsretail.store.paymentmethod.StorePaymentBed.added;
import static com.digithink.zsretail.store.paymentmethod.StorePaymentBed.in;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;

import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Method;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Ticket;
import com.digithink.zsretail.core.model.AcceptedTicket;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.service.TicketBarcodeParser.Status;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO;
import com.digithink.zsretail.store.holink.service.PaymentMethodListRefused;

/**
 * 3.12.0 (ZEN): the head office's list on a store that already sells: the store's difficult cases, one by one, on a real
 * database, with its own sales and closing.
 */
class PaymentMethodListWriterTest {

	/** A meal ticket of 10.000 of 2098, read by the standard layout; valid until January 2099. */
	private static final String BARCODE = "0310100009800002897009796069";

	private StorePaymentBed store;
	private PaymentMethodListDTO list;

	@BeforeEach
	void setUp() throws Exception {
		store = new StorePaymentBed("payment_list_writer").usual();
		list = store.list();
	}

	@AfterEach
	void tearDown() {
		store.close();
	}

	private Long id(String code) {
		return store.methods.findByCode(code).get().getId();
	}

	private PaymentMethodListRefused refused() {
		List<String> before = store.shown();
		List<Map<String, Object>> lines = store.jdbc.queryForList("select * from accepted_ticket order by id");
		PaymentMethodListRefused refusal = assertThrows(PaymentMethodListRefused.class, () -> store.write(list));
		assertEquals(before, store.shown(), "nothing applied");
		assertEquals(lines, store.jdbc.queryForList("select * from accepted_ticket order by id"));
		assertEquals("3000", store.setting("PLAFOND_ESPECE"));
		return refusal;
	}

	private static Ticket ticket(Method from, String code) {
		Ticket ticket = new Ticket();
		BeanUtils.copyProperties(from.getTickets().get(0), ticket);
		ticket.setTicketCode(code);
		ticket.setIssuerName("Issuer " + code);
		return ticket;
	}

	@Test
	@DisplayName("The store has the list already: nothing written, the rows keep who changed them last")
	void nothingToDo() {
		List<Map<String, Object>> before = store.jdbc.queryForList("select * from payment_method order by id");
		assertFalse(store.write(list));
		assertEquals(before, store.jdbc.queryForList("select * from payment_method order by id"));
	}

	@Test
	@DisplayName("Same type, another code: the same row, its new code and values; a past payment stays linked; the conventions follow")
	void sameTypeAnotherCode() {
		store.convention("C1", "CLIENT_CHEQUE", "TR");
		store.open("S1");
		Long cheque = id("CLIENT_CHEQUE");
		store.sell(cheque);
		Method sent = in(list, "CLIENT_CHEQUE");
		sent.setCode("CHQ");
		sent.setName("Chèque bancaire");
		sent.setTitleNumberLength(7);
		list.getSettings().put("PLAFOND_ESPECE", "5000");

		assertTrue(store.write(list));
		PaymentMethod row = store.methods.findById(cheque).get();
		assertEquals("CHQ", row.getCode());
		assertEquals("Chèque bancaire", row.getName());
		assertEquals(7, row.getTitleNumberLength());
		assertEquals(PaymentMethodType.CLIENT_CHEQUE, row.getType());
		assertEquals("HEAD_OFFICE", row.getUpdatedBy());
		assertEquals(Collections.singletonList(cheque + ": 10.0"), store.payments());
		assertEquals("5000", store.setting("PLAFOND_ESPECE"));
		assertEquals("CHQ,TR", store.accepted("C1"));
		assertFalse(store.write(list), "the same list again: nothing");
	}

	@Test
	@DisplayName("3.14.0: a method without a type whose code changed at the head office: the same row by its old code; the payments, the"
			+ " accepted tickets and the conventions follow; the list again writes nothing")
	void foundByAnOldCode() {
		store.convention("C1", "TR", "CLIENT_CHEQUE");
		store.open("S1");
		Long meal = id("TR");
		store.sell(meal, BARCODE);
		in(list, "TR").setOldCodes(Arrays.asList("TR", "TICKETS")); // changed twice while the store was away
		in(list, "TR").setCode("RESTO");
		List<Map<String, Object>> lines = store.jdbc.queryForList("select * from accepted_ticket order by id");

		assertTrue(store.write(list));
		assertEquals(Arrays.asList("CLIENT_ESPECES Espèces", "CLIENT_CHEQUE Chèque", "RETURN_VOUCHER Bon de retour",
				"RESTO Ticket restaurant"), store.shown());
		assertEquals(meal, id("RESTO"));
		assertEquals(Collections.singletonList(meal + ": 10.0"), store.payments());
		assertEquals(lines, store.jdbc.queryForList("select * from accepted_ticket order by id"));
		assertEquals("CLIENT_CHEQUE,RESTO", store.accepted("C1"));
		assertNull(store.methods.findById(meal).get().getOldCodes(), "a store does not keep them");

		List<Map<String, Object>> rows = store.jdbc.queryForList("select * from payment_method order by id");
		assertFalse(store.write(list), "the old codes are no difference");
		assertEquals(rows, store.jdbc.queryForList("select * from payment_method order by id"));

		in(list, "RESTO").setOldCodes(Arrays.asList("TICKETS", "RESTO")); // the head office took TR back
		in(list, "RESTO").setCode("TR");
		assertTrue(store.write(list));
		assertEquals(meal, id("TR"));
		assertEquals("CLIENT_CHEQUE,TR", store.accepted("C1"));
		assertEquals(4, store.methods.count());
	}

	@Test
	@DisplayName("3.14.0: the store has a method with the new code: that one, whole; the one of the old code is switched off, its payments stay")
	void newCodeAlreadyHere() {
		store.open("S1");
		Long meal = id("TR");
		store.sell(meal, BARCODE);
		Long second = store.method("RESTO", "Resto", null, PaymentMethodBehaviour.SCANNED_TICKETS).getId();
		in(list, "TR").setOldCodes(Arrays.asList("TR"));
		in(list, "TR").setCode("RESTO");
		assertTrue(store.write(list));
		assertEquals(second, id("RESTO"));
		assertEquals(Arrays.asList("TR Ticket restaurant off", "RESTO Ticket restaurant"), store.shown().subList(3, 5));
		assertEquals(Collections.singletonList(meal + ": 10.0"), store.payments());
		assertFalse(store.write(list));
	}

	@Test
	@DisplayName("3.14.0: an old code never takes a fixed method's row, nor the row of another method of the list; of two rows the last"
			+ " old code's")
	void oldCodeNotTaken() {
		in(list, "TR").setOldCodes(Arrays.asList("CLIENT_CHEQUE", "TR"));
		in(list, "TR").setCode("RESTO");
		in(list, "CLIENT_CHEQUE").setCode("CHQ");
		Long cheque = id("CLIENT_CHEQUE");
		Long meal = id("TR");
		assertTrue(store.write(list));
		assertEquals(cheque, id("CHQ"));
		assertEquals(meal, id("RESTO"));

		// A store before 3.14.0 had made a second method, TICKETS, and switched RESTO off; the next list, after its update
		Long second = store.method("TICKETS", "Tickets", null, PaymentMethodBehaviour.SCANNED_TICKETS).getId();
		list = store.list();
		list.getMethods().remove(in(list, "TICKETS"));
		in(list, "RESTO").setOldCodes(Arrays.asList("RESTO", "TICKETS"));
		in(list, "RESTO").setCode("TR2");
		added(list, "KDO", PaymentMethodBehaviour.AMOUNT).setOldCodes(Arrays.asList("TICKETS", "TR2"));
		assertTrue(store.write(list));
		assertEquals(second, id("TR2"));
		assertEquals("RESTO Ticket restaurant off", store.shown().get(3));
		assertEquals("KDO KDO", store.shown().get(5), "TICKETS was taken by the first: a new row");
	}

	@Test
	@DisplayName("Same code, another type: the whole list refused, with both; the store keeps its own")
	void sameCodeAnotherType() {
		in(list, "CLIENT_ESPECES").setName("Cash");
		list.getSettings().put("PLAFOND_ESPECE", "5000");
		in(list, "TR").setType("CLIENT_TPE");
		PaymentMethodListRefused refusal = refused();
		assertEquals("CODE_OTHER_TYPE", refusal.getReason());
		assertEquals("TR", refusal.getDetails().get("code"));
		assertEquals("Ticket restaurant", refusal.getDetails().get("storeName"));
		assertEquals("", refusal.getDetails().get("storeType"));
		assertEquals("CLIENT_TPE", refusal.getDetails().get("headOfficeType"));

		// The reverse, and whatever the case: the head office's own method has the code of the store's cheque
		list = store.list();
		list.getMethods().remove(in(list, "CLIENT_CHEQUE"));
		added(list, "client_cheque", PaymentMethodBehaviour.AMOUNT);
		list.getSettings().put("PLAFOND_ESPECE", "5000");
		refusal = refused();
		assertEquals("CODE_OTHER_TYPE", refusal.getReason());
		assertEquals("CLIENT_CHEQUE", refusal.getDetails().get("storeType"));
	}

	@Test
	@DisplayName("An amount at the store, scanned tickets at the head office: changed while never used, refused once used")
	void anotherBehaviour() {
		store.method("KDO", "Chèque cadeau", null, PaymentMethodBehaviour.AMOUNT);
		list = store.list();
		in(list, "KDO").setBehaviour("SCANNED_TICKETS");
		in(list, "KDO").getTickets().add(ticket(in(list, "TR"), "042"));
		store.open("S1");
		store.sell(id("KDO"));
		PaymentMethodListRefused refusal = refused();
		assertEquals("BEHAVIOUR_USED", refusal.getReason());
		assertEquals("{code=KDO, storeBehaviour=AMOUNT, headOfficeBehaviour=SCANNED_TICKETS}", refusal.getDetails().toString());

		// Switched off at the head office (it no longer deletes a method): accepted, the store's row keeps its behaviour, off
		in(list, "KDO").setActive(false);
		assertTrue(store.write(list));
		assertEquals(PaymentMethodBehaviour.AMOUNT, store.methods.findByCode("KDO").get().getBehaviour());
		assertFalse(store.methods.findByCode("KDO").get().getActive());
		assertEquals(1, store.tickets.count(), "no accepted ticket on a method that takes amounts");
		assertFalse(store.write(list), "the same list again: nothing to write");
		// Switched on again at the head office: refused again
		in(list, "KDO").setActive(true);
		assertEquals("BEHAVIOUR_USED", refused().getReason());

		store.jdbc.update("delete from payment");
		assertTrue(store.write(list));
		assertEquals(PaymentMethodBehaviour.SCANNED_TICKETS, store.methods.findByCode("KDO").get().getBehaviour());
		assertEquals(2, store.tickets.count());
	}

	@Test
	@DisplayName("3.14.0: a convention with the old code and the new one, before the list and after it: a store that follows accepts the"
			+ " right method, of a fixed method and of an added one")
	void conventionWithBothCodes() {
		store.convention("C1", "TR", "RESTO", "CLIENT_CHEQUE", "CHQ");
		Long meal = id("TR");
		Long cheque = id("CLIENT_CHEQUE");
		in(list, "TR").setOldCodes(Arrays.asList("TR"));
		in(list, "TR").setCode("RESTO");
		in(list, "CLIENT_CHEQUE").setCode("CHQ");
		assertTrue(store.write(list));
		assertEquals("CHQ,RESTO", store.accepted("C1"));
		store.convention("C2", "TR", "RESTO", "CLIENT_CHEQUE", "CHQ"); // the head office's copy, received after the list
		for (String convention : Arrays.asList("C1", "C2")) {
			List<String> accepted = Arrays.asList(store.accepted(convention).split(","));
			assertEquals(Arrays.asList(cheque, meal), store.methods.findAll().stream().filter(row -> com.digithink.zsretail.core.convention
					.ConventionPaymentMethods.accepts(accepted, row.getCode())).map(row -> row.getId()).sorted()
					.collect(java.util.stream.Collectors.toList()), convention);
		}
	}

	@Test
	@DisplayName("Two codes exchanged, and a code taken from a method that gets another: each payment keeps its method")
	void exchangedCodes() {
		Long cheque = id("CLIENT_CHEQUE");
		Long cash = id("CLIENT_ESPECES");
		store.convention("C1", "CLIENT_ESPECES");
		in(list, "CLIENT_CHEQUE").setCode("X");
		in(list, "CLIENT_ESPECES").setCode("CLIENT_CHEQUE");
		in(list, "X").setCode("CLIENT_ESPECES");
		assertTrue(store.write(list));
		assertEquals("CLIENT_ESPECES", store.methods.findById(cheque).get().getCode());
		assertEquals("CLIENT_CHEQUE", store.methods.findById(cash).get().getCode());
		assertEquals("CLIENT_CHEQUE", store.accepted("C1"), "the convention accepts the cash as before");

		in(list, "CLIENT_CHEQUE").setCode("ESP");
		added(list, "CLIENT_CHEQUE", PaymentMethodBehaviour.AMOUNT);
		assertTrue(store.write(list));
		assertEquals("ESP", store.methods.findById(cash).get().getCode());
		assertNull(store.methods.findByCode("CLIENT_CHEQUE").get().getType(), "the new one of the head office");
	}

	@Test
	@DisplayName("Not in the list: switched off, never deleted; the payment under way finishes, the closing still counts it, the"
			+ " ticket Z shows it; in the list again: the same row")
	void switchedOffDuringASession() {
		Long session = store.open("S1");
		Long own = store.method("MOBILE", "Paiement mobile", null, PaymentMethodBehaviour.AMOUNT).getId();
		store.sell(own);
		assertTrue(store.write(list)); // the list has no MOBILE
		assertEquals(Arrays.asList("CLIENT_ESPECES Espèces", "CLIENT_CHEQUE Chèque", "RETURN_VOUCHER Bon de retour",
				"TR Ticket restaurant", "MOBILE Paiement mobile off"), store.shown());
		assertEquals(4, store.methods.findAll().stream().filter(PaymentMethod::getActive).count(), "the next payment page");
		store.sell(own); // the payment page was open: the sale is accepted
		store.sell(id("CLIENT_ESPECES"));
		assertEquals(Arrays.asList("CLIENT_ESPECES", "MOBILE"), store.toCount(session));

		Map<Long, Double> counted = new LinkedHashMap<>();
		counted.put(id("CLIENT_ESPECES"), 110.0);
		counted.put(own, 20.0);
		SessionReportTicketDTO z = store.close(session, counted);
		assertEquals(Arrays.asList("CLIENT_ESPECES 110.0 110.0", "MOBILE 20.0 20.0"), z.getControl().stream()
				.map(line -> line.getCode() + " " + line.getExpected() + " " + line.getCounted()).sorted()
				.collect(Collectors.toList()));

		added(list, "MOBILE", PaymentMethodBehaviour.AMOUNT);
		assertTrue(store.write(list));
		assertEquals(own, id("MOBILE"));
		assertTrue(store.methods.findById(own).get().getActive());
	}

	@Test
	@DisplayName("A return and a voucher find the cash and the voucher by their type, whatever their code")
	void byType() {
		Long cash = id("CLIENT_ESPECES");
		Long voucher = id("RETURN_VOUCHER");
		in(list, "CLIENT_ESPECES").setCode("ESP");
		in(list, "RETURN_VOUCHER").setCode("BON");
		store.write(list);
		assertEquals(cash, store.methods.findByType(PaymentMethodType.CLIENT_ESPECES).get().getId());
		assertEquals(voucher, store.methods.findByType(PaymentMethodType.RETURN_VOUCHER).get().getId());
	}

	@Test
	@DisplayName("A method of the list: its accepted tickets the list does not have are switched off, used or not, never deleted; a new"
			+ " one of the same code in another method reads the barcode")
	void acceptedTickets() {
		store.open("S1");
		store.sell(id("TR"), BARCODE);
		store.ticket(store.methods.findByCode("TR").get(), "077", "Never used");
		Method tr = in(list, "TR");
		Ticket same = ticket(tr, "031");
		tr.setTickets(Arrays.asList(ticket(tr, "055")));
		added(list, "TR2", PaymentMethodBehaviour.SCANNED_TICKETS, same);
		assertTrue(store.write(list));
		assertEquals(Arrays.asList("031 off", "031 on", "055 on", "077 off"), store.tickets.findAll().stream()
				.map(line -> line.getTicketCode() + (line.getActive() ? " on" : " off")).sorted().collect(Collectors.toList()));
		assertEquals(1, store.jdbc.queryForObject("select count(*) from scanned_ticket_payment", Integer.class));
		String another = "0310100009800002897009796070";
		assertEquals(Status.OK, store.scannedTickets.check(store.methods.findByCode("TR2").get(), another).getStatus());
		store.sell(id("TR2"), another);
		assertFalse(store.write(list), "the same list again: nothing");
	}

	private List<Map<String, Object>> rowsOf(Long methodId) {
		return store.jdbc.queryForList("select * from accepted_ticket where payment_method_id = ? order by id", methodId);
	}

	@Test
	@DisplayName("A store with tickets follows the head office, then is LOCAL again: a method the list does not have is switched off and"
			+ " its tickets are exactly as they were; the page edits it, its tickets, and switches it on again")
	void followsThenLocalAgain() throws Exception {
		PaymentMethod gifts = store.method("CHEQUE_CADEAU", "Chèque Cadeau", null, PaymentMethodBehaviour.SCANNED_TICKETS);
		AcceptedTicket sodexo = store.ticket(gifts, "042", "Sodexo Cadeau");
		sodexo.setActive(false);
		store.tickets.save(sodexo);
		Long meals = id("TR");
		List<Map<String, Object>> mealRows = rowsOf(meals);
		List<Map<String, Object>> giftRows = rowsOf(gifts.getId());
		Ticket same = ticket(in(list, "TR"), "031");
		list.getMethods().remove(in(list, "TR")); // the list of a head office that never had them: neither method, the code 031 in its own
		added(list, "HO_MEALS", PaymentMethodBehaviour.SCANNED_TICKETS, same);
		assertTrue(store.write(list));

		assertEquals(false, store.methods.findById(meals).get().getActive());
		assertEquals(false, store.methods.findById(gifts.getId()).get().getActive());
		assertEquals(mealRows, rowsOf(meals), "active as before, not even its date changed");
		assertEquals(giftRows, rowsOf(gifts.getId()));
		assertEquals(Status.OK, store.scannedTickets.check(store.methods.findByCode("HO_MEALS").get(), BARCODE).getStatus(),
				"the ticket still active under a method switched off does not take the barcode");
		assertFalse(store.write(list), "the same list again: nothing");

		// LOCAL again: the page's own calls
		PaymentMethod edited = new PaymentMethod();
		BeanUtils.copyProperties(store.methods.findById(gifts.getId()).get(), edited);
		edited.setName("Chèques cadeaux");
		edited.setActive(true);
		assertEquals(200, store.page.update(gifts.getId(), edited).getStatusCodeValue());
		assertEquals("Chèques cadeaux", store.methods.findById(gifts.getId()).get().getName());
		assertEquals(true, store.methods.findById(gifts.getId()).get().getActive());
		AcceptedTicket line = store.tickets.findById(sodexo.getId()).get();
		line.setActive(true);
		assertEquals(200, store.ticketsPage.edit(gifts.getId(), line.getId(), line).getStatusCodeValue());
		assertEquals(Status.OK, store.scannedTickets.check(store.methods.findById(gifts.getId()).get(),
				"0420100009800002897009796069").getStatus());
		PaymentMethod back = store.methods.findById(meals).get();
		back.setActive(true);
		assertEquals(200, store.page.update(meals, back).getStatusCodeValue());
		assertEquals(mealRows, rowsOf(meals));
	}

	@Test
	@DisplayName("A method the head office made an amount: its tickets are switched off and stay; LOCAL again, the page gives it back its"
			+ " scanned tickets")
	void amountThenScannedAgain() throws Exception {
		Method tr = in(list, "TR");
		tr.setBehaviour(PaymentMethodBehaviour.AMOUNT.name());
		tr.setTickets(Collections.emptyList());
		assertTrue(store.write(list));
		assertEquals(PaymentMethodBehaviour.AMOUNT, store.methods.findByCode("TR").get().getBehaviour());
		assertEquals(Arrays.asList(false), store.tickets.findAll().stream().map(AcceptedTicket::getActive)
				.collect(Collectors.toList()));

		PaymentMethod back = new PaymentMethod();
		BeanUtils.copyProperties(store.methods.findByCode("TR").get(), back);
		back.setBehaviour(PaymentMethodBehaviour.SCANNED_TICKETS);
		assertEquals(200, store.page.update(back.getId(), back).getStatusCodeValue());
		AcceptedTicket line = store.tickets.findAll().get(0);
		line.setActive(true);
		assertEquals(200, store.ticketsPage.edit(back.getId(), line.getId(), line).getStatusCodeValue());
	}

	@Test
	@DisplayName("A list without an active cash or voucher, with a word this version does not know, or a code twice: refused whole")
	void unusableLists() {
		in(list, "CLIENT_ESPECES").setActive(false);
		assertEquals("REQUIRED_METHOD {type=CLIENT_ESPECES}", text(refused()));
		list = store.list();
		list.getMethods().remove(in(list, "RETURN_VOUCHER"));
		assertEquals("REQUIRED_METHOD {type=RETURN_VOUCHER}", text(refused()));
		list = store.list();
		in(list, "TR").setBehaviour("BY_FACE");
		assertEquals("UNREADABLE {value=BY_FACE}", text(refused()));
		list = store.list();
		in(list, "CLIENT_CHEQUE").setType("CLIENT_CRYPTO");
		assertEquals("UNREADABLE {value=CLIENT_CRYPTO}", text(refused()));
		list = store.list();
		added(list, "tr", PaymentMethodBehaviour.AMOUNT);
		assertEquals("DUPLICATE {code=tr}", text(refused()));
	}

	private static String text(PaymentMethodListRefused refusal) {
		assertNotNull(refusal.getMessage());
		return refusal.getReason() + " " + refusal.getDetails();
	}

	@Test
	@DisplayName("An error in the middle of the writes: the store has its list from before, whole")
	void allOrNothing() {
		in(list, "CLIENT_CHEQUE").setCode("CHQ");
		in(list, "TR").setTickets(Collections.emptyList());
		added(list, new String(new char[300]).replace('\0', 'X'), PaymentMethodBehaviour.AMOUNT); // longer than the column
		List<String> before = store.shown();
		assertThrows(RuntimeException.class, () -> store.write(list));
		assertEquals(before, store.shown());
		assertEquals(1, store.tickets.count());
	}
}
