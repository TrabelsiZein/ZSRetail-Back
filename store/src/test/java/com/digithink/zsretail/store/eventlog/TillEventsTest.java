package com.digithink.zsretail.store.eventlog;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.eventlog.EventImportance;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.GrantedBy;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.store.cashmovement.model.CashMovement;
import com.digithink.zsretail.store.cashmovement.model.CashMovementType;
import com.digithink.zsretail.store.cashmovement.model.ClosingWithdrawal;
import com.digithink.zsretail.store.cashmovement.model.OpeningFloat;

/**
 * 3.4.0, event log step 2: each server event of the till, its code, importance, subject, values, amount and the French
 * text a store manager reads; the logged user by itself; nothing when the module is off; a mistake in the making of an
 * event never reaches the gesture.
 */
class TillEventsTest {

	final InMemoryEventLog log = new InMemoryEventLog().logged(user(7L, "amira", "Amira Caissière", "POS_USER"));
	final TillEvents events = new TillEvents(log.eventLog());
	final CashierSession session = session();
	final PaymentMethod cash = method("ESP", "Espèces");
	final PaymentMethod card = method("CB", "Carte bancaire");

	@Test
	@DisplayName("3.11.0: a sale paid with loyalty points only says so, in the place of the payments")
	void saleInPoints() {
		SalesHeader ticket = ticket(12L, "LOC001261221001", 0.0);
		ticket.setLoyaltyPointsRedeemed(260);
		ticket.setLoyaltyDeductionAmount(12.99);
		events.saleValidated(ticket, 1, new java.util.ArrayList<>(), null, false, null);
		assertEquals("Vente validée : ticket LOC001261221001, 1 ligne, total 0,000. Payé en points de fidélité :"
				+ " 260 points, 12,990.", log.only("SALE_VALIDATED").getDetails());
	}

	@Test
	@DisplayName("A sale: SALE_VALIDATED (Step), the ticket, its session, the cart, the total, lines, payments and change")
	void sale() {
		SalesHeader ticket = ticket(12L, "LOC001261123004", 45.5);
		ticket.setChangeAmount(4.5);
		events.saleValidated(ticket, 3, Arrays.asList(payment(cash, 50.0)), "c0ffee00-0000-4000-8000-000000000001", false,
				null);
		EventLogEntry row = log.only("SALE_VALIDATED");
		assertEquals(EventImportance.STEP, row.getImportance());
		assertEquals("TICKET", row.getSubjectType());
		assertEquals("12", row.getSubjectId());
		assertEquals("LOC001261123004", row.getSubjectLabel());
		assertEquals(Long.valueOf(3), row.getSessionId());
		assertEquals("SESSION261123001", row.getSessionNumber());
		assertEquals("c0ffee00-0000-4000-8000-000000000001", row.getCartId());
		assertEquals(45.5, row.getAmount());
		assertEquals("Vente validée : ticket LOC001261123004, 3 lignes, total 45,500. Paiement : Espèces 50,000, rendu"
				+ " 4,500.", row.getDetails());
		assertEquals("amira", row.getUserLogin());
		assertEquals("Amira Caissière", row.getUserName());
		assertEquals("POS_USER", row.getUserRole());
	}

	@Test
	@DisplayName("A pending ticket completed, a table ticket's part paid apart: SALE_VALIDATED saying so; no cart: none")
	void saleFromPendingAndSplit() {
		events.saleValidated(ticket(13L, "LOC001261123005", 10.0), 1, null, null, true, null);
		events.saleValidated(ticket(14L, "LOC001261123006", 20.0), 2, null, null, false, "LOC001261123002");
		assertEquals("Vente validée : ticket LOC001261123005 (repris d'un ticket en attente), 1 ligne, total 10,000.",
				log.rows.get(0).getDetails());
		assertEquals("Vente validée : ticket LOC001261123006 (partie payée du ticket LOC001261123002), 2 lignes, total"
				+ " 20,000.", log.rows.get(1).getDetails());
		assertNull(log.rows.get(0).getCartId());
	}

