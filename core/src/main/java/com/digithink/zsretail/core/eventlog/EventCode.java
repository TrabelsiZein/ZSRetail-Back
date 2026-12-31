package com.digithink.zsretail.core.eventlog;

import static com.digithink.zsretail.core.eventlog.EventImportance.ALERT;
import static com.digithink.zsretail.core.eventlog.EventImportance.NOTABLE;
import static com.digithink.zsretail.core.eventlog.EventImportance.STEP;

/**
 * 3.4.0, the catalogue of the event log: every event the application writes, with its subject type and its importance.
 * The importance is decided here, never by the caller nor by the till. A new event is one entry here plus one line where
 * the gesture happens ({@code EventLog.write}). The table stores the code as text (event_log.code): an entry removed
 * later leaves its rows readable. Who writes each event: docs/modules/event-log.md.
 */
public enum EventCode {

	// ── The till: the cart before validation (sent by the till) ──
	CART_LINE_ADDED(EventSubject.CART, STEP, "Ligne ajoutée"),
	CART_QTY_RAISED(EventSubject.CART, STEP, "Quantité augmentée"),
	CART_QTY_LOWERED(EventSubject.CART, NOTABLE, "Quantité diminuée"),
	CART_LINE_DELETED(EventSubject.CART, NOTABLE, "Ligne supprimée"),
	CART_CLEARED(EventSubject.CART, NOTABLE, "Panier vidé"),
	LINE_DISCOUNT(EventSubject.CART, NOTABLE, "Remise sur la ligne"),
	CART_DISCOUNT(EventSubject.CART, NOTABLE, "Remise sur le total"),
	/** Step 5, sent by the till: a logout with lines in the cart (the cart is not emptied: a gap kept for later). */
	CART_LEFT_AT_LOGOUT(EventSubject.CART, NOTABLE, "Panier laissé à la déconnexion"),
	/** Step 5, sent by the till when it opens again: a cart with lines lost with a page reload (scan + refresh). */
	CART_LOST_ON_RELOAD(EventSubject.CART, NOTABLE, "Panier perdu au rechargement"),
	/** Step 5b, sent by the till: a promo code added to the cart (the cart total before -> after). */
	PROMO_CODE_ADDED(EventSubject.CART, NOTABLE, "Code promo ajouté"),
	/** Step 5b, sent by the till: a promo code taken off the cart. */
	PROMO_CODE_REMOVED(EventSubject.CART, NOTABLE, "Code promo retiré"),
	/**
	 * 3.10.0, sent by the till: a promo code the till itself takes off the cart because it no longer applies (the member, its
	 * level, the promotion switched off or ended), never a cashier's gesture. The reason in the change's after.
	 */
	PROMO_CODE_DROPPED(EventSubject.CART, NOTABLE, "Code promo retiré automatiquement"),
	/** Step 5b, sent by the till: the cart's customer chosen or changed (old -> new, the total before -> after). */
	CART_CUSTOMER_CHANGED(EventSubject.CART, NOTABLE, "Client du panier changé"),
	/**
	 * 3.6.0, conventions C6, sent by the till: a convention card set on the ticket from the card window (one line when it
	 * replaces another card, the previous one named). The convention's code and the card partly hidden, never its number.
	 */
	CONVENTION_CARD_SET(EventSubject.CART, NOTABLE, "Carte de convention mise sur le ticket"),
	/** C6, sent by the till: the card taken off the ticket with its "x" (the badge, the window, Payment). */
	CONVENTION_CARD_REMOVED(EventSubject.CART, NOTABLE, "Carte de convention retirée du ticket"),
	/** C6, sent by the till: a convention card refused in the window (blocked, its convention not in force), its reason. */
	CONVENTION_CARD_REFUSED(EventSubject.CART, NOTABLE, "Carte de convention refusée à la caisse"),
	/**
	 * 3.6.0, conventions limits L4b, sent by the till: the card's limit reached or the ticket capped (newValue the reason:
	 * USES_PER_DAY, USES_PER_MONTH, AMOUNT_PER_MONTH, AMOUNT_CAPPED; AT_SAVE for the save's 409), once per ticket and per
	 * reason. The convention's code and the card partly hidden only, as the card events.
	 */
	CONVENTION_LIMIT_REACHED(EventSubject.CART, NOTABLE, "Plafond de convention atteint à la caisse"),

