package com.digithink.zsretail.store.eventlog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.core.eventlog.service.AccessEvents;
import com.digithink.zsretail.core.eventlog.service.EventLog;
import com.digithink.zsretail.core.eventlog.service.NewEvent;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.model.enumeration.GrantedBy;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.cashierchange.service.HolderDifferences;
import com.digithink.zsretail.store.cashmovement.model.CashMovement;
import com.digithink.zsretail.store.cashmovement.model.ClosingWithdrawal;
import com.digithink.zsretail.store.cashmovement.model.OpeningFloat;
import com.digithink.zsretail.store.exception.ItemDiscountChangedRefusal;
import com.digithink.zsretail.store.exception.MemberSaleRefusal;
import com.digithink.zsretail.store.exception.TillRightRequiredException;
import com.digithink.zsretail.store.service.MemberPromotions;
import com.digithink.zsretail.store.service.MemberSaleCheck;
import com.digithink.zsretail.store.service.SessionSystemAmounts;
import com.digithink.zsretail.store.posmachine.model.PosMachine;

import lombok.extern.log4j.Log4j2;

/**
 * 3.4.0, event log step 2: the server's events of the till, one call at the end of each gesture's service method
 * (docs/modules/event-log.md, "Step 2"). Each method says what happened in French, for a store manager, and never throws:
 * a mistake here costs the event, never the gesture. The user, the badge's owner, the session and the POS machine come
 * by themselves (EventLog, StoreEventContext) when not given. Written after the gesture's transaction commits.
 */
@Component
@Log4j2
public class TillEvents {

	/** The cash difference that counts, as the closing check (CashierSessionService.checkCashDiscrepancy). */
	public static final double DIFFERENCE = 0.01;

	private final EventLog eventLog;

	@Autowired
	public TillEvents(EventLog eventLog) {
		this.eventLog = eventLog;
	}

	/** The module is on: a caller asks before reading something only the event needs (a count of lines). */
	public boolean isOn() {
		return eventLog.isOn();
	}

	// ─── Tickets ─────────────────────────────────────────────────────

	/**
	 * A ticket validated: a sale (process-sale), a pending ticket completed (complete-pending), the part of a table
	 * ticket paid apart (split-and-pay, {@code splitFrom} the table ticket's number).
	 */
	public void saleValidated(SalesHeader ticket, int lineCount, List<Payment> payments, String cartId, boolean fromPending,
			String splitFrom) {
		saleValidated(ticket, lineCount, payments, cartId, fromPending, splitFrom, null);
	}

	/** The same; {@code heldBy}: who had put the ticket on hold when another user pays it (3.9.0), else null. */
	public void saleValidated(SalesHeader ticket, int lineCount, List<Payment> payments, String cartId, boolean fromPending,
			String splitFrom, UserAccount heldBy) {
		run("SALE_VALIDATED", () -> {
			StringBuilder text = new StringBuilder("Vente validée : ticket ").append(ticket.getSalesNumber());
			if (fromPending) {
				text.append(" (repris d'un ticket en attente").append(heldBy == null ? "" : ", mis en attente par "
						+ AccessEvents.who(heldBy)).append(")");
			}
			if (splitFrom != null) {
				text.append(" (partie payée du ticket ").append(splitFrom).append(")");
			}
			text.append(", ").append(lines(lineCount)).append(", total ").append(money(ticket.getTotalAmount()));
			String paid = paymentsText(payments);
			if (paid != null) {
				text.append(". Paiement : ").append(paid);
			} else if (positive(ticket.getLoyaltyDeductionAmount())) { // 3.11.0
				text.append(". Payé en points de fidélité : ").append(ticket.getLoyaltyPointsRedeemed()).append(" points, ")
						.append(money(ticket.getLoyaltyDeductionAmount()));
			}
			if (positive(ticket.getChangeAmount())) {
				text.append(", rendu ").append(money(ticket.getChangeAmount()));
			}
			text.append('.');
			eventLog.write(NewEvent.of(EventCode.SALE_VALIDATED).subject(ticket.getId(), ticket.getSalesNumber())
					.session(sessionId(ticket), sessionNumber(ticket)).cart(cartId).amount(ticket.getTotalAmount())
					.details(text.toString()));
		});
	}

	/** A ticket put on hold (save-pending), or a pending ticket saved again (update-pending, the tables screen). */
	public void pendingSaved(SalesHeader ticket, int lineCount, String cartId, boolean again) {
		run("PENDING_SAVED", () -> {
			String text = (again ? "Ticket en attente mis à jour : " : "Ticket mis en attente : ") + ticket.getSalesNumber()
					+ table(ticket) + ", " + lines(lineCount) + ", total " + money(ticket.getTotalAmount()) + ".";
			eventLog.write(NewEvent.of(EventCode.PENDING_SAVED).subject(ticket.getId(), ticket.getSalesNumber())
					.session(sessionId(ticket), sessionNumber(ticket)).cart(cartId).amount(ticket.getTotalAmount())
					.details(text));
		});
	}

	/** A pending ticket deleted (cancel-pending): nothing sold, its lines given up. */
	public void pendingDeleted(SalesHeader ticket, int lineCount) {
		pendingDeleted(ticket, lineCount, null);
	}

