package com.digithink.zsretail.store.paymentmethod;

import static com.digithink.zsretail.store.paymentmethod.StorePaymentBed.added;
import static com.digithink.zsretail.store.paymentmethod.StorePaymentBed.in;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Method;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.store.holink.service.DownRecordLog;
import com.digithink.zsretail.store.holink.service.PaymentMethodListTrace;
import com.digithink.zsretail.store.holink.service.PaymentMethodsDownHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, after the review: what a list of the head office replaced on the store is kept: one event of the "Journal des
 * événements" and one line of the log, before and after. A list that changes nothing leaves neither.
 */
class PaymentMethodListTraceTest {

	private StorePaymentBed store;
	private PaymentMethodListDTO list;
	private final InMemoryEventLog journal = new InMemoryEventLog();

	@BeforeEach
	void setUp() throws Exception {
		store = new StorePaymentBed("payment_list_trace").usual();
		list = store.list();
	}

	@AfterEach
	void tearDown() {
		store.close();
	}

	private PaymentMethodListTrace apply() {
		return new TransactionTemplate(store.context.getBean(PlatformTransactionManager.class))
				.execute(status -> store.writer.apply(list));
	}

	/** The first list of a head office on a store with its own choices. */
	private void firstList() {
		Method cash = in(list, "CLIENT_ESPECES");
		cash.setCode("ESP"); // the head office's code for the cash: the one the closing will send to the ERP
		cash.setDisplayOrder(3);
		Method cheque = in(list, "CLIENT_CHEQUE");
		cheque.setName("Chèque bancaire");
		cheque.setSendToErp(false);
		cheque.setGivesLoyaltyPoints(false);
		in(list, "RETURN_VOUCHER").setTitleNumberLength(9); // none of the values named: "other details"
		list.getMethods().remove(in(list, "TR")); // the store's own meal tickets
		added(list, "VIR", PaymentMethodBehaviour.AMOUNT);
		list.getSettings().put("PLAFOND_ESPECE", "5000");
		list.getSettings().put("ENABLE_CASH_DISCREPANCY_CHECK", "true");
	}

	@Test
	@DisplayName("Each thing replaced, before and after: codes, names, switched off, send to the ERP, points, order, settings, tickets")
	void whatWasReplaced() {
		store.convention("C1", "CLIENT_ESPECES");
		firstList();
		PaymentMethodListTrace trace = apply();
		assertEquals(Arrays.asList(
				"TR (Ticket restaurant): switched off, not in the head office's list",
				"CLIENT_CHEQUE (Chèque): name Chèque -> Chèque bancaire, send to ERP true -> false, gives loyalty points true -> false",
				"CLIENT_ESPECES (Espèces): code CLIENT_ESPECES -> ESP, order 0 -> 3",
				"RETURN_VOUCHER (Bon de retour): other details changed",
				"VIR: created",
				"PLAFOND_ESPECE: 3000 -> 5000",
				"ENABLE_CASH_DISCREPANCY_CHECK: false -> true",
				"1 convention(s) follow the new codes"), trace.english());
		assertEquals(Arrays.asList(
				"TR (Ticket restaurant) : désactivé, absent de la liste du headoffice",
				"CLIENT_CHEQUE (Chèque) : nom Chèque → Chèque bancaire, envoi à l'ERP oui → non, donne des points fidélité oui → non",
				"CLIENT_ESPECES (Espèces) : code CLIENT_ESPECES → ESP, ordre 0 → 3",
				"RETURN_VOUCHER (Bon de retour) : autres réglages modifiés",
				"VIR : créé",
				"Plafond espèce : 3000 → 5000",
				"Vérification d'écart de caisse à la fermeture : false → true",
				"1 convention(s) suivent les nouveaux codes"), trace.french());

		assertNull(apply(), "the same list again: nothing written, nothing to tell");
	}