	// ── Tickets ──
	PENDING_SAVED(EventSubject.TICKET, STEP, "Ticket mis en attente"),
	/** Sent by the till: taking a pending ticket back changes nothing on the server. */
	PENDING_TAKEN_BACK(EventSubject.TICKET, STEP, "Ticket en attente repris"),
	PENDING_DELETED(EventSubject.TICKET, NOTABLE, "Ticket en attente supprimé"),
	SALE_VALIDATED(EventSubject.TICKET, STEP, "Vente validée"),
	/**
	 * 3.10.0, promotions for loyalty members, step B4 (MemberSaleCheck): a ticket loses its member price because its member
	 * no longer qualifies (deactivated, gone, its level no longer included, loyalty off). A held ticket: when it is saved
	 * or paid without it. A new sale: at the refusal (409), without a ticket number. The reason in the change's after.
	 */
	MEMBER_PRICE_REMOVED(EventSubject.TICKET, NOTABLE, "Prix membre retiré du ticket"),
	/**
	 * 3.12.0, discounts per item (TillRightsGuard): a ticket refused (409) because an item's discount was lowered or stopped while
	 * the cart was open; the items with the percentage sent and the one of now.
	 */
	ITEM_DISCOUNT_CHANGED(EventSubject.TICKET, NOTABLE, "Remise changée pendant la vente"),
	/** Sent by the page that prints the duplicate: the ticket printer opens the drawer on every print. */
	RECEIPT_REPRINTED(EventSubject.TICKET, ALERT, "Ticket réimprimé"),
	PAYMENT_CHANGED(EventSubject.TICKET, ALERT, "Paiement modifié"),

	// ── Returns ──
	RETURN_DONE(EventSubject.RETURN, NOTABLE, "Retour effectué"),
	/** Sent by the page that prints the voucher's duplicate (the drawer opens, as for a ticket). */
	RETURN_VOUCHER_REPRINTED(EventSubject.RETURN, ALERT, "Bon de retour réimprimé"),
	/**
	 * 3.7.0, exchange part 1b (ExchangeService): the ticket given back, the return, the new ticket, the credit, the new
	 * total, the difference paid, the rest (kept as a voucher or given up). Its return writes no RETURN_DONE.
	 */
	EXCHANGE_DONE(EventSubject.RETURN, NOTABLE, "Échange effectué"),
	/**
	 * 3.7.0, exchange step 2, part 2d (OwnReturnGuard): a return or an exchange of the store's own ticket saved without
	 * the head office's check of the other stores' returns (offline, too slow, another refusal); its copy leaves with the
	 * scheduled push.
	 */
	RETURN_NOT_CHECKED(EventSubject.RETURN, ALERT, "Retour non vérifié par le headoffice"),
	/**
	 * 3.7.0, exchange step 2 fixes (TillEvents.foreignReturnRefused): a refused attempt between stores, its FOREIGN_*
	 * code in the change's after: a ticket of another store looked up, exchanged or returned, or the store's own ticket
	 * already returned in another store. Never for a number no store has (FOREIGN_TICKET_UNKNOWN). Written at once.
	 */
	FOREIGN_RETURN_REFUSED(EventSubject.RETURN, ALERT, "Reprise entre magasins refusée"),
	/**
	 * 3.7.0, exchange step 3, part 3e (NetworkVouchers): a sale paid with the store's own voucher while the store takes
	 * part in the vouchers between stores, the head office not checked (offline, too slow, the voucher not there yet):
	 * the local balance was used, the other stores' uses not counted. Written after the commit.
	 */
	VOUCHER_NOT_CHECKED(EventSubject.TICKET, ALERT, "Bon non vérifié par le headoffice"),
	/**
	 * 3.7.0, exchange step 3, part 3h (NetworkVouchers): a sale paid with a voucher of another store, held at the head
	 * office: the voucher, its store, the amount and the rest after it. Written after the commit (a sale kept).
	 */
	FOREIGN_VOUCHER_USED(EventSubject.TICKET, NOTABLE, "Bon d'un autre magasin utilisé"),
	/**
	 * 3.7.0, part 3h (TillEvents.foreignVoucherRefused): a voucher refused by the head office or without its answer, at
	 * the payment page's check or at the sale: another store's voucher, or the store's own refused there (used up
	 * elsewhere, above its rest, ambiguous...). Its code in the change's after. Never for a number no store has
	 * (FOREIGN_VOUCHER_UNKNOWN). Written at once: the request's transaction has rolled back.
	 */
	FOREIGN_VOUCHER_REFUSED(EventSubject.TICKET, ALERT, "Bon refusé par le headoffice"),
	/**
	 * 3.7.0, exchange step 3, part 3f: a hold of a voucher never confirmed, released by hand at the head office (POST
	 * /admin/headoffice/voucher-holds/{id}/release). The event log is off on a head office in version 1: the use row keeps who
	 * released it (ho_voucher_use.released_by).
	 */
	VOUCHER_HOLD_RELEASED(EventSubject.TICKET, ALERT, "Réservation de bon libérée"),
	/**
	 * 3.7.0, exchange step 3, after the screen test (VoucherUsesDownHandler): a use of the store's voucher confirmed in
	 * another store, copied down, takes the voucher above its amount: it was also used here without the head office's
	 * check (VOUCHER_NOT_CHECKED). Its return as the subject, the amount over in the amount. Written with the use.
	 */
	VOUCHER_OVER_USED(EventSubject.RETURN, ALERT, "Bon utilisé au-delà de son montant"),

