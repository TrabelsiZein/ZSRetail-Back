package com.digithink.zsretail.headoffice.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;
import javax.persistence.Query;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.dto.ConventionStatementRowDTO;
import com.digithink.zsretail.core.convention.dto.ConventionStatementTicketDTO;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.service.ConventionStatementPeriod;
import com.digithink.zsretail.core.convention.service.ConventionStatementQuery;
import com.digithink.zsretail.core.convention.service.ConventionStatementSource;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.6.0, conventions step 5, part B3 (docs/modules/conventions.md, "The Relevé at the head office (part B3)"): the
 * network's statement of a convention, read from the ticket and return copies and the two figures B2 gives them (the
 * store computed them with ConventionFigures: never a second rule here). The module on only (no bean off: ConventionAPI
 * then has no source, 404); a head office only (this project).
 * <p>
 * R1's rules: the stores whose reported owner_promotions is HEAD_OFFICE only (another store's codes are its own
 * conventions'), none: an empty answer; a ticket of the convention, COMPLETED or REFUNDED, with a benefit
 * (convention_use set), completed in the period; less the COMPLETED returns given back to its period
 * (original_completed_date), each <b>at the store that made it</b>. Tickets = the uses (convention_use 1). A copy
 * without figures (a store build before B2) counts its use and adds 0 to the amounts ({@code ticketsWithoutFigures},
 * {@code figuresMissing}).
 * <p>
 * The sums in SQL as R1's: each figure cast to decimal(38,18), summed, rounded to 9 places then half up to the millime
 * (the figures are millimes: the sums are exact). Grouped, sorted and paged in the query (OFFSET / FETCH); the totals
 * by one more query over every row the filters keep, never the page. Every query says {@code convention_code is not
 * null}: B2's date-led indexes are filtered on it and include every column read here (the tickets of a card read U1's
 * card-led one).
 */
@Service
@ConditionalOnInstallation(Installation.CONVENTION)
public class HoConventionStatement implements ConventionStatementSource {

	@PersistenceContext
	private EntityManager entities;

	@Autowired
	private StoreRepository stores;

	public HoConventionStatement() {
	}

	/** The tests: the collaborators given. */
	HoConventionStatement(EntityManager entities, StoreRepository stores) {
		this.entities = entities;
		this.stores = stores;
	}

	// ─── The documents ───────────────────────────────────────────────

	/** The figures of a document at 18 places (null kept: a copy without figures). */
	private static final String SUMS = " cast(round(round(sum(coalesce(d.pub, 0)), 9), 3) as decimal(38,3)) pub,"
			+ " cast(round(round(sum(coalesce(d.paid, 0)), 9), 3) as decimal(38,3)) paid,"
			+ " cast(round(round(sum(coalesce(d.lim, 0)), 9), 3) as decimal(38,3)) lim";

	/**
	 * Every ticket of the period (its figures as sold) and every return given back to it (less what it took back), of
	 * the stores kept; one card's when {@code oneCard}. {@code doc_ticket} 1 on a ticket; a row of the statement is a
	 * group with a ticket or a return with figures. The status literals are varchar (the columns' type).
	 */
	static String documents(boolean oneCard) {
		return "select t.store_id store_id, t.convention_card_number card, 1 doc_ticket,"
				+ " case when t.convention_use = 1 then 1 else 0 end uses,"
				+ " case when t.convention_public_amount is null then 1 else 0 end missing,"
				+ " cast(t.convention_public_amount as decimal(38,18)) pub,"
				+ " cast(t.convention_paid_amount as decimal(38,18)) paid,"
				+ " cast(t.convention_amount as decimal(38,18)) lim"
				+ " from ho_ticket t where t.convention_code is not null and t.convention_code = :code"
				+ " and t.completed_date >= :from and t.completed_date < :to"
				+ " and t.status in ('COMPLETED', 'REFUNDED') and t.convention_use is not null"
				+ " and t.store_id in (:stores)" + (oneCard ? " and t.convention_card_number = :card" : "")
				+ " union all"
				+ " select r.store_id, r.convention_card_number, 0, 0, 0,"
				+ " -cast(r.convention_public_amount as decimal(38,18)), -cast(r.convention_paid_amount as decimal(38,18)),"
				+ " -cast(r.convention_amount as decimal(38,18))"
				+ " from ho_return r where r.convention_code is not null and r.convention_code = :code"
				+ " and r.original_completed_date >= :from and r.original_completed_date < :to"
				+ " and r.status = 'COMPLETED' and r.store_id in (:stores)"
				+ (oneCard ? " and r.convention_card_number = :card" : "");
	}