	@Test
	@DisplayName("Pending: saved and saved again (PENDING_SAVED, Step), deleted (PENDING_DELETED, Notable) with lines and total")
	void pending() {
		SalesHeader held = ticket(20L, "LOC001261123007", 30.0);
		held.setTableNumber(4);
		events.pendingSaved(held, 2, "c0ffee00-0000-4000-8000-000000000002", false);
		events.pendingSaved(held, 3, null, true);
		events.pendingDeleted(held, 3);
		assertEquals(Arrays.asList("PENDING_SAVED", "PENDING_SAVED", "PENDING_DELETED"), log.codes());
		assertEquals("Ticket mis en attente : LOC001261123007 (table 4), 2 lignes, total 30,000.",
				log.rows.get(0).getDetails());
		assertEquals("Ticket en attente mis à jour : LOC001261123007 (table 4), 3 lignes, total 30,000.",
				log.rows.get(1).getDetails());
		EventLogEntry deleted = log.only("PENDING_DELETED");
		assertEquals(EventImportance.NOTABLE, deleted.getImportance());
		assertEquals(30.0, deleted.getAmount());
		assertEquals("Ticket en attente supprimé : LOC001261123007 (table 4), 3 lignes, total 30,000. Rien n'a été encaissé.",
				deleted.getDetails());
		assertEquals(Long.valueOf(1), log.rows.get(0).getSequenceNo());
		assertEquals(Long.valueOf(2), log.rows.get(1).getSequenceNo()); // Step: 1, 2; Notable: its own 1
		assertEquals(Long.valueOf(1), deleted.getSequenceNo());
	}

	@Test
	@DisplayName("3.9.0: a held ticket paid or deleted by another user than who put it on hold: the event says who")
	void heldByAnother() {
		com.digithink.zsretail.core.model.UserAccount first = new com.digithink.zsretail.core.model.UserAccount();
		first.setUsername("sami");
		first.setFullName("Sami B.");
		events.saleValidated(ticket(13L, "LOC001261123005", 10.0), 1, null, null, true, null, first);
		events.pendingDeleted(ticket(20L, "LOC001261123007", 30.0), 3, first);
		assertEquals("Vente validée : ticket LOC001261123005 (repris d'un ticket en attente, mis en attente par Sami B.), 1"
				+ " ligne, total 10,000.", log.only("SALE_VALIDATED").getDetails());
		assertEquals("Ticket en attente supprimé : LOC001261123007, 3 lignes, total 30,000. Rien n'a été encaissé. Il avait"
				+ " été mis en attente par Sami B.", log.only("PENDING_DELETED").getDetails());
	}

	@Test
	@DisplayName("A payment method changed: PAYMENT_CHANGED (Alert), old → new as names, the amount, the reason")
	void paymentChanged() {
		SalesHeader ticket = ticket(12L, "LOC001261123004", 45.5);
		events.paymentChanged(ticket, payment(cash, 20.0), cash, card, "  Erreur de saisie ", session);
		EventLogEntry row = log.only("PAYMENT_CHANGED");
		assertEquals(EventImportance.ALERT, row.getImportance());
		assertEquals("Espèces", row.getOldValue());
		assertEquals("Carte bancaire", row.getNewValue());
		assertEquals(20.0, row.getAmount());
		assertEquals("Mode de paiement changé sur le ticket LOC001261123004 : Espèces → Carte bancaire, 20,000. Motif :"
				+ " Erreur de saisie", row.getDetails());
		assertEquals(Long.valueOf(3), row.getSessionId());
	}