	// ── Cash ──
	CASH_MOVEMENT(EventSubject.CASH_MOVEMENT, NOTABLE, "Mouvement de caisse"),

	// ── Sessions and the store's day ──
	SESSION_OPENED(EventSubject.SESSION, STEP, "Session ouverte"),
	/** 3.9.0, "passation de caisse": a responsible opened the session of a POS machine, its drawer held by nobody. */
	SESSION_OPENED_FOR_MACHINE(EventSubject.SESSION, NOTABLE, "Session ouverte pour un poste"),
	/**
	 * 3.9.0, "passation de caisse" step 4a (store.cashierchange.service.DrawerEvents): a drawer nobody held, taken; the
	 * drawer passed from a cashier to another (both names, before and after); left by its cashier, nobody taking over;
	 * released because its cashier took the drawer of another POS machine. Subject and session: the drawer's.
	 */
	DRAWER_TAKEN(EventSubject.SESSION, NOTABLE, "Caisse prise"),
	CASHIER_CHANGED(EventSubject.SESSION, NOTABLE, "Changement de caissier"),
	DRAWER_LEFT(EventSubject.SESSION, NOTABLE, "Caisse quittée"),
	DRAWER_RELEASED(EventSubject.SESSION, NOTABLE, "Caisse libérée"),
	/**
	 * 3.9.0, "passation de caisse" step 6: the cash counted by the cashier who gives up the drawer (expected, counted); with
	 * a difference above 0.01 since the count before, an Alert with the difference as the amount; counted without a
	 * difference by the next cashier, in the place of one who could not; or not counted, by choice.
	 */
	DRAWER_COUNTED(EventSubject.SESSION, NOTABLE, "Tiroir compté"),
	DRAWER_COUNTED_WITH_DIFFERENCE(EventSubject.SESSION, ALERT, "Tiroir compté avec écart"),
	DRAWER_COUNTED_BY_NEXT(EventSubject.SESSION, NOTABLE, "Tiroir compté par le caissier suivant"),
	DRAWER_COUNT_SKIPPED(EventSubject.SESSION, NOTABLE, "Comptage du tiroir non fait"),
	/** A take refused (new value: the refusal's code); the refusals of one run from one address share a group. */
	DRAWER_TAKE_REFUSED(EventSubject.SESSION, NOTABLE, "Prise de caisse refusée"),
	/** The refusal that blocks the address and each call refused while it is blocked; the amount is their count. */
	DRAWER_TAKE_BLOCKED(EventSubject.SESSION, ALERT, "Prise de caisse bloquée"),
	/**
	 * 3.9.0 (store.draweropening.DrawerOpening): the button "Ouvrir le tiroir" of the closing or of the clôture. Recorded
	 * before its slip is printed, never after: not recorded, not opened (EventLog.record). Notable: above every level.
	 */
	CASH_DRAWER_OPENED(EventSubject.SESSION, NOTABLE, "Tiroir-caisse ouvert"),
	SESSION_OPENING_GAP(EventSubject.SESSION, NOTABLE, "Écart à l'ouverture"),
	/** Step 3: opened while the previous session of its drawer is closed but not verified. */
	SESSION_OPENED_PREVIOUS_UNVERIFIED(EventSubject.SESSION, NOTABLE, "Ouverte sans clôture de la précédente"),
	SESSION_CLOSED(EventSubject.SESSION, STEP, "Session fermée"),
	SESSION_CLOSED_WITH_DIFFERENCE(EventSubject.SESSION, ALERT, "Session fermée avec écart"),
	SESSION_VERIFIED(EventSubject.SESSION, NOTABLE, "Session clôturée"),
	/**
	 * 3.11.0 (ZEN): the cashier's closing changed the amounts the till showed (the payment methods ticked "show the system
	 * amount at the count"): one event for the closing, each method changed, its system amount and the amount declared.
	 */
	SESSION_AMOUNTS_CHANGED(EventSubject.SESSION, NOTABLE, "Montants modifiés à la clôture"),
	/** Sent by the till or the page that prints a session's ticket. */
	SESSION_TICKET_PRINTED(EventSubject.SESSION, STEP, "Ticket de session imprimé"),
	/** Sent by the page "Journée du magasin". */
	TICKET_X_PRINTED(EventSubject.STORE_DAY, STEP, "Ticket X imprimé"),
	TICKET_Z_PRINTED(EventSubject.STORE_DAY, NOTABLE, "Ticket Z imprimé"),