	private static final String KEPT = " having sum(d.doc_ticket) > 0 or count(d.pub) > 0";

	/** By card: the groups, their card (the holder) and the search (card number or holder). */
	static String fromCards(boolean search) {
		return " from (select d.card, sum(d.uses) uses, sum(d.missing) missing," + SUMS + " from (" + documents(false)
				+ ") d group by d.card" + KEPT + ") g"
				+ " left join convention_card cc on cc.card_number = g.card and cc.convention_id = :conventionId"
				+ (search ? " where (upper(g.card) like upper(:pattern) escape '\\'"
						+ " or upper(cc.holder_name) like upper(:pattern) escape '\\')" : "");
	}

	/** By store: the groups, their store (code and name) and the search (store code or name). */
	static String fromStores(boolean search) {
		return " from (select d.store_id, sum(d.uses) uses, sum(d.missing) missing," + SUMS + " from ("
				+ documents(false) + ") d group by d.store_id" + KEPT + ") g join ho_store s on s.id = g.store_id"
				+ (search ? " where (upper(s.code) like upper(:pattern) escape '\\'"
						+ " or upper(s.name) like upper(:pattern) escape '\\')" : "");
	}

	/**
	 * Every column of a query named: SQL Server gives an expression no name, and Hibernate refuses two columns of one
	 * name (found live, B3; H2 names an expression by its text).
	 */
	static final String TOTALS = "select count(*) n, sum(g.uses) uses, sum(g.missing) missing, sum(g.pub) pub,"
			+ " sum(g.paid) paid";

	static final String ROWS_BY_CARD = "select g.card, cc.id, cc.holder_name, g.uses, g.missing, g.pub, g.paid";

	static final String ROWS_BY_STORE = "select g.store_id, s.code, s.name, g.uses, g.missing, g.pub, g.paid";

	static final String PAGE = " offset :offset rows fetch next :size rows only";

	/** A page of the view's rows (by card number, or by store code). */
	static String rowsPage(boolean byStore, boolean search) {
		return byStore ? ROWS_BY_STORE + fromStores(search) + " order by s.code, g.store_id" + PAGE
				: ROWS_BY_CARD + fromCards(search) + " order by g.card" + PAGE;
	}

	/** The cards of the by-store view's stores (a card counted once whatever its stores). */
	static String storeViewCards(boolean search) {
		return "select count(distinct d.card) cards from (" + documents(false) + ") d join ho_store s on s.id = d.store_id"
				+ " where d.doc_ticket = 1" + (search ? " and (upper(s.code) like upper(:pattern) escape '\\'"
						+ " or upper(s.name) like upper(:pattern) escape '\\')" : "");
	}

	// ─── The statement ───────────────────────────────────────────────

