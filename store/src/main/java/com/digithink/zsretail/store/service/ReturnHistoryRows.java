package com.digithink.zsretail.store.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;
import javax.persistence.Tuple;
import javax.persistence.criteria.CriteriaBuilder;
import javax.persistence.criteria.CriteriaQuery;
import javax.persistence.criteria.Join;
import javax.persistence.criteria.JoinType;
import javax.persistence.criteria.Predicate;
import javax.persistence.criteria.Root;

import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;

/**
 * 3.7.0, after the exchange step 3 screen test (F8): the store's Returns list (GET /return-header/history) read in one
 * query. Before, each return of the page was loaded as an entity with its ticket, cashier, session and voucher, each of
 * them with its own links, one by one (8 rows about 1.7 s at store D, 10 rows about 4 s at store B). Now one select of
 * the fields the list shows (left joins: ticket, user, session and its cashier, voucher and its customer), one count,
 * and one query for the exchange tickets' numbers of the page. The rows are the maps the list answered before (same
 * keys, same values); the filters, the paging and the sort (newest return first) are the same.
 * <p>
 * The filters moved here from ReturnHeaderAPI; the type and the voucher status are compared as their enums (before,
 * a string against the enum column: Hibernate refused it and the list answered 500 whenever one was chosen). The page's
 * voucher statuses: PENDING, USED (= COMPLETED, the voucher used up) and EXPIRED (PENDING past its expiry date); an
 * unknown value matches nothing.
 */
@Service
public class ReturnHistoryRows {

	@PersistenceContext
	private EntityManager entityManager;

	/** One page of the list: its rows (the list's maps), each row's session and voucher ids, and the total. */
	public static final class PageRows {
		public final List<Map<String, Object>> rows;
		public final List<Long> sessionIds;
		public final List<Long> voucherIds;
		public final long total;

		PageRows(List<Map<String, Object>> rows, List<Long> sessionIds, List<Long> voucherIds, long total) {
			this.rows = rows;
			this.sessionIds = sessionIds;
			this.voucherIds = voucherIds;
			this.total = total;
		}
	}

	@Transactional(readOnly = true)
	public PageRows page(Specification<ReturnHeader> filters, int page, int size) {
		return read(entityManager, filters, page, size);
	}

	/** The query itself, over any entity manager (a test's Hibernate session). */
	static PageRows read(EntityManager em, Specification<ReturnHeader> filters, int page, int size) {
		CriteriaBuilder cb = em.getCriteriaBuilder();

		CriteriaQuery<Long> countQuery = cb.createQuery(Long.class);
		Root<ReturnHeader> countRoot = countQuery.from(ReturnHeader.class);
		Predicate countWhere = filters.toPredicate(countRoot, countQuery, cb);
		countQuery.select(countQuery.isDistinct() ? cb.countDistinct(countRoot) : cb.count(countRoot));
		if (countWhere != null) countQuery.where(countWhere);
		long total = em.createQuery(countQuery).getSingleResult();
		if (total == 0 || (long) page * size >= total) {
			return new PageRows(Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), total);
		}

		CriteriaQuery<Tuple> q = cb.createTupleQuery();
		Root<ReturnHeader> r = q.from(ReturnHeader.class);
		Predicate where = filters.toPredicate(r, q, cb);
		// every join is to-one: a return is one row, so no DISTINCT (the search filter asks for it; on the selected text
		// columns SQL Server could refuse it)
		q.distinct(false);
		Join<ReturnHeader, SalesHeader> sh = r.join("originalSalesHeader", JoinType.LEFT);
		Join<ReturnHeader, UserAccount> user = r.join("createdByUser", JoinType.LEFT);
		Join<ReturnHeader, CashierSession> session = r.join("cashierSession", JoinType.LEFT);
		Join<CashierSession, UserAccount> sessionCashier = session.join("cashier", JoinType.LEFT);
		Join<ReturnHeader, ReturnVoucher> v = r.join("returnVoucher", JoinType.LEFT);
		Join<ReturnVoucher, Customer> vc = v.join("customer", JoinType.LEFT);
		q.multiselect(
				r.get("id").alias("id"), r.get("returnNumber").alias("returnNumber"),
				r.get("returnDate").alias("returnDate"), r.get("returnType").alias("returnType"),
				r.get("totalReturnAmount").alias("totalReturnAmount"), r.get("notes").alias("notes"),
				r.get("status").alias("status"), r.get("synchronizationStatus").alias("synchronizationStatus"),
				r.get("erpNo").alias("erpNo"), r.get("erpConflictAmount").alias("erpConflictAmount"),
				r.get("discountPercentage").alias("discountPercentage"),
				r.get("exchangeSalesHeaderId").alias("exchangeSalesHeaderId"),
				r.get("originalStoreCode").alias("originalStoreCode"), r.get("originalStoreName").alias("originalStoreName"),
				r.get("originalSalesNumber").alias("originalSalesNumber"),
				r.get("originalSalesDate").alias("originalSalesDate"),
				sh.get("id").alias("shId"), sh.get("salesNumber").alias("shNumber"), sh.get("salesDate").alias("shDate"),
				sh.get("totalAmount").alias("shTotal"),
				user.get("id").alias("userId"), user.get("username").alias("userName"),
				user.get("fullName").alias("userFullName"),
				session.get("id").alias("sessionId"),
				sessionCashier.get("id").alias("cashierId"), sessionCashier.get("username").alias("cashierName"),
				sessionCashier.get("fullName").alias("cashierFullName"),
				v.get("id").alias("vId"), v.get("voucherNumber").alias("vNumber"), v.get("voucherDate").alias("vDate"),
				v.get("voucherAmount").alias("vAmount"), v.get("expiryDate").alias("vExpiry"),
				v.get("status").alias("vStatus"), v.get("usedAmount").alias("vUsed"),
				v.get("forfeitedAmount").alias("vForfeited"), v.get("notes").alias("vNotes"),
				vc.get("id").alias("vcId"), vc.get("name").alias("vcName"));
		if (where != null) q.where(where);
		q.orderBy(cb.desc(r.get("returnDate")));
		List<Tuple> found = em.createQuery(q).setFirstResult(page * size).setMaxResults(size).getResultList();