	// ── Till rights (badge or role) ──
	TILL_RIGHT_USED(EventSubject.TILL_RIGHT, STEP, "Droit de caisse utilisé"),
	TILL_RIGHT_REFUSED(EventSubject.TILL_RIGHT, ALERT, "Droit de caisse refusé"),

	// ── Logins ──
	LOGIN_OK(EventSubject.LOGIN, STEP, "Connexion"),
	/**
	 * The user of a POS machine in till mode proved who he is and went back to his admin pages: not a login. Written by
	 * the login request marked login-purpose TILL_ADMIN_RETURN (the popup of before 3.6.0; its wrong password stays a
	 * LOGIN_REFUSED, said in the text) and, 3.6.0, by the store's POST /pos-access when who enters is the POS machine's
	 * own user, by password or by badge (store.posaccess.PosAccessEvents). 3.6.0: named "Accès à la gestion", as the
	 * till's button (was "Retour à l'administration"; the code stays).
	 */
	ADMIN_RETURN_VERIFIED(EventSubject.LOGIN, STEP, "Accès à la gestion"),
	/**
	 * 3.6.0, "Gestion" from a POS machine (store.posaccess.PosAccessEvents, docs/modules/pos-management-access.md): a
	 * visit starts, someone who is not the POS machine's user enters the admin pages from it (the user: the visitor;
	 * new value: PASSWORD or BADGE; the session: the POS machine's user's).
	 */
	POS_VISIT_STARTED(EventSubject.LOGIN, NOTABLE, "Visite de gestion commencée"),
	/** The visit ends, the POS goes back to its user (new value: MANUAL, IDLE, EXPIRED, REOPENED or UNKNOWN). */
	POS_VISIT_ENDED(EventSubject.LOGIN, STEP, "Visite de gestion terminée"),
	/** POST /pos-access refused (new value: the refusal's code); the refusals of one run from one address share a group. */
	POS_ACCESS_REFUSED(EventSubject.LOGIN, NOTABLE, "Accès à la gestion refusé"),
	/**
	 * The refusal that blocks the address (the 5th in a row) and each call refused while it is blocked: the Alert of
	 * POS_ACCESS_REFUSED (a code has one importance), in the same group; the amount is the run's count of refusals.
	 */
	POS_ACCESS_BLOCKED(EventSubject.LOGIN, ALERT, "Accès à la gestion bloqué"),
	/** Step 4 (Zein): Notable, a typo at the morning login is not an Alert. */
	LOGIN_REFUSED(EventSubject.LOGIN, NOTABLE, "Connexion refusée"),
	/** Step 4: the 5th refused login in a row on one login or from one address (and each one after it). */
	LOGIN_REFUSED_REPEATED(EventSubject.LOGIN, ALERT, "Connexions refusées à répétition"),
	/** Step 3: POST /logout, which only writes this event (the token stays valid until it expires). */
	LOGOUT(EventSubject.LOGIN, STEP, "Déconnexion"),