	/** The same; {@code heldBy}: who had put the ticket on hold when another user deletes it (3.9.0), else null. */
	public void pendingDeleted(SalesHeader ticket, int lineCount, UserAccount heldBy) {
		run("PENDING_DELETED", () -> {
			String text = "Ticket en attente supprimé : " + ticket.getSalesNumber() + table(ticket) + ", " + lines(lineCount)
					+ ", total " + money(ticket.getTotalAmount()) + ". Rien n'a été encaissé."
					+ (heldBy == null ? "" : " " + AccessEvents.sentence("Il avait été mis en attente par " + AccessEvents.who(heldBy)));
			eventLog.write(NewEvent.of(EventCode.PENDING_DELETED).subject(ticket.getId(), ticket.getSalesNumber())
					.session(sessionId(ticket), sessionNumber(ticket)).amount(ticket.getTotalAmount()).details(text));
		});
	}

	/** The payment method of a validated ticket changed (Tickets page): old → new, its amount, the reason typed. */
	public void paymentChanged(SalesHeader ticket, Payment payment, PaymentMethod before, PaymentMethod after, String reason,
			CashierSession session) {
		run("PAYMENT_CHANGED", () -> {
			String text = "Mode de paiement changé sur le ticket " + ticket.getSalesNumber() + " : " + name(before) + " → "
					+ name(after) + ", " + money(payment.getTotalAmount())
					+ (blank(reason) ? "." : ". Motif : " + reason.trim());
			eventLog.write(NewEvent.of(EventCode.PAYMENT_CHANGED).subject(ticket.getId(), ticket.getSalesNumber())
					.session(session == null ? null : session.getId(), session == null ? null : session.getSessionNumber())
					.change(name(before), name(after)).amount(payment.getTotalAmount()).details(text));
		});
	}

	// ─── Returns ─────────────────────────────────────────────────────

	/** 3.7.0, exchange 2c: " du ticket X du magasin S" for a ticket of another store; "" for none. */
	static String foreignTicket(ReturnHeader done) {
		if (!done.foreignOriginal()) {
			return "";
		}
		return " du ticket " + done.getOriginalSalesNumber() + " du magasin " + done.getOriginalStoreCode();
	}

	/**
	 * 3.7.0, exchange 2d: a return (or an exchange's return) of the store's own ticket saved without the head office's
	 * check; written after the commit, so only for a return kept.
	 */
	public void returnNotChecked(ReturnHeader done, String reason) {
		run("RETURN_NOT_CHECKED", () -> {
			SalesHeader original = done.getOriginalSalesHeader();
			String text = (done.getExchangeSalesHeaderId() != null ? "Échange, retour " : "Retour ") + done.getReturnNumber()
					+ (original != null ? " du ticket " + original.getSalesNumber() : "")
					+ " enregistré sans la vérification du headoffice (" + reason + ")."
					+ " Les retours des autres magasins n'ont pas été comptés ; sa copie part avec l'envoi programmé.";
			CashierSession session = done.getCashierSession();
			eventLog.write(NewEvent.of(EventCode.RETURN_NOT_CHECKED).subject(done.getId(), done.getReturnNumber())
					.session(session == null ? null : session.getId(), session == null ? null : session.getSessionNumber())
					.amount(done.getTotalReturnAmount()).details(text));
		});
	}

	/**
	 * 3.7.0, exchange part 3e: a sale paid with the store's own voucher without the head office's check (offline, too
	 * slow, the voucher not there yet); written after the commit, so only for a sale kept.
	 */
	public void voucherNotChecked(SalesHeader sale, String voucherNumber, double amount, String reason) {
		run("VOUCHER_NOT_CHECKED", () -> {
			String text = "Ticket " + sale.getSalesNumber() + " payé avec " + money(amount) + " du bon " + voucherNumber
					+ " sans la vérification du headoffice (" + reason + "). Le solde du magasin a été utilisé ; les"
					+ " utilisations du bon dans les autres magasins n'ont pas été comptées.";
			CashierSession session = sale.getCashierSession();
			eventLog.write(NewEvent.of(EventCode.VOUCHER_NOT_CHECKED).subject(sale.getId(), sale.getSalesNumber())
					.session(session == null ? null : session.getId(), session == null ? null : session.getSessionNumber())
					.amount(amount).details(text));
		});
	}

	/**
	 * 3.7.0, exchange step 3, after the screen test: a use of this store's voucher confirmed in another store, copied
	 * down (VoucherUsesDownHandler), took the voucher above its amount, the voucher having been used here without the
	 * head office's check. Its return as the subject, the amount over as the amount; written after the use's commit.
	 */
	public void voucherOverUsed(ReturnVoucher voucher, double used, double total, double forfeited, String salesNumber,
			String storeCode, double useAmount) {
		run("VOUCHER_OVER_USED", () -> {
			double over = Quantities.roundAmount(used + forfeited - total);
			String text = "Bon " + voucher.getVoucherNumber() + " : utilisé " + money(used) + " sur " + money(total)
					+ (forfeited > 0 ? " (" + money(forfeited) + " abandonné)" : "") + ", dépassement " + money(over)
					+ ". La vente " + salesNumber + " du magasin " + storeCode + " (" + money(useAmount)
					+ ", confirmée par le headoffice) est arrivée après une utilisation ici non vérifiée par le headoffice.";
			ReturnHeader made = voucher.getReturnHeader();
			eventLog.write(NewEvent.of(EventCode.VOUCHER_OVER_USED)
					.subject(made == null ? null : made.getId(), made == null ? voucher.getVoucherNumber() : made.getReturnNumber())
					.amount(over).details(text));
		});
	}