	@Test
	@DisplayName("A return: RETURN_DONE (Notable), the ticket returned, the lines, the amount and how it was refunded")
	void returnDone() {
		ReturnHeader done = new ReturnHeader();
		done.setId(40L);
		done.setReturnNumber("RET-202611-0012");
		done.setOriginalSalesHeader(ticket(12L, "LOC001261123004", 45.5));
		done.setReturnType(ReturnType.RETURN_VOUCHER);
		done.setTotalReturnAmount(15.0);
		done.setCashierSession(session);
		events.returnDone(done, 1);
		EventLogEntry row = log.only("RETURN_DONE");
		assertEquals(EventImportance.NOTABLE, row.getImportance());
		assertEquals("RETURN", row.getSubjectType());
		assertEquals("RET-202611-0012", row.getSubjectLabel());
		assertEquals(15.0, row.getAmount());
		assertEquals("Retour RET-202611-0012 du ticket LOC001261123004 : 1 ligne, 15,000 remboursés en bon d'achat.",
				row.getDetails());
	}

	@Test
	@DisplayName("A cash movement: CASH_MOVEMENT (Notable), its type, amount, note; the badge's owner when a badge allowed it")
	void cashMovement() {
		UserAccount karim = user(1L, "karim", "Karim Responsable", "RESPONSIBLE");
		CashMovement byBadge = movement(CashMovementType.DEPENSE, 12.0, "Café", GrantedBy.BADGE, karim);
		CashMovement byRole = movement(CashMovementType.PRELEVEMENT, 100.0, null, GrantedBy.ROLE, karim);
		events.cashMovement(byBadge);
		events.cashMovement(byRole);
		EventLogEntry badge = log.rows.get(0);
		assertEquals("CASH_MOVEMENT", badge.getCode());
		assertEquals(EventImportance.NOTABLE, badge.getImportance());
		assertEquals("DEPENSE", badge.getNewValue());
		assertEquals(12.0, badge.getAmount());
		assertEquals("Dépense de 12,000 (SESSION261123001-M01). Note : Café", badge.getDetails());
		assertEquals(Long.valueOf(1), badge.getAuthorisedById());
		assertEquals("Karim Responsable", badge.getAuthorisedByName());
		assertEquals("Prélèvement de 100,000 (SESSION261123001-M01).", log.rows.get(1).getDetails());
		assertNull(log.rows.get(1).getAuthorisedById()); // the user's own role: nobody's badge

		// 3.9.1: the authorisation number of a prélèvement
		byRole.setAuthorisationNumber("TQM-12");
		events.cashMovement(byRole);
		byRole.setNote("Coffre");
		events.cashMovement(byRole);
		assertEquals("Prélèvement de 100,000 (SESSION261123001-M01). N° d'autorisation : TQM-12.", log.rows.get(2).getDetails());
		assertEquals("Prélèvement de 100,000 (SESSION261123001-M01). N° d'autorisation : TQM-12. Note : Coffre",
				log.rows.get(3).getDetails());
	}

	@Test
	@DisplayName("A session opened: SESSION_OPENED with the float; SESSION_OPENING_GAP (Notable) only with a gap")
	void sessionOpened() {
		session.setOpeningCash(80.0);
		OpeningFloat opening = new OpeningFloat();
		opening.setProposedFloat(100.0);
		opening.setOpeningGap(-20.0);
		opening.setSourceSession(new CashierSession());
		events.sessionOpened(session, opening);
		events.sessionOpened(session, null);
		assertEquals(Arrays.asList("SESSION_OPENED", "SESSION_OPENING_GAP", "SESSION_OPENED"), log.codes());
		assertEquals("Session ouverte avec un fond de caisse de 80,000.", log.rows.get(0).getDetails());
		assertEquals(80.0, log.rows.get(0).getAmount());
		EventLogEntry gap = log.only("SESSION_OPENING_GAP");
		assertEquals(EventImportance.NOTABLE, gap.getImportance());
		assertEquals("100,000", gap.getOldValue());
		assertEquals("80,000", gap.getNewValue());
		assertEquals(-20.0, gap.getAmount());
		assertEquals("Écart à l'ouverture : fond laissé dans le tiroir 100,000, fond saisi 80,000, écart -20,000.",
				gap.getDetails());
		assertEquals("SESSION", gap.getSubjectType());
		assertEquals("SESSION261123001", gap.getSubjectLabel());
	}