	@Override
	@Transactional(readOnly = true)
	public Map<String, Object> statement(Convention convention, ConventionStatementPeriod period,
			ConventionStatementQuery query) {
		boolean byStore = query.getView() == ConventionStatementQuery.View.STORE;
		boolean search = query.getSearch() != null;
		List<Long> kept = kept(query.getStoreId());
		int p = query.getPage();
		int s = query.getSize();
		List<ConventionStatementRowDTO> content = new ArrayList<>();
		long total = 0;
		long uses = 0;
		long missing = 0;
		long cards = 0;
		BigDecimal pub = zero();
		BigDecimal paid = zero();
		if (!kept.isEmpty()) {
			String from = byStore ? fromStores(search) : fromCards(search);
			Object[] t = (Object[]) bind(entities.createNativeQuery(TOTALS + from), convention, period, kept, null,
					query.getSearch(), !byStore).getSingleResult();
			total = number(t[0]);
			uses = number(t[1]);
			missing = number(t[2]);
			pub = money(t[3]);
			paid = money(t[4]);
			cards = byStore ? number(bind(entities.createNativeQuery(storeViewCards(search)), convention, period, kept,
					null, query.getSearch(), false).getSingleResult()) : total;
			if (total > 0) {
				Query rows = bind(entities.createNativeQuery(rowsPage(byStore, search)), convention, period, kept, null,
						query.getSearch(), !byStore);
				rows.setParameter("offset", (long) p * s);
				rows.setParameter("size", s);
				for (Object o : rows.getResultList()) {
					content.add(row((Object[]) o, byStore));
				}
			}
		}
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("from", period.getFrom().toString());
		result.put("to", period.getTo().toString());
		result.put("content", content);
		result.put("totalElements", total);
		result.put("totalPages", (int) ((total + s - 1) / s));
		result.put("number", p);
		result.put("size", s);
		Map<String, Object> totals = new LinkedHashMap<>();
		if (byStore) {
			totals.put("stores", total);
		}
		totals.put("cards", cards);
		totals.put("tickets", uses);
		totals.put("publicAmount", pub);
		totals.put("paidAmount", paid);
		totals.put("discountAmount", pub.subtract(paid));
		if (missing > 0) {
			totals.put("ticketsWithoutFigures", missing);
		}
		result.put("totals", totals);
		return result;
	}

	private static ConventionStatementRowDTO row(Object[] r, boolean byStore) {
		ConventionStatementRowDTO row = new ConventionStatementRowDTO();
		if (byStore) {
			row.setStoreId(number(r[0]));
			row.setStoreCode((String) r[1]);
			row.setStoreName((String) r[2]);
		} else {
			row.setCardNumber((String) r[0]);
			row.setCardId(r[1] == null ? null : number(r[1]));
			row.setHolderName((String) r[2]);
		}
		row.setTickets(number(r[3]));
		long missing = number(r[4]);
		if (missing > 0) {
			row.setTicketsWithoutFigures(missing);
		}
		row.setPublicAmount(money(r[5]));
		row.setPaidAmount(money(r[6]));
		row.setDiscountAmount(row.getPublicAmount().subtract(row.getPaidAmount()));
		return row;
	}

	// ─── The tickets behind a row ────────────────────────────────────

	static String ticketsWhere(boolean oneCard) {
		return " from ho_ticket t where t.convention_code is not null and t.convention_code = :code"
				+ " and t.completed_date >= :from and t.completed_date < :to"
				+ " and t.status in ('COMPLETED', 'REFUNDED') and t.convention_use is not null"
				+ " and t.store_id in (:stores)" + (oneCard ? " and t.convention_card_number = :card" : "");
	}

	static String ticketsPage(boolean oneCard) {
		return "select t.id, t.store_id, t.sales_number, t.completed_date, t.status, t.cashier_name, t.cashier_login,"
				+ " t.convention_use, t.convention_public_amount, t.convention_paid_amount, t.convention_amount"
				+ ticketsWhere(oneCard) + " order by t.completed_date, t.id" + PAGE;
	}

	static String ticketsTotals(boolean oneCard) {
		return "select sum(d.doc_ticket) n, sum(d.uses) uses, sum(d.missing) missing," + SUMS + " from ("
				+ documents(oneCard) + ") d";
	}

	/**
	 * The returns of the page's tickets, given back to the period: each under its ticket by (store, number), so a
	 * return made at another store (none can be today: a store takes back its own tickets only) is in the sums at its
	 * store but under no ticket here.
	 */
	static String pageReturns(boolean oneCard) {
		return "select r.store_id, r.original_sales_number, r.return_number, r.return_date, r.convention_public_amount,"
				+ " r.convention_paid_amount, r.convention_amount"
				+ " from ho_return r where r.convention_code is not null and r.convention_code = :code"
				+ " and r.original_completed_date >= :from and r.original_completed_date < :to"
				+ " and r.status = 'COMPLETED' and r.store_id in (:stores) and r.original_sales_number in (:numbers)"
				+ (oneCard ? " and r.convention_card_number = :card" : "") + " order by r.return_date, r.id";
	}