	// ── Users, roles, badges ──
	USER_CREATED(EventSubject.USER, NOTABLE, "Utilisateur créé"),
	USER_UPDATED(EventSubject.USER, NOTABLE, "Utilisateur modifié"),
	USER_ROLE_CHANGED(EventSubject.USER, ALERT, "Rôle de l'utilisateur changé"),
	PASSWORD_CHANGED(EventSubject.USER, ALERT, "Mot de passe changé"),
	USER_ENABLED(EventSubject.USER, NOTABLE, "Utilisateur activé"),
	USER_DISABLED(EventSubject.USER, NOTABLE, "Utilisateur désactivé"),
	USER_DELETED(EventSubject.USER, ALERT, "Utilisateur supprimé"),
	BADGE_GENERATED(EventSubject.USER, NOTABLE, "Badge généré"),
	BADGE_REVOKED(EventSubject.USER, NOTABLE, "Badge révoqué"),
	BADGE_REACTIVATED(EventSubject.USER, NOTABLE, "Badge réactivé"),
	ROLE_CREATED(EventSubject.ROLE, NOTABLE, "Rôle créé"),
	ROLE_RIGHTS_CHANGED(EventSubject.ROLE, ALERT, "Droits d'un rôle changés"),
	/** Step 9: a role renamed, its rights the same (the events keep the role's name as text). */
	ROLE_RENAMED(EventSubject.ROLE, NOTABLE, "Rôle renommé"),
	ROLE_DELETED(EventSubject.ROLE, ALERT, "Rôle supprimé"),
	/**
	 * 3.13.0: on a store whose users are the head office's, a list received changed something here: the users and the roles created,
	 * taken over, changed, switched on or off (docs/modules/store-users.md). Nothing when the list changes nothing.
	 */
	USERS_RECEIVED(EventSubject.USER, ALERT, "Utilisateurs reçus du headoffice"),
	/** 3.13.0: such a list refused whole; the store keeps its users. Once for the same list. */
	USERS_REFUSED(EventSubject.USER, ALERT, "Utilisateurs du headoffice refusés"),
	/**
	 * 3.13.0: such a list held, it would switch off every active user of the head office the store has; and its confirmation by the
	 * store's administrator. Once for the same list.
	 */
	USERS_HELD(EventSubject.USER, ALERT, "Liste d'utilisateurs du headoffice retenue"),

	// ── Settings, prices, promotions ──
	SETTING_CHANGED(EventSubject.SETTING, NOTABLE, "Paramètre changé"),
	/** 3.13.0: company information received from the head office changed something here (one event for all that arrived together). */
	COMPANY_INFO_RECEIVED(EventSubject.SETTING, NOTABLE, "Informations société reçues du headoffice"),
	/**
	 * 3.14.0: an ERP job turned on or off, or its schedule changed, in the store or by the head office: one event for each value
	 * that really changes. Never its runs.
	 */
	ERP_JOB_CHANGED(EventSubject.SYNC, NOTABLE, "Tâche ERP modifiée"),
	/** 3.11.0: the store's list of notes and coins changed (one event for the whole change: the active lines before → after). */
	CASH_DENOMINATIONS_CHANGED(EventSubject.SETTING, NOTABLE, "Liste des billets et pièces changée"),
	PRICE_SAVED(EventSubject.PRICE, NOTABLE, "Prix enregistré"),
	PRICE_DELETED(EventSubject.PRICE, NOTABLE, "Prix supprimé"),
	OWN_PRICE_SET(EventSubject.ITEM, NOTABLE, "Prix propre fixé"),
	OWN_PRICE_GIVEN_BACK(EventSubject.ITEM, NOTABLE, "Prix propre rendu"),
	PROMOTION_SAVED(EventSubject.PROMOTION, NOTABLE, "Promotion enregistrée"),
	PROMOTION_DELETED(EventSubject.PROMOTION, NOTABLE, "Promotion supprimée"),