	@Test
	@DisplayName("A session closed: without a difference SESSION_CLOSED (Step); with one (above 0.01) SESSION_CLOSED_WITH_DIFFERENCE"
			+ " (Alert), expected → counted, the difference as the amount")
	void sessionClosed() {
		events.sessionClosed(session, 150.0, 150.004, null);
		events.sessionClosed(session, 150.0, 145.0, null);
		events.sessionClosed(session, 150.0, 152.5, null);
		EventLogEntry closed = log.rows.get(0);
		assertEquals("SESSION_CLOSED", closed.getCode());
		assertEquals(EventImportance.STEP, closed.getImportance());
		assertEquals("Session clôturée sans écart : espèces attendues 150,000, comptées 150,004.", closed.getDetails());
		EventLogEntry short5 = log.rows.get(1);
		assertEquals("SESSION_CLOSED_WITH_DIFFERENCE", short5.getCode());
		assertEquals(EventImportance.ALERT, short5.getImportance());
		assertEquals("150,000", short5.getOldValue());
		assertEquals("145,000", short5.getNewValue());
		assertEquals(-5.0, short5.getAmount(), 1e-9);
		assertEquals("Session clôturée avec un écart : espèces attendues 150,000, comptées 145,000, écart -5,000"
				+ " (manquant).", short5.getDetails());
		assertTrue(log.rows.get(2).getDetails().endsWith("écart +2,500 (excédent)."));
	}

	@Test
	@DisplayName("A session verified: SESSION_VERIFIED (Notable) by the responsible, his count against the cashier's, the withdrawal")
	void sessionVerified() {
		UserAccount karim = user(1L, "karim", "Karim Responsable", "RESPONSIBLE");
		session.setPosUserClosureCash(145.0);
		session.setResponsibleClosureCash(146.0);
		session.setVerificationNotes("Billet retrouvé");
		ClosingWithdrawal withdrawal = new ClosingWithdrawal();
		withdrawal.setAmountTaken(96.0);
		withdrawal.setAmountLeft(50.0);
		events.sessionVerified(session, karim, withdrawal);
		EventLogEntry row = log.only("SESSION_VERIFIED");
		assertEquals(EventImportance.NOTABLE, row.getImportance());
		assertEquals("karim", row.getUserLogin()); // the responsible, not the logged cashier
		assertEquals("145,000", row.getOldValue());
		assertEquals("146,000", row.getNewValue());
		assertEquals(146.0, row.getAmount());
		assertEquals("Clôture définitive de la session SESSION261123001 : compté par la caisse 145,000, par le responsable"
				+ " 146,000. Retrait du tiroir : 96,000 retiré, 50,000 laissé. Note : Billet retrouvé.", row.getDetails());
	}

	@Test
	@DisplayName("Step 3: a session opened while the drawer's previous one is not verified: SESSION_OPENED_PREVIOUS_UNVERIFIED"
			+ " (Notable), previous → new session, the previous cashier named")
	void openedPreviousUnverified() {
		CashierSession previous = new CashierSession();
		previous.setId(2L);
		previous.setSessionNumber("SESSION261122003");
		previous.setCashier(user(8L, "nour", "Nour S.", "POS_USER"));
		events.sessionOpenedPreviousUnverified(session, previous);
		EventLogEntry row = log.only("SESSION_OPENED_PREVIOUS_UNVERIFIED");
		assertEquals(EventImportance.NOTABLE, row.getImportance());
		assertEquals("SESSION", row.getSubjectType());
		assertEquals("SESSION261122003", row.getOldValue());
		assertEquals("SESSION261123001", row.getNewValue());
		assertEquals(Long.valueOf(3), row.getSessionId());
		assertEquals("Session SESSION261123001 ouverte alors que la session précédente du tiroir, SESSION261122003"
				+ " (Nour S.), est clôturée mais pas encore vérifiée par un responsable.", row.getDetails());
	}