	/**
	 * 3.7.0, exchange part 3h: a sale paid with a voucher of another store, held at the head office; written after the
	 * commit, so only for a sale kept.
	 */
	public void foreignVoucherUsed(SalesHeader sale, String voucherNumber, String storeCode, double amount, Double rest) {
		run("FOREIGN_VOUCHER_USED", () -> {
			String text = "Ticket " + sale.getSalesNumber() + " payé avec " + money(amount) + " du bon " + voucherNumber
					+ (blank(storeCode) ? "" : " du magasin " + storeCode)
					+ (rest == null ? "" : ", reste sur le bon " + money(rest)) + " (réservé au headoffice).";
			CashierSession session = sale.getCashierSession();
			eventLog.write(NewEvent.of(EventCode.FOREIGN_VOUCHER_USED).subject(sale.getId(), sale.getSalesNumber())
					.session(session == null ? null : session.getId(), session == null ? null : session.getSessionNumber())
					.amount(amount).details(text));
		});
	}

	/**
	 * 3.7.0, exchange part 3h: a voucher refused by the head office, or not checked because it does not answer, at the
	 * payment page's check or at the sale (another store's voucher, or the store's own refused there). Not for
	 * FOREIGN_VOUCHER_UNKNOWN: a number no store has is no attempt worth a row. Written at once: the request's
	 * transaction has rolled back.
	 * @param gesture what the request did, e.g. "Vente"
	 * @param amount the amount asked at the sale, null at the check
	 */
	public void foreignVoucherRefused(String voucherNumber, CodedRefusal refusal, String gesture, Double amount) {
		if (refusal == null || !countsAsVoucherRefusal(refusal.getCode())) {
			return;
		}
		run("FOREIGN_VOUCHER_REFUSED", () -> {
			Map<String, Object> params = refusal.getParams() == null ? Collections.emptyMap() : refusal.getParams();
			String number = blank(voucherNumber) ? null : voucherNumber.trim();
			Object store = params.get("storeCode");
			String text = gesture + " refusée" + (number != null ? ", bon " + number : "")
					+ (store != null ? " du magasin " + store : "") + (amount != null ? ", " + money(amount) : "") + " : "
					+ voucherReason(refusal.getCode(), params) + ".";
			NewEvent event = NewEvent.of(EventCode.FOREIGN_VOUCHER_REFUSED).subject(null, number)
					.change(null, refusal.getCode()).details(text);
			eventLog.writeNow(amount == null ? event : event.amount(amount));
		});
	}

	/** A refusal's amount as the event texts write money (12,500), anything else as it is. */
	private static String amountText(Object value) {
		return value instanceof Number ? money(((Number) value).doubleValue()) : String.valueOf(value);
	}

	/** A coded voucher refusal, except the unknown number. */
	static boolean countsAsVoucherRefusal(String code) {
		return code != null && !"FOREIGN_VOUCHER_UNKNOWN".equals(code);
	}

	/** Why, in French, for a store manager (the till's own sentence is serverErrors.&lt;code&gt;). */
	static String voucherReason(String code, Map<String, Object> params) {
		switch (code) {
			case "FOREIGN_VOUCHER_HEAD_OFFICE_OFFLINE":
				return "le headoffice ne répond pas";
			case "FOREIGN_VOUCHER_HEAD_OFFICE_REFUSED":
				return "refusé par le headoffice";
			case "FOREIGN_VOUCHER_NOT_ARRIVED":
				return "le bon n'est pas encore arrivé au headoffice";
			case "FOREIGN_VOUCHER_AMBIGUOUS":
				return "plusieurs magasins ont un bon de ce numéro" + (params.get("stores") != null ? " (" + params.get("stores") + ")" : "");
			case "FOREIGN_VOUCHER_STORE_OFF":
				return "le magasin du bon ne participe pas aux bons entre magasins";
			case "FOREIGN_VOUCHER_STORE_OFFLINE":
				return "le magasin du bon ne communique plus avec le headoffice";
			case "FOREIGN_VOUCHER_EXPIRED":
				return "bon expiré";
			case "FOREIGN_VOUCHER_USED_UP":
				return "il ne reste rien sur le bon";
			case "FOREIGN_VOUCHER_OVER":
				return "montant trop élevé" + (params.get("rest") != null ? ", reste " + amountText(params.get("rest")) : "");
			case "FOREIGN_VOUCHER_USE_CONFIRMED":
				return "utilisation déjà confirmée";
			case "FOREIGN_VOUCHERS_OFF":
				return "ce magasin ne participe pas aux bons entre magasins";
			case "FOREIGN_VOUCHER_NO_SALES_PUSH":
				return "ce magasin n'envoie pas ses ventes au headoffice";
			default:
				return code;
		}
	}