		Map<Long, String> exchangeNumbers = exchangeNumbers(em, found.stream()
				.map(t -> t.get("exchangeSalesHeaderId", Long.class)).filter(id -> id != null).collect(Collectors.toSet()));
		List<Map<String, Object>> rows = new ArrayList<>();
		List<Long> sessionIds = new ArrayList<>();
		List<Long> voucherIds = new ArrayList<>();
		for (Tuple t : found) {
			rows.add(row(t, exchangeNumbers));
			sessionIds.add(t.get("sessionId", Long.class));
			voucherIds.add(t.get("vId", Long.class));
		}
		return new PageRows(rows, sessionIds, voucherIds, total);
	}

	/** The row as ReturnHeaderAPI's list map made it from the entities (same keys, same conditions). */
	private static Map<String, Object> row(Tuple t, Map<Long, String> exchangeNumbers) {
		Map<String, Object> map = new HashMap<>();
		map.put("id", t.get("id"));
		map.put("returnNumber", t.get("returnNumber"));
		map.put("returnDate", t.get("returnDate"));
		map.put("returnType", t.get("returnType"));
		map.put("totalReturnAmount", t.get("totalReturnAmount"));
		map.put("notes", t.get("notes"));
		map.put("status", t.get("status"));
		map.put("synchronizationStatus", t.get("synchronizationStatus"));
		map.put("erpNo", t.get("erpNo"));
		map.put("erpConflictAmount", t.get("erpConflictAmount"));
		map.put("discountPercentage", t.get("discountPercentage"));
		// the voucher reprint's cashier: the user who made the return, else its session's cashier (ReturnHeaderAPI.cashierOf)
		if (t.get("userId") != null) {
			map.put("createdByUser", cashier(t.get("userId"), t.get("userName"), t.get("userFullName")));
		} else if (t.get("cashierId") != null) {
			map.put("createdByUser", cashier(t.get("cashierId"), t.get("cashierName"), t.get("cashierFullName")));
		} else {
			map.put("createdByUser", null);
		}
		// the ticket given back: this store's, or another store's from the snapshot (ReturnHeaderAPI.originalInfo)
		if (t.get("shId") != null) {
			Map<String, Object> info = new HashMap<>();
			info.put("id", t.get("shId"));
			info.put("salesNumber", t.get("shNumber"));
			info.put("salesDate", t.get("shDate"));
			info.put("totalAmount", t.get("shTotal"));
			map.put("originalSalesHeader", info);
		} else if (t.get("originalStoreCode") != null) {
			Map<String, Object> info = new HashMap<>();
			info.put("id", null);
			info.put("salesNumber", t.get("originalSalesNumber"));
			info.put("salesDate", t.get("originalSalesDate"));
			info.put("totalAmount", null);
			info.put("storeCode", t.get("originalStoreCode"));
			info.put("storeName", t.get("originalStoreName"));
			map.put("originalSalesHeader", info);
		}
		Long exchangeId = t.get("exchangeSalesHeaderId", Long.class);
		if (exchangeId != null) {
			map.put("exchangeSalesHeaderId", exchangeId);
			map.put("exchangeSalesNumber", exchangeNumbers.get(exchangeId));
		}
		if (t.get("vId") != null) {
			Map<String, Object> voucher = new HashMap<>();
			voucher.put("id", t.get("vId"));
			voucher.put("voucherNumber", t.get("vNumber"));
			voucher.put("voucherDate", t.get("vDate"));
			voucher.put("voucherAmount", t.get("vAmount"));
			voucher.put("expiryDate", t.get("vExpiry"));
			voucher.put("status", t.get("vStatus"));
			voucher.put("usedAmount", t.get("vUsed"));
			if (t.get("vForfeited") != null) {
				voucher.put("forfeitedAmount", t.get("vForfeited"));
			}
			voucher.put("notes", t.get("vNotes"));
			if (t.get("vcId") != null) {
				voucher.put("customerId", t.get("vcId"));
				voucher.put("customerName", t.get("vcName"));
			}
			map.put("returnVoucher", voucher);
		}
		return map;
	}

	private static Map<String, Object> cashier(Object id, Object username, Object fullName) {
		Map<String, Object> cashier = new HashMap<>();
		cashier.put("id", id);
		cashier.put("username", username);
		cashier.put("fullName", fullName);
		return cashier;
	}

	/** The numbers of the page's exchange tickets, one query (none without an exchange). */
	private static Map<Long, String> exchangeNumbers(EntityManager em, Collection<Long> ids) {
		if (ids.isEmpty()) {
			return Collections.emptyMap();
		}
		Map<Long, String> numbers = new HashMap<>();
		for (Object[] row : em.createQuery("select s.id, s.salesNumber from SalesHeader s where s.id in :ids", Object[].class)
				.setParameter("ids", ids).getResultList()) {
			numbers.put((Long) row[0], (String) row[1]);
		}
		return numbers;
	}

	/**
	 * The list's filters (moved from ReturnHeaderAPI.getHistory): dates, type, voucher status, sync status, search in the
	 * return, ticket (this store's or the snapshot's) and voucher numbers, session number. Blank values filter nothing.
	 */
	public static Specification<ReturnHeader> filters(LocalDateTime from, LocalDateTime to, String search, String returnType,
			String voucherStatus, String syncStatus, String sessionNumber) {
		return (root, query, cb) -> {
			List<Predicate> predicates = new ArrayList<>();
			Join<?, ?> shJoin = root.join("originalSalesHeader", JoinType.LEFT);
			Join<?, ?> vJoin = root.join("returnVoucher", JoinType.LEFT);

			if (from != null) predicates.add(cb.greaterThanOrEqualTo(root.get("returnDate"), from));
			if (to != null) predicates.add(cb.lessThanOrEqualTo(root.get("returnDate"), to));

			if (!blank(returnType)) {
				ReturnType type = enumOf(ReturnType.class, returnType);
				predicates.add(type == null ? cb.disjunction() : cb.equal(root.get("returnType"), type));
			}

			if (!blank(syncStatus) && !syncStatus.trim().equalsIgnoreCase("all")) {
				SynchronizationStatus sync = enumOf(SynchronizationStatus.class, syncStatus);
				if (sync != null) predicates.add(cb.equal(root.get("synchronizationStatus"), sync)); // unknown: no filter, as before
			}

			if (!blank(voucherStatus)) {
				predicates.add(cb.isNotNull(vJoin.get("id")));
				String wanted = voucherStatus.trim().toUpperCase();
				if ("USED".equals(wanted)) {
					predicates.add(cb.equal(vJoin.get("status"), TransactionStatus.COMPLETED));
				} else if ("EXPIRED".equals(wanted)) {
					predicates.add(cb.equal(vJoin.get("status"), TransactionStatus.PENDING));
					predicates.add(cb.lessThan(vJoin.<LocalDate>get("expiryDate"), LocalDate.now()));
				} else {
					TransactionStatus status = enumOf(TransactionStatus.class, wanted);
					predicates.add(status == null ? cb.disjunction() : cb.equal(vJoin.get("status"), status));
				}
			}

			if (!blank(search)) {
				query.distinct(true);
				String p = "%" + search.trim().toLowerCase() + "%";
				predicates.add(cb.or(
						cb.like(cb.lower(root.get("returnNumber")), p),
						cb.like(cb.lower(shJoin.get("salesNumber")), p),
						cb.like(cb.lower(root.get("originalSalesNumber")), p), // 3.7.0, exchange 2c: another store's
						cb.like(cb.lower(vJoin.get("voucherNumber")), p)));
			}

			if (!blank(sessionNumber)) {
				predicates.add(cb.equal(root.get("cashierSession").get("sessionNumber"), sessionNumber.trim()));
			}

			return cb.and(predicates.toArray(new Predicate[0]));
		};
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}

	private static <E extends Enum<E>> E enumOf(Class<E> type, String value) {
		try {
			return Enum.valueOf(type, value.trim().toUpperCase());
		} catch (IllegalArgumentException e) {
			return null;
		}
	}
}