	@Test
	@DisplayName("Step 3: a request refused 403 TILL_RIGHT_REQUIRED: TILL_RIGHT_REFUSED (Alert), the action, the gesture,"
			+ " the line (from 1) and why")
	void tillRightRefused() {
		events.tillRightRefused(new com.digithink.zsretail.store.exception.TillRightRequiredException(
				com.digithink.zsretail.core.model.enumeration.BadgePermission.MAKE_RETURN,
				com.digithink.zsretail.store.exception.TillRightRequiredException.Reason.GRANT_EXPIRED, null), "Retour");
		events.tillRightRefused(new com.digithink.zsretail.store.exception.TillRightRequiredException(
				com.digithink.zsretail.core.model.enumeration.BadgePermission.APPLY_TOTAL_DISCOUNT,
				com.digithink.zsretail.store.exception.TillRightRequiredException.Reason.NO_GRANT, null), "Mise en attente");
		EventLogEntry expired = log.rows.get(0);
		assertEquals("TILL_RIGHT_REFUSED", expired.getCode());
		assertEquals(EventImportance.ALERT, expired.getImportance());
		assertEquals("TILL_RIGHT", expired.getSubjectType());
		assertEquals("MAKE_RETURN", expired.getSubjectId());
		assertEquals("Effectuer un retour", expired.getSubjectLabel());
		assertEquals("GRANT_EXPIRED", expired.getNewValue());
		assertEquals("amira", expired.getUserLogin());
		assertEquals("Refusé à la requête (Retour) : droit « Effectuer un retour », autorisation de badge expirée.",
				expired.getDetails());
		assertEquals("Refusé à la requête (Mise en attente) : droit « Appliquer une remise sur le total », le rôle n'a pas"
				+ " ce droit et aucun badge n'accompagnait la requête.", log.rows.get(1).getDetails());
		for (com.digithink.zsretail.store.exception.TillRightRequiredException.Reason reason
				: com.digithink.zsretail.store.exception.TillRightRequiredException.Reason.values()) {
			assertTrue(!TillEvents.reason(reason).equals(reason.name()), reason.name() + " has its French text");
		}
	}

	@Test
	@DisplayName("3.7.0: a refusal between stores: FOREIGN_RETURN_REFUSED (Alert), at once, the ticket, its store, the code"
			+ " and why; never for a number no store has, nor a refusal of another kind")
	void foreignReturnRefused() {
		java.util.Map<String, Object> over = new java.util.LinkedHashMap<>();
		over.put("lineNo", 1);
		over.put("itemCode", "B2-PEINT-01");
		over.put("requested", 1);
		over.put("remaining", 0);
		over.put("stores", "Magasin B (STORE-B)");
		events.foreignReturnRefused(" STORE-D261213001 ", new com.digithink.zsretail.store.exception.ExchangeRefusal(409,
				"FOREIGN_RETURN_OVER", "over", over), "Échange");
		events.foreignReturnRefused("STORE-D261213004", new com.digithink.zsretail.store.exception.ExchangeRefusal(403,
				"FOREIGN_TICKET_STORE_OFF", "off", "storeCode", "STORE-D"), "Recherche du ticket");
		events.foreignReturnRefused("STORE-X999", new com.digithink.zsretail.store.exception.ExchangeRefusal(404,
				"FOREIGN_TICKET_UNKNOWN", "unknown"), "Recherche du ticket");
		events.foreignReturnRefused("STORE-D261213001", new com.digithink.zsretail.store.exception.ExchangeRefusal(409,
				"EXCHANGE_NOT_ENABLED", "off"), "Échange");
		assertEquals(2, log.rows.size(), "the unknown number and the store's own refusal write nothing");
		EventLogEntry row = log.rows.get(0);
		assertEquals("FOREIGN_RETURN_REFUSED", row.getCode());
		assertEquals(EventImportance.ALERT, row.getImportance());
		assertEquals("RETURN", row.getSubjectType());
		assertEquals("STORE-D261213001", row.getSubjectLabel());
		assertEquals("FOREIGN_RETURN_OVER", row.getNewValue());
		assertEquals("Échange refusé, ticket STORE-D261213001 : déjà retourné dans un autre magasin (Magasin B (STORE-B)),"
				+ " article B2-PEINT-01, demandé 1, reste 0.", row.getDetails());
		assertEquals("Recherche du ticket refusé, ticket STORE-D261213004 du magasin STORE-D : le magasin vendeur ne"
				+ " participe pas aux échanges entre magasins.", log.rows.get(1).getDetails());
		for (String code : java.util.Arrays.asList("FOREIGN_RETURN_OVER", "FOREIGN_HEAD_OFFICE_OFFLINE",
				"FOREIGN_HEAD_OFFICE_REFUSED", "FOREIGN_TICKET_AMBIGUOUS", "FOREIGN_TICKET_STORE_OFF", "FOREIGN_RETURNS_OFF",
				"FOREIGN_CONVENTION_TICKET", "FOREIGN_LOYALTY_TICKET", "FOREIGN_LOYALTY_MEMBER_UNKNOWN",
				"FOREIGN_LOYALTY_BASE_UNKNOWN", "FOREIGN_ITEM_UNKNOWN", "FOREIGN_EXCHANGE_ONLY", "FOREIGN_RETURN_LINE_UNKNOWN",
				"FOREIGN_RETURN_INVALID")) {
			assertTrue(TillEvents.countsAsForeignRefusal(code), code);
			assertTrue(!TillEvents.foreignReason(code, java.util.Collections.emptyMap()).equals(code), code + " has its French text");
		}
	}