	/** Step 9: a local item's price changed on its card (not a sales price, not an own price). */
	ITEM_PRICE_CHANGED(EventSubject.ITEM, NOTABLE, "Prix d'un article changé"),
	/** Step 9: a payment method created or changed (its values before → after). */
	PAYMENT_METHOD_SAVED(EventSubject.PAYMENT_METHOD, NOTABLE, "Mode de paiement enregistré"),
	PAYMENT_METHOD_DELETED(EventSubject.PAYMENT_METHOD, NOTABLE, "Mode de paiement supprimé"),
	/**
	 * 3.12.0 (ZEN): on a store whose payment methods are the head office's, a list received changed something here: what it
	 * replaced, before and after (codes, names, methods switched off, send to the ERP, loyalty points, order, the four settings).
	 * An Alert: a code that changes is the one the closing sends to the ERP. Nothing when the list changes nothing.
	 */
	PAYMENT_METHODS_RECEIVED(EventSubject.PAYMENT_METHOD, ALERT, "Modes de paiement reçus du headoffice"),
	/** Step 9: points given or taken by hand on a member's account: money, an Alert. */
	LOYALTY_POINTS_ADJUSTED(EventSubject.LOYALTY, ALERT, "Points de fidélité ajustés"),
	LOYALTY_PROGRAM_SAVED(EventSubject.LOYALTY, NOTABLE, "Programme de fidélité enregistré"),
	LOYALTY_PROGRAM_DELETED(EventSubject.LOYALTY, NOTABLE, "Programme de fidélité supprimé"),
	/** 3.7.0, loyalty members step 2b: one real import run (the members imported in the amount, the counts and file in the details). */
	LOYALTY_MEMBERS_IMPORTED(EventSubject.LOYALTY, NOTABLE, "Adhérents fidélité importés"),
	/**
	 * 3.8.0, loyalty levels B5: a run of the levels (the night run or "run now") that changed at least one member's level
	 * (the members changed in the amount; who, the members checked, a reclassification or not in the details).
	 */
	LOYALTY_LEVELS_UPDATED(EventSubject.LOYALTY, NOTABLE, "Niveaux de fidélité mis à jour"),
	/** 3.5.0, ticket templates step 2: a template saved on "Modèles de tickets" (its values before → after). */
	TICKET_TEMPLATE_SAVED(EventSubject.TICKET_TEMPLATE, NOTABLE, "Modèle de ticket enregistré"),
	/** 3.5.0, ticket templates step 2: a template reset (its row deleted: the default prints again). */
	TICKET_TEMPLATE_RESET(EventSubject.TICKET_TEMPLATE, NOTABLE, "Modèle de ticket réinitialisé"),
	/**
	 * 3.5.0, step 5: the head office manages this store's templates now (the switch of its row turned on): the store's
	 * own templates kept aside (ticket_template_saved) and replaced by the head office's. An Alert: what prints changes.
	 */
	TICKET_TEMPLATES_MANAGED_ON(EventSubject.TICKET_TEMPLATE, ALERT, "Modèles de tickets gérés par le headoffice"),
	/** 3.5.0, step 5: the switch turned off: the templates received are kept, the store's own again, editable. */
	TICKET_TEMPLATES_MANAGED_OFF(EventSubject.TICKET_TEMPLATE, NOTABLE, "Modèles de tickets rendus au magasin"),
	/** 3.6.0, conventions step 1, part B3 (core.convention.service.ConventionEvents): a convention created, its values. */
	CONVENTION_CREATED(EventSubject.CONVENTION, NOTABLE, "Convention créée"),
	/** Its values changed (each field before → after); nothing when nothing changed. */
	CONVENTION_UPDATED(EventSubject.CONVENTION, NOTABLE, "Convention modifiée"),
	CONVENTION_SUSPENDED(EventSubject.CONVENTION, NOTABLE, "Convention suspendue"),
	CONVENTION_REACTIVATED(EventSubject.CONVENTION, NOTABLE, "Convention réactivée"),
	/** Only a convention without a card is deleted (decision 9): its values in the details. */
	CONVENTION_DELETED(EventSubject.CONVENTION, NOTABLE, "Convention supprimée"),
	/**
	 * 3.6.0, part B4: one generation run (subject the convention: its history shows its runs), the count in the amount
	 * column (AMOUNT_IS_COUNT), the first and last numbers and the numbers skipped in the details.
	 */
	CONVENTION_CARDS_GENERATED(EventSubject.CONVENTION, NOTABLE, "Cartes de convention générées"),
	/** One card added by hand, its number typed (a lost card replaced). */
	CONVENTION_CARD_ADDED(EventSubject.CONVENTION_CARD, NOTABLE, "Carte de convention ajoutée"),
	/** One per card (a card's history), only for the cards whose status really changed. */
	CONVENTION_CARD_BLOCKED(EventSubject.CONVENTION_CARD, NOTABLE, "Carte de convention bloquée"),
	CONVENTION_CARD_UNBLOCKED(EventSubject.CONVENTION_CARD, NOTABLE, "Carte de convention débloquée"),
	/** The holder's name and employee number before → after; the phone only as "modifié" (decision 15). */
	CONVENTION_CARD_HOLDER_CHANGED(EventSubject.CONVENTION_CARD, NOTABLE, "Titulaire d'une carte de convention modifié"),
	/** 3.6.0, part B5: one import run (subject the convention), the cards accepted in the amount, the refused in the details. */
	CONVENTION_CARDS_IMPORTED(EventSubject.CONVENTION, NOTABLE, "Cartes de convention importées"),
	/** One export for the card printer, the cards written in the amount (their first export stamped). */
	CONVENTION_CARDS_EXPORTED(EventSubject.CONVENTION, NOTABLE, "Cartes de convention exportées"),
	// ── Sellers (3.7.0, store.seller.service.SellerEvents; docs/modules/sellers.md) ──
	/** A seller created on the Sellers page: its code, name and card. */
	SELLER_CREATED(EventSubject.SELLER, NOTABLE, "Vendeur créé"),
	/** Its code or name changed (each field before → after); nothing when nothing changed. */
	SELLER_UPDATED(EventSubject.SELLER, NOTABLE, "Vendeur modifié"),
	SELLER_DEACTIVATED(EventSubject.SELLER, NOTABLE, "Vendeur désactivé"),
	SELLER_REACTIVATED(EventSubject.SELLER, NOTABLE, "Vendeur réactivé"),
	/** Only a seller no ticket line names is deleted (a used one is deactivated): its values in the details. */
	SELLER_DELETED(EventSubject.SELLER, NOTABLE, "Vendeur supprimé"),
	/** A new card for a seller (a lost card): the old number and the new one; the old card no longer reads. */
	SELLER_CARD_REPLACED(EventSubject.SELLER, NOTABLE, "Carte de vendeur remplacée"),
	/**
	 * 3.12.0 (ZEN): on a store whose sellers are the head office's, a list received changed something here: the sellers created,
	 * taken over, renamed, given another card, switched on or off. Nothing when the list changes nothing.
	 */
	SELLERS_RECEIVED(EventSubject.SELLER, NOTABLE, "Vendeurs reçus du headoffice"),
	/** 3.12.0 (ZEN): such a list refused whole, with its reason; the store keeps its sellers. Once for the same list and reason. */
	SELLERS_REFUSED(EventSubject.SELLER, ALERT, "Vendeurs du headoffice refusés"),