	@Override
	@Transactional(readOnly = true)
	public Map<String, Object> tickets(Convention convention, ConventionCard card, Long storeId,
			ConventionStatementPeriod period, int page, int size) {
		boolean oneCard = card != null;
		List<Long> kept = kept(storeId);
		int p = Math.max(0, page);
		int s = ConventionStatementQuery.ticketsSize(size);
		List<ConventionStatementTicketDTO> list = new ArrayList<>();
		long total = 0;
		long uses = 0;
		long missing = 0;
		BigDecimal pub = zero();
		BigDecimal paid = zero();
		BigDecimal lim = zero();
		Map<Long, Store> named = new HashMap<>();
		if (!kept.isEmpty()) {
			Object[] t = (Object[]) bind(entities.createNativeQuery(ticketsTotals(oneCard)), convention, period, kept,
					card, null, false).getSingleResult();
			total = number(t[0]);
			uses = number(t[1]);
			missing = number(t[2]);
			pub = money(t[3]);
			paid = money(t[4]);
			lim = money(t[5]);
			if (total > 0) {
				Query rows = bind(entities.createNativeQuery(ticketsPage(oneCard)), convention, period, kept, card, null,
						false);
				rows.setParameter("offset", (long) p * s);
				rows.setParameter("size", s);
				Map<String, ConventionStatementTicketDTO> byNumber = new LinkedHashMap<>();
				Set<Long> pageStores = new LinkedHashSet<>();
				for (Object o : rows.getResultList()) {
					Object[] r = (Object[]) o;
					ConventionStatementTicketDTO dto = ticket(r);
					pageStores.add(dto.getStoreId());
					byNumber.put(dto.getStoreId() + "|" + dto.getSalesNumber(), dto);
					list.add(dto);
				}
				stores.findAllById(pageStores).forEach(st -> named.put(st.getId(), st));
				addReturns(convention, period, card, byNumber, pageStores, named);
				for (ConventionStatementTicketDTO dto : list) {
					Store st = named.get(dto.getStoreId());
					if (st != null) {
						dto.setStoreCode(st.getCode());
						dto.setStoreName(st.getName());
					}
					net(dto);
				}
			}
		}
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("from", period.getFrom().toString());
		result.put("to", period.getTo().toString());
		if (card != null) {
			result.put("cardNumber", card.getCardNumber());
			if (card.getHolderName() != null) {
				result.put("holderName", card.getHolderName());
			}
		}
		if (storeId != null) {
			result.put("storeId", storeId);
			Store st = named.containsKey(storeId) ? named.get(storeId) : stores.findById(storeId).orElse(null);
			if (st != null) {
				result.put("storeCode", st.getCode());
				result.put("storeName", st.getName());
			}
		}
		result.put("tickets", list);
		result.put("totalElements", total);
		result.put("totalPages", (int) ((total + s - 1) / s));
		result.put("number", p);
		result.put("size", s);
		Map<String, Object> totals = new LinkedHashMap<>();
		totals.put("tickets", uses);
		totals.put("publicAmount", pub);
		totals.put("paidAmount", paid);
		totals.put("discountAmount", pub.subtract(paid));
		totals.put("limitAmount", lim);
		if (missing > 0) {
			totals.put("ticketsWithoutFigures", missing);
		}
		result.put("totals", totals);
		return result;
	}

	private static ConventionStatementTicketDTO ticket(Object[] r) {
		ConventionStatementTicketDTO dto = new ConventionStatementTicketDTO();
		dto.setStoreId(number(r[1]));
		dto.setSalesNumber((String) r[2]);
		dto.setCompletedDate(dateTime(r[3]));
		dto.setStatus(r[4] == null ? null : r[4].toString());
		String name = (String) r[5];
		dto.setCashier(name != null && !name.trim().isEmpty() ? name.trim() : (String) r[6]);
		dto.setUse(bool(r[7]));
		if (r[8] == null) {
			dto.setFiguresMissing(true);
		}
		dto.setPublicAmount(money(r[8]));
		dto.setPaidAmount(money(r[9]));
		dto.setDiscountAmount(dto.getPublicAmount().subtract(dto.getPaidAmount()));
		dto.setLimitAmount(r[10] == null ? null : money(r[10]));
		return dto;
	}