	@Test
	@DisplayName("Off: nothing; a value missing (no ticket) costs the event, never the gesture")
	void offAndMistakes() {
		log.on = false;
		events.saleValidated(ticket(12L, "X", 1.0), 1, null, null, false, null);
		assertTrue(log.rows.isEmpty());
		assertEquals(false, events.isOn());
		log.on = true;
		assertDoesNotThrow(() -> events.saleValidated(null, 1, null, null, false, null));
		assertDoesNotThrow(() -> events.sessionClosed(null, 1.0, 2.0, null));
		assertDoesNotThrow(() -> events.cashMovement(null));
		assertTrue(log.rows.isEmpty());
	}

	// ─── Fixtures ────────────────────────────────────────────────────

	static UserAccount user(Long id, String login, String name, String role) {
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername(login);
		user.setFullName(name);
		AppRole appRole = new AppRole();
		appRole.setName(role);
		user.setAppRole(appRole);
		return user;
	}

	@Test
	@DisplayName("3.7.0, exchange 3h: FOREIGN_VOUCHER_USED (Notable) on the sale; FOREIGN_VOUCHER_REFUSED (Alert), the voucher"
			+ " as subject, the code as new value, never for an unknown number")
	void foreignVouchers() {
		SalesHeader sale = ticket(30L, "STORE-B261213004", 40.0);
		sale.setCashierSession(session);
		events.foreignVoucherUsed(sale, "VOU-STORE-D-202612-000001", "STORE-D", 12.5, 7.5);
		EventLogEntry used = log.only("FOREIGN_VOUCHER_USED");
		assertEquals(EventImportance.NOTABLE, used.getImportance());
		assertEquals("30", used.getSubjectId());
		assertEquals("STORE-B261213004", used.getSubjectLabel());
		assertEquals(12.5, used.getAmount());
		assertEquals("Ticket STORE-B261213004 payé avec 12,500 du bon VOU-STORE-D-202612-000001 du magasin STORE-D, reste"
				+ " sur le bon 7,500 (réservé au headoffice).", used.getDetails());

		events.foreignVoucherRefused(" VOU-STORE-D-202612-000001 ", new com.digithink.zsretail.store.exception.ExchangeRefusal(
				409, "FOREIGN_VOUCHER_OVER", "over", "storeCode", "STORE-D", "rest", 2.0), "Vente", 5.0);
		EventLogEntry refused = log.only("FOREIGN_VOUCHER_REFUSED");
		assertEquals(EventImportance.ALERT, refused.getImportance());
		assertEquals("VOU-STORE-D-202612-000001", refused.getSubjectLabel());
		assertEquals("FOREIGN_VOUCHER_OVER", refused.getNewValue());
		assertEquals(5.0, refused.getAmount());
		assertEquals("Vente refusée, bon VOU-STORE-D-202612-000001 du magasin STORE-D, 5,000 : montant trop élevé, reste"
				+ " 2,000.", refused.getDetails());

		events.foreignVoucherRefused("VOU-X", new com.digithink.zsretail.store.exception.ExchangeRefusal(404,
				"FOREIGN_VOUCHER_UNKNOWN", "unknown"), "Vérification du bon", null);
		events.foreignVoucherRefused("VOU-X", null, "Vente", null);
		assertEquals(1, log.all("FOREIGN_VOUCHER_REFUSED").size(), "an unknown number writes nothing");
		events.foreignVoucherRefused("VOU-STORE-B-202612-000001", new com.digithink.zsretail.store.exception.ExchangeRefusal(
				409, "FOREIGN_VOUCHER_HEAD_OFFICE_OFFLINE", "offline"), "Vérification du bon", null);
		assertEquals("Vérification du bon refusée, bon VOU-STORE-B-202612-000001 : le headoffice ne répond pas.",
				log.all("FOREIGN_VOUCHER_REFUSED").get(1).getDetails());
		assertNull(log.all("FOREIGN_VOUCHER_REFUSED").get(1).getAmount());
	}