	// ── Stock, inventory, purchases ──
	STOCK_ADJUSTED(EventSubject.ITEM, ALERT, "Stock ajusté"),
	COST_ADJUSTED(EventSubject.ITEM, NOTABLE, "CMP ajusté"),
	INVENTORY_CREATED(EventSubject.INVENTORY, NOTABLE, "Inventaire créé"),
	INVENTORY_VALIDATED(EventSubject.INVENTORY, ALERT, "Inventaire validé"),
	/** Step 9: Notable, only a draft can be deleted (InventoryCountService.delete): the stock never changed. */
	INVENTORY_DELETED(EventSubject.INVENTORY, NOTABLE, "Inventaire supprimé"),
	PURCHASE_PROCESSED(EventSubject.PURCHASE_ORDER, NOTABLE, "Achat enregistré"),
	RECEPTION_DONE(EventSubject.PURCHASE_ORDER, NOTABLE, "Réception effectuée"),

	// ── Runs: one event per run ──
	IMPORT_RUN(EventSubject.IMPORT, NOTABLE, "Import de données"),
	ERP_SYNC_RUN(EventSubject.SYNC, STEP, "Synchronisation ERP"),
	HEAD_OFFICE_SYNC_RUN(EventSubject.SYNC, STEP, "Synchronisation headoffice"),

	// ── The event log itself ──
	/**
	 * Written at each start with the module on: a hole in time between two of them shows it was off. Notable, not an
	 * Alert (step 2): a store restarts every morning.
	 */
	EVENTLOG_STARTED(EventSubject.EVENT_LOG, NOTABLE, "Journal démarré"),
	EVENTLOG_SETTINGS_CHANGED(EventSubject.EVENT_LOG, ALERT, "Réglages du journal changés"),
	/** Step 8: the cleanup by the button (an Alert: someone chose to delete). */
	EVENTLOG_CLEANUP(EventSubject.EVENT_LOG, ALERT, "Nettoyage du journal"),
	/**
	 * Step 8: the night cleanup (EVENTLOG_AUTO_CLEANUP on). Notable, not an Alert: one a night would hide the real
	 * Alerts; turning the switch on is itself an Alert (EVENTLOG_SETTINGS_CHANGED).
	 */
	EVENTLOG_CLEANUP_NIGHTLY(EventSubject.EVENT_LOG, NOTABLE, "Nettoyage automatique du journal"),
	/** Step 4, sent by the till: its queue was full, events were dropped (how many, from when to when). */
	EVENTLOG_EVENTS_DROPPED(EventSubject.EVENT_LOG, ALERT, "Événements perdus par la caisse");