	/** A return done (process-return): the badge's owner when one allowed it comes by itself. */
	public void returnDone(ReturnHeader done, int lineCount) {
		run("RETURN_DONE", () -> {
			SalesHeader original = done.getOriginalSalesHeader();
			String refund = done.getReturnType() == ReturnType.RETURN_VOUCHER ? "en bon d'achat" : "en espèces";
			String text = "Retour " + done.getReturnNumber()
					+ (original != null ? " du ticket " + original.getSalesNumber() : foreignTicket(done)) + " : " + lines(lineCount) + ", "
					+ money(done.getTotalReturnAmount()) + " remboursés " + refund
					+ (blank(done.getNotes()) ? "." : ". Note : " + done.getNotes().trim());
			CashierSession session = done.getCashierSession();
			eventLog.write(NewEvent.of(EventCode.RETURN_DONE).subject(done.getId(), done.getReturnNumber())
					.session(session == null ? null : session.getId(), session == null ? null : session.getSessionNumber())
					.amount(done.getTotalReturnAmount()).details(text));
		});
	}

	/**
	 * 3.7.0, exchange part 1b: an exchange done (POST /exchange): the ticket given back, the return, the new ticket, the
	 * credit (the amount), the new total, the difference paid, and the rest kept as a voucher or given up. Its subject is
	 * the return; the return writes no RETURN_DONE, the new ticket its SALE_VALIDATED as any sale.
	 */
	public void exchangeDone(ReturnHeader done, SalesHeader sale, double credit, double differencePaid, double rest,
			boolean restKept, String voucherNumber) {
		run("EXCHANGE_DONE", () -> {
			SalesHeader original = done.getOriginalSalesHeader();
			StringBuilder text = new StringBuilder("Échange");
			if (original != null) {
				text.append(" du ticket ").append(original.getSalesNumber());
			} else {
				text.append(foreignTicket(done)); // 3.7.0, exchange 2c
			}
			text.append(" : retour ").append(done.getReturnNumber()).append(" (avoir ").append(money(credit))
					.append("), nouveau ticket ").append(sale.getSalesNumber()).append(" (total ")
					.append(money(sale.getTotalAmount())).append(")");
			if (positive(differencePaid)) {
				text.append(", différence payée ").append(money(differencePaid));
			}
			if (positive(rest)) {
				text.append(", reste ").append(money(rest)).append(restKept
						? " gardé en bon de retour " + voucherNumber
						: " abandonné par le client (bon de retour non autorisé)");
			}
			text.append(blank(done.getNotes()) ? "." : ". Note : " + done.getNotes().trim());
			CashierSession session = done.getCashierSession();
			eventLog.write(NewEvent.of(EventCode.EXCHANGE_DONE).subject(done.getId(), done.getReturnNumber())
					.session(session == null ? null : session.getId(), session == null ? null : session.getSessionNumber())
					.amount(credit).details(text.toString()));
		});
	}

	/**
	 * 3.7.0, exchange step 2 fixes: a refused attempt between stores, a FOREIGN_* refusal: a ticket of another store
	 * looked up, given back in an exchange or in a return, or the store's own ticket already returned in another store
	 * (OwnReturnGuard). Not for FOREIGN_TICKET_UNKNOWN: a number no store has (mistyped, or not sent up yet) is no attempt
	 * worth a row. Written at once: the request's transaction has rolled back.
	 * @param gesture what the request did, e.g. "Échange"
	 */
	public void foreignReturnRefused(String ticketNumber, CodedRefusal refusal, String gesture) {
		if (refusal == null || !countsAsForeignRefusal(refusal.getCode())) {
			return;
		}
		run("FOREIGN_RETURN_REFUSED", () -> {
			Map<String, Object> params = refusal.getParams() == null ? Collections.emptyMap() : refusal.getParams();
			String number = blank(ticketNumber) ? null : ticketNumber.trim();
			Object store = params.get("storeCode");
			String text = gesture + " refusé" + (number != null ? ", ticket " + number : "")
					+ (store != null ? " du magasin " + store : "") + " : " + foreignReason(refusal.getCode(), params) + ".";
			eventLog.writeNow(NewEvent.of(EventCode.FOREIGN_RETURN_REFUSED).subject(null, number)
					.change(null, refusal.getCode()).details(text));
		});
	}

	/** A FOREIGN_* code, except the unknown ticket. */
	static boolean countsAsForeignRefusal(String code) {
		return code != null && code.startsWith("FOREIGN_") && !"FOREIGN_TICKET_UNKNOWN".equals(code);
	}