	private void addReturns(Convention convention, ConventionStatementPeriod period, ConventionCard card,
			Map<String, ConventionStatementTicketDTO> byNumber, Set<Long> pageStores, Map<Long, Store> named) {
		Set<String> numbers = new LinkedHashSet<>();
		byNumber.values().forEach(t -> numbers.add(t.getSalesNumber()));
		if (numbers.isEmpty()) {
			return;
		}
		Query q = bind(entities.createNativeQuery(pageReturns(card != null)), convention, period,
				new ArrayList<>(pageStores), card, null, false);
		q.setParameter("numbers", numbers);
		for (Object o : q.getResultList()) {
			Object[] r = (Object[]) o;
			ConventionStatementTicketDTO ticket = byNumber.get(number(r[0]) + "|" + r[1]);
			if (ticket == null || (r[4] == null && r[6] == null)) {
				continue; // another store's ticket (none today), or a return of no counted line
			}
			ConventionStatementTicketDTO.Returned returned = new ConventionStatementTicketDTO.Returned();
			returned.setReturnNumber((String) r[2]);
			returned.setReturnDate(dateTime(r[3]));
			Store st = named.get(number(r[0]));
			returned.setStoreCode(st == null ? null : st.getCode());
			returned.setPublicAmount(money(r[4]));
			returned.setPaidAmount(money(r[5]));
			returned.setLimitAmount(r[6] == null ? null : money(r[6]));
			ticket.getReturns().add(returned);
		}
	}

	/** The net of a ticket's returns; "rendu" when they took back all of it (some returned, nothing left). */
	private static void net(ConventionStatementTicketDTO dto) {
		BigDecimal pub = dto.getPublicAmount();
		BigDecimal paid = dto.getPaidAmount();
		for (ConventionStatementTicketDTO.Returned r : dto.getReturns()) {
			pub = pub.subtract(r.getPublicAmount());
			paid = paid.subtract(r.getPaidAmount());
		}
		dto.setNetPublicAmount(pub);
		dto.setNetPaidAmount(paid);
		dto.setNetDiscountAmount(pub.subtract(paid));
		dto.setReturnedInFull(!dto.getReturns().isEmpty() && pub.signum() == 0 && paid.signum() == 0
				&& !Boolean.TRUE.equals(dto.getFiguresMissing()));
	}

	// ─── The Excel file (part B4) ────────────────────────────────────

	/** The rows read by pages of this many. */
	static final int EXPORT_CHUNK = 1000;

	/**
	 * The tickets of the export: the period's tickets of the stores kept and the search (by card: the card or its
	 * holder; by store: the store's code or name), as the rows the view keeps.
	 */
	static String exportFrom(boolean byStore, boolean search) {
		return " from ho_ticket t join ho_store s on s.id = t.store_id"
				+ " left join convention_card cc on cc.card_number = t.convention_card_number"
				+ " and cc.convention_id = :conventionId"
				+ " where t.convention_code is not null and t.convention_code = :code"
				+ " and t.completed_date >= :from and t.completed_date < :to"
				+ " and t.status in ('COMPLETED', 'REFUNDED') and t.convention_use is not null and t.store_id in (:stores)"
				+ (!search ? "" : byStore ? " and (upper(s.code) like upper(:pattern) escape '\\'"
						+ " or upper(s.name) like upper(:pattern) escape '\\')"
						: " and (upper(t.convention_card_number) like upper(:pattern) escape '\\'"
								+ " or upper(cc.holder_name) like upper(:pattern) escape '\\')");
	}

	static String exportCount(boolean byStore, boolean search) {
		return "select count(*) n" + exportFrom(byStore, search);
	}