	private static CashierSession session() {
		CashierSession session = new CashierSession();
		session.setId(3L);
		session.setSessionNumber("SESSION261123001");
		return session;
	}

	private SalesHeader ticket(Long id, String number, Double total) {
		SalesHeader ticket = new SalesHeader();
		ticket.setId(id);
		ticket.setSalesNumber(number);
		ticket.setTotalAmount(total);
		ticket.setCashierSession(session);
		return ticket;
	}

	private static PaymentMethod method(String code, String name) {
		PaymentMethod method = new PaymentMethod();
		method.setCode(code);
		method.setName(name);
		return method;
	}

	private static Payment payment(PaymentMethod method, Double amount) {
		Payment payment = new Payment();
		payment.setPaymentMethod(method);
		payment.setTotalAmount(amount);
		return payment;
	}

	private CashMovement movement(CashMovementType type, Double amount, String note, GrantedBy grantedBy,
			UserAccount authorisedBy) {
		CashMovement movement = new CashMovement();
		movement.setId(60L);
		movement.setNumber("SESSION261123001-M01");
		movement.setCashierSession(session);
		movement.setType(type);
		movement.setAmount(amount);
		movement.setNote(note);
		movement.setGrantedBy(grantedBy);
		movement.setAuthorisedBy(authorisedBy);
		return movement;
	}

	@Test
	@DisplayName("Fixes after the test round: the opening says what the drawer's last clôture left (0 included), no gap event")
	void openingSaysTheDrawer() {
		session.setOpeningCash(20.0);
		CashierSession previous = new CashierSession();
		previous.setSessionNumber("SESSION261120001");
		ClosingWithdrawal left = new ClosingWithdrawal();
		left.setAmountLeft(0.0);
		left.setSession(previous);
		events.sessionOpened(session, null, left);
		events.sessionOpened(session, null, null);
		assertEquals(Arrays.asList("SESSION_OPENED", "SESSION_OPENED"), log.codes());
		assertEquals("Session ouverte avec un fond de caisse de 20,000 (tiroir laissé à 0,000 à la clôture de"
				+ " SESSION261120001).", log.rows.get(0).getDetails());
		assertEquals("Session ouverte avec un fond de caisse de 20,000.", log.rows.get(1).getDetails());
	}
}