	/** Why, in French, for a store manager (the till's own sentence is serverErrors.&lt;code&gt;). */
	static String foreignReason(String code, Map<String, Object> params) {
		switch (code) {
			case "FOREIGN_RETURN_OVER":
				return "déjà retourné dans un autre magasin"
						+ (params.get("stores") != null ? " (" + params.get("stores") + ")" : "")
						+ (params.get("itemCode") != null ? ", article " + params.get("itemCode") : "")
						+ (params.get("requested") != null ? ", demandé " + params.get("requested") : "")
						+ (params.get("remaining") != null ? ", reste " + params.get("remaining") : "");
			case "FOREIGN_HEAD_OFFICE_OFFLINE":
				return "le headoffice ne répond pas";
			case "FOREIGN_HEAD_OFFICE_REFUSED":
				return "refusé par le headoffice";
			case "FOREIGN_TICKET_AMBIGUOUS":
				return "plusieurs magasins ont un ticket de ce numéro";
			case "FOREIGN_TICKET_STORE_OFF":
				return "le magasin vendeur ne participe pas aux échanges entre magasins";
			case "FOREIGN_RETURNS_OFF":
				return "ce magasin ne participe pas aux échanges entre magasins au headoffice";
			case "FOREIGN_CONVENTION_TICKET":
				return "ticket vendu avec une carte de convention";
			case "FOREIGN_LOYALTY_TICKET":
				return "ticket vendu avec une carte de fidélité que ce magasin ne peut pas reprendre";
			case "FOREIGN_LOYALTY_MEMBER_UNKNOWN":
				return "la carte de fidélité" + (params.get("cardNumber") != null ? " " + params.get("cardNumber") : "")
						+ " n'est pas connue dans ce magasin";
			case "FOREIGN_LOYALTY_BASE_UNKNOWN":
				return "la base des points du ticket n'est pas connue";
			case "FOREIGN_ITEM_UNKNOWN":
				return "article" + (params.get("itemCode") != null ? " " + params.get("itemCode") : "")
						+ " inconnu dans ce magasin";
			case "FOREIGN_EXCHANGE_ONLY":
				return "un ticket d'un autre magasin se reprend en échange seulement";
			case "FOREIGN_RETURN_LINE_UNKNOWN":
				return "ligne inconnue sur le ticket du headoffice";
			case "FOREIGN_RETURN_INVALID":
				return "retour refusé par le headoffice";
			default:
				return code;
		}
	}

	// ─── Cash ────────────────────────────────────────────────────────

	/** A cash movement recorded: its type, amount, note; who allowed it when a badge did. */
	public void cashMovement(CashMovement movement) {
		run("CASH_MOVEMENT", () -> {
			String kind = movement.getType() == null ? "Mouvement" : label(movement.getType().name());
			String text = kind + " de " + money(movement.getAmount()) + " (" + movement.getNumber() + ")"
					+ (blank(movement.getAuthorisationNumber()) ? ""
							: ". N° d'autorisation : " + movement.getAuthorisationNumber().trim()) // 3.9.1
					+ (blank(movement.getNote()) ? "." : ". Note : " + movement.getNote().trim());
			CashierSession session = movement.getCashierSession();
			NewEvent event = NewEvent.of(EventCode.CASH_MOVEMENT).subject(movement.getId(), movement.getNumber())
					.session(session == null ? null : session.getId(), session == null ? null : session.getSessionNumber())
					.change(null, movement.getType() == null ? null : movement.getType().name())
					.amount(movement.getAmount()).details(text);
			if (movement.getGrantedBy() == GrantedBy.BADGE && movement.getAuthorisedBy() != null) {
				event.authorisedBy(movement.getAuthorisedBy());
			}
			eventLog.write(event);
		});
	}

	// ─── Sessions ────────────────────────────────────────────────────

	/** A session opened, and its opening gap when the amount typed is not the float left in the drawer. */
	public void sessionOpened(CashierSession session, OpeningFloat opening) {
		sessionOpened(session, opening, null);
	}

	/**
	 * The same; {@code lastClosing}: what the drawer's last clôture left in it, said in the text (fixes after the test
	 * round: "fond 20,000, tiroir laissé à 0,000"); null without one. No gap event for it: the 3.2.0 écart is unchanged.
	 */
	public void sessionOpened(CashierSession session, OpeningFloat opening, ClosingWithdrawal lastClosing) {
		sessionOpened(session, opening, lastClosing, null);
	}

	/**
	 * The same; {@code forMachine} (3.9.0, "passation de caisse"): the POS machine a responsible opened the session for, its
	 * drawer held by nobody: SESSION_OPENED_FOR_MACHINE instead of SESSION_OPENED, on that machine (the request comes from
	 * the back office), the opener as the user; null: a cashier opened it at the till.
	 */
	public void sessionOpened(CashierSession session, OpeningFloat opening, ClosingWithdrawal lastClosing,
			PosMachine forMachine) {
		run("SESSION_OPENED", () -> {
			String left = lastClosing == null || lastClosing.getAmountLeft() == null ? ""
					: " (tiroir laissé à " + money(lastClosing.getAmountLeft()) + " à la clôture"
							+ (lastClosing.getSession() != null && lastClosing.getSession().getSessionNumber() != null
									? " de " + lastClosing.getSession().getSessionNumber() : "")
							+ ")";
			boolean fixed = opening != null && opening.getSourceSession() == null; // 3.9.0: the fixed opening amount
			if (forMachine == null) {
				eventLog.write(sessionEvent(EventCode.SESSION_OPENED, session).amount(session.getOpeningCash())
						.details("Session ouverte avec un fond de caisse de " + money(session.getOpeningCash()) + left + "."));
			} else {
				String gap = opening == null || opening.getOpeningGap() == null ? "aucun montant proposé"
						: (fixed ? "montant fixe proposé " : "montant proposé ") + money(opening.getProposedFloat()) + ", "
								+ (Math.abs(opening.getOpeningGap()) > DIFFERENCE ? "écart " + signed(opening.getOpeningGap())
										: "sans écart");
				eventLog.write(sessionEvent(EventCode.SESSION_OPENED_FOR_MACHINE, session)
						.machine(forMachine.getId(), forMachine.getName()).amount(session.getOpeningCash())
						.details("Session ouverte pour le poste « " + forMachine.getName() + " », en attente d'un caissier, avec"
								+ " un fond de caisse de " + money(session.getOpeningCash()) + left + " ; " + gap + "."));
			}
			if (opening != null && opening.getOpeningGap() != null && Math.abs(opening.getOpeningGap()) > DIFFERENCE) {
				NewEvent gapEvent = sessionEvent(EventCode.SESSION_OPENING_GAP, session);
				if (forMachine != null) {
					gapEvent.machine(forMachine.getId(), forMachine.getName());
				}
				eventLog.write(gapEvent.change(money(opening.getProposedFloat()), money(session.getOpeningCash()))
						.amount(opening.getOpeningGap())
						.details("Écart à l'ouverture : " + (fixed ? "montant fixe d'ouverture " : "fond laissé dans le tiroir ")
								+ money(opening.getProposedFloat())
								+ ", fond saisi " + money(session.getOpeningCash()) + ", écart "
								+ signed(opening.getOpeningGap()) + "."));
			}
		});
	}