	/**
	 * The first {@code :size} tickets in the file's order (by card number, or by store code, then date), each joined to
	 * its returns given back to the period (one row per return; none: one row): one query read as a stream, so no second
	 * query runs while it is open (the driver would then load the rest of it in memory). The ticket's columns are those
	 * of {@link #ticketsPage} (0 to 10), then the card (11), the holder (12), the store's code (13), the return's
	 * number, date, public, paid and limits' figures (14 to 18).
	 */
	static String exportTickets(boolean byStore, boolean search) {
		String order = byStore ? "sort_store, k.store_id" : "k.card";
		return "select k.id, k.store_id, k.sales_number, k.completed_date, k.status, k.cashier_name, k.cashier_login,"
				+ " k.convention_use, k.convention_public_amount, k.convention_paid_amount, k.convention_amount, k.card,"
				+ " k.holder_name, k.sort_store, r.return_number, r.return_date, r.convention_public_amount r_pub,"
				+ " r.convention_paid_amount r_paid, r.convention_amount r_lim from ("
				+ "select t.id, t.store_id, t.sales_number, t.completed_date, t.status, t.cashier_name, t.cashier_login,"
				+ " t.convention_use, t.convention_public_amount, t.convention_paid_amount, t.convention_amount,"
				+ " t.convention_card_number card, cc.holder_name, s.code sort_store" + exportFrom(byStore, search)
				+ " order by " + (byStore ? "s.code, t.store_id" : "t.convention_card_number")
				+ ", t.completed_date, t.id offset 0 rows fetch next :size rows only) k"
				+ " left join ho_return r on r.store_id = k.store_id and r.original_sales_number = k.sales_number"
				+ " and r.convention_code is not null and r.convention_code = :code and r.status = 'COMPLETED'"
				+ " and r.original_completed_date >= :from and r.original_completed_date < :to"
				+ " order by " + order.replace("sort_store", "k.sort_store") + ", k.completed_date, k.id, r.return_date,"
				+ " r.id";
	}

	/**
	 * Part B4: the rows of the view (the statement's query, by pages of {@value #EXPORT_CHUNK}) with the statement's
	 * totals, then the tickets behind them (one streamed query, the returns joined); at most {@code limit} of each.
	 */
	@Override
	@Transactional(readOnly = true)
	public void export(Convention convention, ConventionStatementPeriod period, ConventionStatementQuery query,
			int limit, ExportSink sink) {
		boolean byStore = query.getView() == ConventionStatementQuery.View.STORE;
		boolean search = query.getSearch() != null;
		List<Long> kept = kept(query.getStoreId());
		Map<String, Object> page = statement(convention, period, query);
		long rows = number(page.get("totalElements"));
		long tickets = kept.isEmpty() ? 0 : number(bind(entities.createNativeQuery(exportCount(byStore, search)),
				convention, period, kept, null, query.getSearch(), true).getSingleResult());
		@SuppressWarnings("unchecked")
		Map<String, Object> totals = (Map<String, Object>) page.get("totals");
		sink.begin(true, storeLabel(query.getStoreId()), totals, rows, tickets);
		for (int offset = 0; offset < Math.min(rows, limit); offset += EXPORT_CHUNK) {
			Query q = bind(entities.createNativeQuery(rowsPage(byStore, search)), convention, period, kept, null,
					query.getSearch(), !byStore);
			q.setParameter("offset", (long) offset);
			q.setParameter("size", Math.min(EXPORT_CHUNK, limit - offset));
			for (Object o : q.getResultList()) {
				sink.row(row((Object[]) o, byStore));
			}
		}
		if (tickets == 0) {
			return;
		}
		Map<Long, Store> named = new HashMap<>();
		stores.findAllById(kept).forEach(st -> named.put(st.getId(), st));
		Query q = bind(entities.createNativeQuery(exportTickets(byStore, search)), convention, period, kept, null,
				query.getSearch(), true);
		q.setParameter("size", (int) Math.min(tickets, limit));
		ConventionStatementTicketDTO current = null;
		long currentId = -1;
		try (Stream<?> stream = q.getResultStream()) {
			for (Iterator<?> it = stream.iterator(); it.hasNext();) {
				Object[] r = (Object[]) it.next();
				long id = number(r[0]);
				if (current == null || id != currentId) {
					if (current != null) {
						exported(current, sink);
					}
					current = ticket(r);
					current.setCardNumber((String) r[11]);
					current.setHolderName((String) r[12]);
					Store st = named.get(current.getStoreId());
					if (st != null) {
						current.setStoreCode(st.getCode());
						current.setStoreName(st.getName());
					}
					currentId = id;
				}
				if (r[14] != null && !(r[16] == null && r[18] == null)) { // a return of no counted line: none
					ConventionStatementTicketDTO.Returned returned = new ConventionStatementTicketDTO.Returned();
					returned.setReturnNumber((String) r[14]);
					returned.setReturnDate(dateTime(r[15]));
					returned.setStoreCode(current.getStoreCode());
					returned.setPublicAmount(money(r[16]));
					returned.setPaidAmount(money(r[17]));
					returned.setLimitAmount(r[18] == null ? null : money(r[18]));
					current.getReturns().add(returned);
				}
			}
		}
		if (current != null) {
			exported(current, sink);
		}
	}