	/** The longest code the table holds (event_log.code). */
	public static final int CODE_LENGTH = 60;

	/**
	 * Step 4: the only codes the till may send (POST /event-log/batch): the cart, the discount gestures, a pending ticket
	 * taken back, the reprints, the tickets X / Z and the session tickets, and its own queue's losses. Anything else is
	 * refused, a money event above all: the server writes those itself.
	 */
	public static final java.util.Set<EventCode> FROM_TILL = java.util.Collections.unmodifiableSet(java.util.EnumSet.of(
			CART_LINE_ADDED, CART_QTY_RAISED, CART_QTY_LOWERED, CART_LINE_DELETED, CART_CLEARED, LINE_DISCOUNT,
			CART_DISCOUNT, CART_LEFT_AT_LOGOUT, CART_LOST_ON_RELOAD, PROMO_CODE_ADDED, PROMO_CODE_REMOVED,
			PROMO_CODE_DROPPED, CART_CUSTOMER_CHANGED, CONVENTION_CARD_SET, CONVENTION_CARD_REMOVED, CONVENTION_CARD_REFUSED,
			CONVENTION_LIMIT_REACHED, PENDING_TAKEN_BACK,
			RECEIPT_REPRINTED,
			RETURN_VOUCHER_REPRINTED, TICKET_X_PRINTED,
			TICKET_Z_PRINTED, SESSION_TICKET_PRINTED, EVENTLOG_EVENTS_DROPPED));

	/**
	 * Step 7: the codes whose amount column holds a count, not money (the refusals in a row, the events the till
	 * dropped): the Journal page and its Excel file show it as a count, never as an amount.
	 */
	public static final java.util.Set<EventCode> AMOUNT_IS_COUNT = java.util.Collections.unmodifiableSet(
			java.util.EnumSet.of(LOGIN_REFUSED_REPEATED, POS_ACCESS_BLOCKED, DRAWER_TAKE_BLOCKED, EVENTLOG_EVENTS_DROPPED, EVENTLOG_CLEANUP,
			EVENTLOG_CLEANUP_NIGHTLY, CONVENTION_CARDS_GENERATED, CONVENTION_CARDS_IMPORTED,
			CONVENTION_CARDS_EXPORTED, LOYALTY_MEMBERS_IMPORTED, LOYALTY_LEVELS_UPDATED));

	/**
	 * Step 8: the events a cleanup never deletes (the cleanups and the changes of the settings: how the journal itself
	 * was handled stays, whatever the durations).
	 */
	public static final java.util.Set<EventCode> NEVER_CLEANED = java.util.Collections.unmodifiableSet(
			java.util.EnumSet.of(EVENTLOG_CLEANUP, EVENTLOG_CLEANUP_NIGHTLY, EVENTLOG_SETTINGS_CHANGED));

	/** True when the stored code's amount is a count (a code no longer in the catalogue: money). */
	public static boolean amountIsCount(String code) {
		try {
			return code != null && AMOUNT_IS_COUNT.contains(valueOf(code));
		} catch (IllegalArgumentException gone) {
			return false;
		}
	}

	private final EventSubject subject;
	private final int importance;
	private final String label;

	/** {@code label}: step 6, the French name of the action on the Journal page and in its Excel file. */
	EventCode(EventSubject subject, int importance, String label) {
		this.subject = subject;
		this.importance = importance;
		this.label = label;
	}

	public EventSubject getSubject() {
		return subject;
	}

	public int getImportance() {
		return importance;
	}

	public String getLabel() {
		return label;
	}

	/** The French label of a code as stored (a code no longer in the catalogue: the code itself). */
	public static String labelOf(String code) {
		if (code == null) {
			return null;
		}
		try {
			return valueOf(code).label;
		} catch (IllegalArgumentException gone) {
			return code;
		}
	}
}