	/**
	 * A session closed by its cashier: with a difference when the cash counted is not the cash expected (above 0.01,
	 * whatever ENABLE_CASH_DISCREPANCY_CHECK says), the difference (counted − expected) as the amount. 3.9.0, a drawer
	 * counted at a change of cashier ({@code own}, else null): the closing cashier's own part, the session's total in the text.
	 */
	public void sessionClosed(CashierSession session, Double expected, Double counted, HolderDifferences.Closing own) {
		run("SESSION_CLOSED", () -> {
			if (own != null) {
				sessionClosedOwnPart(session, expected, counted, own);
				return;
			}
			if (expected != null && counted != null && Math.abs(counted - expected) > DIFFERENCE) {
				double difference = counted - expected;
				eventLog.write(sessionEvent(EventCode.SESSION_CLOSED_WITH_DIFFERENCE, session)
						.change(money(expected), money(counted)).amount(difference)
						.details("Session clôturée avec un écart : espèces attendues " + money(expected) + ", comptées "
								+ money(counted) + ", écart " + signed(difference)
								+ (difference < 0 ? " (manquant)." : " (excédent).")));
				return;
			}
			eventLog.write(sessionEvent(EventCode.SESSION_CLOSED, session).change(money(expected), money(counted))
					.amount(counted).details("Session clôturée sans écart : espèces attendues " + money(expected)
							+ ", comptées " + money(counted) + "."));
		});
	}

	private void sessionClosedOwnPart(CashierSession session, Double expected, Double counted,
			HolderDifferences.Closing own) {
		double difference = own.getPart().getDifference();
		double total = counted - expected;
		boolean differs = Math.abs(difference) > DIFFERENCE;
		eventLog.write(sessionEvent(differs ? EventCode.SESSION_CLOSED_WITH_DIFFERENCE : EventCode.SESSION_CLOSED, session)
				.change(money(own.getExpected()), money(counted)).amount(differs ? difference : counted)
				.details("Session clôturée " + (differs ? "avec un écart" : "sans écart") + " depuis le dernier comptage :"
						+ " espèces attendues " + money(own.getExpected()) + ", comptées " + money(counted)
						+ (differs ? ", écart " + signed(difference) + (difference < 0 ? " (manquant)" : " (excédent)") : "")
						+ (differs && own.getPart().isShared() ? ", partagé entre " + String.join(" et ", own.getPart().names())
								: "")
						+ ". Écart total de la session : "
						+ (Math.abs(total) > DIFFERENCE ? signed(total) : "aucun") + "."));
	}

	/**
	 * 3.11.0 (ZEN): the cashier's closing changed the system amounts the till showed: one event, each method changed
	 * ("Carte : système 120,000 → déclaré 100,000"; a scanned-tickets method with its numbers of tickets), the totals as
	 * the change, the amount the difference declared − system of those methods. Written after SESSION_CLOSED.
	 */
	public void closingAmountsChanged(CashierSession session, List<SessionSystemAmounts.Change> changes) {
		run("SESSION_AMOUNTS_CHANGED", () -> {
			double system = 0;
			double declared = 0;
			List<String> parts = new ArrayList<>();
			for (SessionSystemAmounts.Change change : changes) {
				system += change.getSystemAmount();
				declared += change.getDeclaredAmount();
				parts.add(change.getName() + " : système " + declaredText(change.getSystemCount(), change.getSystemAmount())
						+ " → déclaré " + declaredText(change.getDeclaredCount(), change.getDeclaredAmount()));
			}
			eventLog.write(sessionEvent(EventCode.SESSION_AMOUNTS_CHANGED, session).change(money(system), money(declared))
					.amount(Quantities.roundAmount(declared - system))
					.details("Montants modifiés à la clôture de la session " + session.getSessionNumber() + " : "
							+ String.join(" ; ", parts) + "."));
		});
	}

	private static String declaredText(Long tickets, double amount) {
		return tickets == null ? money(amount) : tickets + (tickets > 1 ? " tickets, " : " ticket, ") + money(amount);
	}