	private static void exported(ConventionStatementTicketDTO ticket, ExportSink sink) {
		net(ticket);
		sink.ticket(ticket);
	}

	/** "CODE — Name" of the store kept; null for every store. */
	private String storeLabel(Long storeId) {
		if (storeId == null) {
			return null;
		}
		Store st = stores.findById(storeId).orElse(null);
		return st == null ? "#" + storeId : st.getName() == null ? st.getCode() : st.getCode() + " — " + st.getName();
	}

	// ─── Helpers ─────────────────────────────────────────────────────

	/** The stores read: the head office's promotions' stores, the one kept if it is one of them (else none). */
	List<Long> kept(Long storeId) {
		List<Long> network = stores.promotionsFromHeadOfficeIds();
		if (storeId == null) {
			return network;
		}
		return network.contains(storeId) ? Collections.singletonList(storeId) : Collections.emptyList();
	}

	private static Query bind(Query q, Convention convention, ConventionStatementPeriod period, List<Long> stores,
			ConventionCard card, String search, boolean conventionId) {
		q.setParameter("code", convention.getCode());
		q.setParameter("from", period.start());
		q.setParameter("to", period.end());
		q.setParameter("stores", stores);
		if (card != null) {
			q.setParameter("card", card.getCardNumber());
		}
		if (search != null) {
			q.setParameter("pattern", HoConventionOverrunService.pattern(search));
		}
		if (conventionId) {
			q.setParameter("conventionId", convention.getId());
		}
		return q;
	}

	private static BigDecimal zero() {
		return BigDecimal.ZERO.setScale(3);
	}

	private static long number(Object value) {
		return value == null ? 0L : ((Number) value).longValue();
	}

	/** A sum or a copy's figure, to the millime (a double copy figure read by its shortest decimal form). */
	private static BigDecimal money(Object value) {
		if (value == null) {
			return zero();
		}
		BigDecimal decimal = value instanceof BigDecimal ? (BigDecimal) value
				: value instanceof Double || value instanceof Float ? BigDecimal.valueOf(((Number) value).doubleValue())
						: new BigDecimal(value.toString());
		return decimal.setScale(3, RoundingMode.HALF_UP);
	}

	private static Boolean bool(Object value) {
		if (value == null) {
			return null;
		}
		if (value instanceof Boolean) {
			return (Boolean) value;
		}
		return ((Number) value).intValue() != 0;
	}

	private static LocalDateTime dateTime(Object value) {
		if (value == null) {
			return null;
		}
		if (value instanceof LocalDateTime) {
			return (LocalDateTime) value;
		}
		if (value instanceof java.sql.Timestamp) {
			return ((java.sql.Timestamp) value).toLocalDateTime();
		}
		return LocalDateTime.parse(value.toString().replace(' ', 'T'));
	}
}