	@Test
	@DisplayName("The accepted tickets of a method of the list: written and switched off, no word of a deleted ticket")
	void ticketsOfAMethodOfTheList() {
		in(list, "TR").getTickets().get(0).setTicketCode("055");
		PaymentMethodListTrace trace = apply();
		assertEquals(Arrays.asList("accepted tickets: 1 written, 1 switched off"), trace.english());
		assertEquals(Arrays.asList("tickets acceptés : 1 enregistré(s), 1 désactivé(s)"), trace.french());
	}

	@Test
	@DisplayName("Through the handler: one event PAYMENT_METHODS_RECEIVED for a list that changes something, none for the same list"
			+ " again, none for a refused list")
	void oneEvent() throws Exception {
		PaymentMethodsDownHandler handler = new PaymentMethodsDownHandler(store.writer, store.context.getBean(DownRecordLog.class),
				store.context.getBean(PlatformTransactionManager.class), new StaticListableBeanFactory(
						Collections.singletonMap("events", new AdminEvents(journal.eventLog()))).getBeanProvider(AdminEvents.class));
		firstList();
		handler.apply(page("a1b2c3d4e5f60718"), Collections.emptyList());
		EventLogEntry event = journal.only("PAYMENT_METHODS_RECEIVED");
		assertEquals("PAYMENT_METHOD", event.getSubjectType().toString());
		assertEquals("Modes de paiement", event.getSubjectLabel());
		assertEquals("a1b2c3d4e5f60718", event.getNewValue());
		assertTrue(event.getDetails().startsWith("Liste des modes de paiement du headoffice appliquée (version a1b2c3d4e5f60718), 7"
				+ " changements : TR (Ticket restaurant) : désactivé, absent de la liste du headoffice ; CLIENT_CHEQUE (Chèque) : nom"
				+ " Chèque → Chèque bancaire"), event.getDetails());
		assertTrue(event.getDetails().contains("CLIENT_ESPECES (Espèces) : code CLIENT_ESPECES → ESP"), event.getDetails());
		assertTrue(event.getDetails().endsWith("Vérification d'écart de caisse à la fermeture : false → true."), event.getDetails());
		assertNull(event.getUserLogin(), "nobody: the head office's list");

		handler.apply(page("a1b2c3d4e5f60718"), Collections.emptyList()); // after a restart: asked again, nothing differs
		assertEquals(1, journal.rows.size());

		list.getMethods().remove(in(list, "RETURN_VOUCHER")); // refused whole: REQUIRED_METHOD
		in(list, "VIR").setName("Virement");
		handler.apply(page("ffff000011112222"), Collections.emptyList());
		assertEquals(1, journal.rows.size(), "nothing changed here");
		assertEquals("REFUSED", handler.state().get("state").toString());
	}

	@Test
	@DisplayName("The store tells the head office the codes of its fixed methods, as they are now: before a list, and after it")
	void fixedCodesTold() throws Exception {
		PaymentMethodsDownHandler handler = new PaymentMethodsDownHandler(store.writer, store.context.getBean(DownRecordLog.class),
				store.context.getBean(PlatformTransactionManager.class));
		store.jdbc.update("update payment_method set code = 'ESPECES' where code = 'CLIENT_ESPECES'");
		assertEquals("{CLIENT_ESPECES=ESPECES, CLIENT_CHEQUE=CLIENT_CHEQUE, RETURN_VOUCHER=RETURN_VOUCHER}",
				handler.report().getCodes().toString(), "the methods without a type (TR) are not told: they keep their code");
		handler.apply(page("a1b2c3d4e5f60718"), Collections.emptyList()); // the head office's cash is CLIENT_ESPECES
		assertEquals("{CLIENT_ESPECES=CLIENT_ESPECES, CLIENT_CHEQUE=CLIENT_CHEQUE, RETURN_VOUCHER=RETURN_VOUCHER}",
				handler.report().getCodes().toString());
		assertEquals("a1b2c3d4e5f60718", handler.report().getVersion());
	}

	private List<JsonNode> page(String version) {
		list.setVersion(version);
		return Collections.singletonList(new ObjectMapper().valueToTree(list));
	}
}