	/** A session finally closed by a responsible: his count against the cashier's, the drawer's withdrawal. */
	public void sessionVerified(CashierSession session, UserAccount responsible, ClosingWithdrawal withdrawal) {
		run("SESSION_VERIFIED", () -> {
			StringBuilder text = new StringBuilder("Clôture définitive de la session ").append(session.getSessionNumber())
					.append(" : compté par la caisse ").append(money(session.getPosUserClosureCash()))
					.append(", par le responsable ").append(money(session.getResponsibleClosureCash()));
			if (withdrawal != null) {
				text.append(". Retrait du tiroir : ").append(money(withdrawal.getAmountTaken())).append(" retiré, ")
						.append(money(withdrawal.getAmountLeft())).append(" laissé");
			}
			if (!blank(session.getVerificationNotes())) {
				text.append(". Note : ").append(session.getVerificationNotes().trim());
			}
			text.append('.');
			NewEvent event = sessionEvent(EventCode.SESSION_VERIFIED, session)
					.change(money(session.getPosUserClosureCash()), money(session.getResponsibleClosureCash()))
					.amount(session.getResponsibleClosureCash()).details(text.toString());
			if (responsible != null) {
				event.user(responsible);
			}
			eventLog.write(event);
		});
	}

	/**
	 * Step 3: a session opened while the previous session of its drawer is closed but not verified (allowed when
	 * VERIFY_PREVIOUS_SESSION_BEFORE_OPENING is off; refused, so no event, when it is on).
	 */
	public void sessionOpenedPreviousUnverified(CashierSession session, CashierSession previous) {
		run("SESSION_OPENED_PREVIOUS_UNVERIFIED", () -> {
			String cashier = previous.getCashier() != null ? AccessEvents.who(previous.getCashier()) : null;
			eventLog.write(sessionEvent(EventCode.SESSION_OPENED_PREVIOUS_UNVERIFIED, session)
					.change(previous.getSessionNumber(), session.getSessionNumber())
					.details("Session " + session.getSessionNumber() + " ouverte alors que la session précédente du tiroir, "
							+ previous.getSessionNumber() + (cashier != null ? " (" + cashier + ")" : "")
							+ ", est clôturée mais pas encore vérifiée par un responsable."));
		});
	}

	// ─── Member prices (3.10.0, B4) ──────────────────────────────────

	/** A held ticket saved or paid without the member price its member no longer gets: with the save. */
	public void memberPriceRemoved(SalesHeader ticket, MemberSaleCheck.Removed removed, String cartId) {
		run("MEMBER_PRICE_REMOVED", () -> eventLog.write(memberPrice(removed, cartId, null)
				.session(sessionId(ticket), sessionNumber(ticket))));
	}

	/**
	 * A save refused because the member no longer qualifies (MEMBER_SALE_NOT_QUALIFIED), when the refusal says what is lost:
	 * written at once, the request's transaction has rolled back.
	 * @param gesture what the request did, e.g. "Vente"
	 */
	public void memberPriceRefused(MemberSaleRefusal refusal, String gesture, String cartId) {
		if (refusal.getRemoved() == null) {
			return;
		}
		run("MEMBER_PRICE_REMOVED", () -> eventLog.writeNow(memberPrice(refusal.getRemoved(), cartId, gesture)));
	}

	private static NewEvent memberPrice(MemberSaleCheck.Removed removed, String cartId, String gesture) {
		String member = removed.member != null ? removed.member : "n° " + removed.memberId;
		return NewEvent.of(EventCode.MEMBER_PRICE_REMOVED).subject(removed.ticketId, removed.ticketNumber).cart(cartId)
				.change(null, removed.reason.name()).amount(removed.amount)
				.details("Prix membre retiré" + (removed.ticketNumber != null ? " du ticket " + removed.ticketNumber : "")
						+ (gesture != null ? " (" + gesture + ")" : "") + " : remise de " + money(removed.amount)
						+ ", promotion « " + removed.promotion + " », membre " + member + " : " + reason(removed.reason) + ".");
	}

	/** Why the member no longer gets the price, in French. */
	static String reason(MemberPromotions.Refusal reason) {
		switch (reason) {
			case NO_MEMBER:
				return "aucun membre sur le ticket";
			case LOYALTY_OFF:
				return "le programme de fidélité est désactivé";
			case MEMBER_GONE:
				return "le membre n'existe plus";
			case MEMBER_INACTIVE:
				return "le membre est désactivé";
			case LEVEL:
				return "son niveau n'est pas concerné par la promotion";
			default:
				return reason.name();
		}
	}

	/**
	 * 3.12.0: a ticket refused because the discount of its items was lowered or stopped while the cart was open
	 * (ITEM_DISCOUNT_CHANGED): one event, written at once, the request's transaction has rolled back.
	 * @param gesture what the request did, e.g. "Vente"
	 */
	public void itemDiscountRefused(ItemDiscountChangedRefusal refusal, String gesture, String cartId) {
		run("ITEM_DISCOUNT_CHANGED", () -> {
			List<String> before = new ArrayList<>();
			List<String> after = new ArrayList<>();
			List<String> text = new ArrayList<>();
			for (Object each : (List<?>) refusal.getParams().get("lines")) {
				Map<?, ?> line = (Map<?, ?>) each;
				String sent = percent(line.get("sent"));
				String now = percent(line.get("now"));
				before.add(line.get("itemCode") + " : " + sent);
				after.add(line.get("itemCode") + " : " + now);
				text.add(line.get("itemCode") + " (" + line.get("itemName") + ") " + (line.get("sent") == null || sent.equals(now)
						? "un montant " + (Boolean.TRUE.equals(line.get("raised")) ? "au-dessous" : "au-dessus") + " de sa remise de " + now : sent + " → " + now));
			}
			SalesHeader ticket = refusal.getTicket();
			String number = ticket == null ? null : ticket.getSalesNumber();
			eventLog.writeNow(NewEvent.of(EventCode.ITEM_DISCOUNT_CHANGED).subject(ticket == null ? null : ticket.getId(), number)
					.cart(cartId).change(String.join(", ", before), String.join(", ", after))
					.details("Remise changée pendant la vente, ticket " + (number == null ? "" : number + " ") + "refusé (" + gesture
							+ ") : " + String.join(", ", text) + "."));
		});
	}

	/** 28.57142857: "28,571 %"; none: "0 %". */
	private static String percent(Object percentage) {
		return new java.text.DecimalFormat("0.###", new java.text.DecimalFormatSymbols(Locale.FRANCE))
				.format(percentage == null ? 0 : percentage) + " %";
	}

	// ─── Till rights refused at the request ──────────────────────────

	/**
	 * Step 3: a request refused 403 TILL_RIGHT_REQUIRED (the role does not hold the right and no valid grant came with
	 * it). Written at once: the request's transaction has rolled back.
	 * @param gesture what the request did, e.g. "Vente"
	 */
	public void tillRightRefused(TillRightRequiredException refusal, String gesture) {
		run("TILL_RIGHT_REFUSED", () -> {
			BadgePermission action = refusal.getAction();
			eventLog.writeNow(NewEvent.of(EventCode.TILL_RIGHT_REFUSED)
					.subject(action != null ? action.name() : null, AccessEvents.actionLabel(action))
					.change(null, refusal.getReason() != null ? refusal.getReason().name() : null)
					.details("Refusé à la requête (" + gesture + ") : droit « " + AccessEvents.actionLabel(action) + " »"
							+ (refusal.getLineIndex() != null ? " (ligne " + (refusal.getLineIndex() + 1) + ")" : "")
							+ ", " + reason(refusal.getReason()) + "."));
		});
	}

	/** Why no grant counted, in French (TillRightRequiredException.Reason). */
	static String reason(TillRightRequiredException.Reason reason) {
		if (reason == null) {
			return "refusé";
		}
		switch (reason) {
			case NO_GRANT:
				return "le rôle n'a pas ce droit et aucun badge n'accompagnait la requête";
			case GRANT_UNKNOWN:
				return "autorisation de badge inconnue";
			case GRANT_USED:
				return "autorisation de badge déjà utilisée";
			case GRANT_EXPIRED:
				return "autorisation de badge expirée";
			case GRANT_OTHER_SESSION:
				return "autorisation de badge d'une autre session";
			case GRANT_OTHER_ACTION:
				return "autorisation de badge donnée pour une autre action";
			default:
				return reason.name();
		}
	}

	// ─── Texts ───────────────────────────────────────────────────────

	private static NewEvent sessionEvent(EventCode code, CashierSession session) {
		return NewEvent.of(code).subject(session.getId(), session.getSessionNumber())
				.session(session.getId(), session.getSessionNumber());
	}

	/** Runs one event's making: nothing at all when the module is off; a mistake (a missing value) is one WARN. */
	private void run(String what, Runnable making) {
		if (!eventLog.isOn()) {
			return;
		}
		try {
			making.run();
		} catch (RuntimeException e) {
			log.warn("Event log: {} not made ({})", what, e.toString());
		}
	}

	public static String money(Double amount) {
		return amount == null ? "—" : String.format(Locale.FRANCE, "%.3f", amount);
	}

	public static String signed(Double amount) {
		return amount == null ? "—" : (amount > 0 ? "+" : "") + money(amount);
	}

	static String lines(int count) {
		return count + (count > 1 ? " lignes" : " ligne");
	}

	private static String table(SalesHeader ticket) {
		return ticket.getTableNumber() == null ? "" : " (table " + ticket.getTableNumber() + ")";
	}

	private static String paymentsText(List<Payment> payments) {
		if (payments == null || payments.isEmpty()) {
			return null;
		}
		List<String> parts = new ArrayList<>();
		for (Payment payment : payments) {
			parts.add(name(payment.getPaymentMethod()) + " " + money(payment.getTotalAmount()));
		}
		return String.join(", ", parts);
	}

	private static String name(PaymentMethod method) {
		if (method == null) {
			return "—";
		}
		return !blank(method.getName()) ? method.getName() : method.getCode();
	}

	/** The cash movement types in French (CashMovementType). */
	private static String label(String type) {
		switch (type) {
			case "PRELEVEMENT":
				return "Prélèvement";
			case "DEPENSE":
				return "Dépense";
			case "APPORT":
				return "Apport";
			default:
				return type;
		}
	}

	private static Long sessionId(SalesHeader ticket) {
		return ticket.getCashierSession() != null ? ticket.getCashierSession().getId() : ticket.getCashierSessionId();
	}

	private static String sessionNumber(SalesHeader ticket) {
		return ticket.getCashierSession() != null ? ticket.getCashierSession().getSessionNumber() : null;
	}

	private static boolean positive(Double value) {
		return value != null && value > 0.0005;
	}

	private static boolean blank(String text) {
		return text == null || text.trim().isEmpty();
	}
}
