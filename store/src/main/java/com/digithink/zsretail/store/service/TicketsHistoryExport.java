package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
import javax.persistence.criteria.Root;
import javax.persistence.criteria.Subquery;

import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.store.dto.TicketsExportDTO;

/**
 * 3.1.2, the Excel export of the tickets history (GET /sales-header/history/export): every ticket of the list's filters
 * ({@link SalesHeaderService#ticketsHistorySpec}), newest first, up to {@link #MAX_TICKETS}, with their lines and their
 * payments by method. A few reads whatever the number of tickets: the tickets in one query (their customer, cashier,
 * session and loyalty card joined), then the lines and the payments by blocks of {@link #BLOCK} tickets. The list itself
 * reads its lines and payments ticket by ticket, fine for a page of 10, not for a month. docs/admin-pages.md,
 * "Tickets History Page", "Excel export". 3.14.0: and {@link #lines}, the file "Tickets avec lignes" (docs/modules/list-exports.md).
 */
@Service
public class TicketsHistoryExport {

	/** The tickets of one export: a busy store's month or two; beyond, the newest ones and truncated. */
	public static final int MAX_TICKETS = 20000;

	/** Ids per IN list (SQL Server takes 2,100 parameters). */
	static final int BLOCK = 1000;

	private static final String LINE = "SELECT l.salesHeader.id, i.itemCode, i.name, i.variantDescription, f.name, sf.name,"
			+ " l.quantity, l.unitPrice, l.unitPriceIncludingVat, l.discountPercentage, l.discountAmount, l.vatPercent,"
			+ " l.vatAmount, l.lineTotal, l.lineTotalIncludingVat, l.unitCost, l.sellerId";
	private static final String FROM = " FROM SalesLine l LEFT JOIN l.item i LEFT JOIN i.itemFamily f"
			+ " LEFT JOIN i.itemSubFamily sf";
	private static final String OF_TICKETS = " WHERE l.salesHeader.id IN (:ids) ORDER BY l.salesHeader.id, l.id";

	static final String LINES = LINE + FROM + OF_TICKETS;

	/** 3.14.0, "Tickets avec lignes": and where the line's discount comes from. */
	static final String LINES_WITH_SOURCE = LINE + ", l.discountSource, p.code, p.name" + FROM
			+ " LEFT JOIN l.promotion p" + OF_TICKETS;

	/** 3.7.0, sellers B7: the sellers the lines name, any state (read only when a line names one). */
	static final String SELLERS = "SELECT s.id, s.code, s.name FROM Seller s WHERE s.id IN (:ids)";

	static final String PAYMENTS = "SELECT p.salesHeader.id, m.name, p.totalAmount, m.displayOrder FROM Payment p"
			+ " LEFT JOIN p.paymentMethod m WHERE p.salesHeader.id IN (:ids) ORDER BY p.id";

	@PersistenceContext
	private EntityManager entityManager;

	/** The export of these filters (the list's request values); the lines' unit cost only withCost. */
	@Transactional(readOnly = true)
	public TicketsExportDTO export(Specification<SalesHeader> filters, boolean withCost, int limit) {
		TicketsExportDTO answer = new TicketsExportDTO();
		answer.setLimit(limit);
		answer.setWithCost(withCost);
		answer.setTotalTickets(count(filters));
		answer.setTruncated(answer.getTotalTickets() > limit);
		answer.setTickets(tickets(filters, limit));
		Map<Long, TicketsExportDTO.Ticket> byId = new LinkedHashMap<>();
		answer.getTickets().forEach(ticket -> byId.put(ticket.getId(), ticket));
		List<Long> ids = new ArrayList<>(byId.keySet());
		Map<String, Integer> methodOrder = new HashMap<>();
		for (int from = 0; from < ids.size(); from += BLOCK) {
			List<Long> block = ids.subList(from, Math.min(from + BLOCK, ids.size()));
			for (Object[] row : rows(LINES, block)) {
				TicketsExportDTO.Ticket ticket = byId.get(((Number) row[0]).longValue());
				TicketsExportDTO.Line line = line(row, ticket, withCost);
				ticket.setLineCount(ticket.getLineCount() + 1);
				if (line.getQuantity() != null) {
					ticket.setQuantity(ticket.getQuantity().add(line.getQuantity()));
				}
				answer.getLines().add(line);
			}
			for (Object[] row : rows(PAYMENTS, block)) {
				TicketsExportDTO.Ticket ticket = byId.get(((Number) row[0]).longValue());
				String method = row[1] == null ? "-" : (String) row[1];
				double amount = row[2] == null ? 0 : ((Number) row[2]).doubleValue();
				ticket.getPayments().merge(method, amount, Double::sum);
				methodOrder.putIfAbsent(method, row[3] == null ? Integer.MAX_VALUE : ((Number) row[3]).intValue());
			}
		}
		sellers(answer.getLines());
		// The tickets come newest first and their lines by ticket id: the lines in the tickets' order
		Map<Long, Integer> position = new HashMap<>();
		for (int k = 0; k < ids.size(); k++) {
			position.put(ids.get(k), k);
		}
		answer.getLines().sort((a, b) -> Integer.compare(position.get(a.getTicketId()), position.get(b.getTicketId())));
		List<String> methods = new ArrayList<>(methodOrder.keySet());
		methods.sort((a, b) -> {
			int order = Integer.compare(methodOrder.get(a), methodOrder.get(b));
			return order != 0 ? order : a.compareToIgnoreCase(b);
		});
		answer.setPaymentMethods(methods);
		return answer;
	}

	/**
	 * 3.14.0, the file "Tickets avec lignes": one row per line of the tickets of these filters, its ticket repeated, newest
	 * first; a ticket without lines has one row, its item empty. {@code max} counts these rows: above it
	 * {@link ExportLimit.TooManyRows}, nothing read. The unit cost only withCost.
	 */
	@Transactional(readOnly = true)
	public List<TicketsExportDTO.TicketLine> lines(Specification<SalesHeader> filters, boolean withCost, int max) {
		ExportLimit.check(countRows(filters), max);
		// A ticket has a row at least; one more than the limit is asked: a sale made since the count never cuts the file
		List<TicketsExportDTO.Ticket> tickets = tickets(filters, max + 1);
		List<TicketsExportDTO.TicketLine> rows = new ArrayList<>();
		for (int from = 0; from < tickets.size(); from += BLOCK) {
			List<TicketsExportDTO.Ticket> block = tickets.subList(from, Math.min(from + BLOCK, tickets.size()));
			Map<Long, List<Object[]>> linesById = new HashMap<>();
			for (Object[] line : rows(LINES_WITH_SOURCE,
					block.stream().map(TicketsExportDTO.Ticket::getId).collect(Collectors.toList()))) {
				linesById.computeIfAbsent(((Number) line[0]).longValue(), id -> new ArrayList<>()).add(line);
			}
			for (TicketsExportDTO.Ticket ticket : block) {
				List<Object[]> lines = linesById.get(ticket.getId());
				if (lines == null) {
					rows.add(ofTicket(ticket));
					continue;
				}
				for (Object[] line : lines) {
					TicketsExportDTO.TicketLine row = ofTicket(ticket);
					fill(row, line, withCost);
					row.setDiscountSource((String) line[17]);
					row.setPromotionCode((String) line[18]);
					row.setPromotionName((String) line[19]);
					rows.add(row);
				}
			}
			ExportLimit.check(rows.size(), max);
		}
		sellers(rows);
		return rows;
	}

	/** The lines of the tickets of these filters, and one for each ticket without any. */
	private long countRows(Specification<SalesHeader> filters) {
		CriteriaBuilder cb = entityManager.getCriteriaBuilder();
		CriteriaQuery<Long> lines = cb.createQuery(Long.class);
		Root<SalesLine> line = lines.from(SalesLine.class);
		Root<SalesHeader> ticket = lines.from(SalesHeader.class);
		lines.select(cb.count(line)).where(cb.equal(line.get("salesHeader").get("id"), ticket.get("id")),
				filters.toPredicate(ticket, lines, cb));
		CriteriaQuery<Long> empty = cb.createQuery(Long.class);
		Root<SalesHeader> alone = empty.from(SalesHeader.class);
		Subquery<Long> its = empty.subquery(Long.class);
		Root<SalesLine> any = its.from(SalesLine.class);
		its.select(any.get("id")).where(cb.equal(any.get("salesHeader").get("id"), alone.get("id")));
		empty.select(cb.count(alone)).where(cb.not(cb.exists(its)), filters.toPredicate(alone, empty, cb));
		return entityManager.createQuery(lines).getSingleResult() + entityManager.createQuery(empty).getSingleResult();
	}

	private static TicketsExportDTO.TicketLine ofTicket(TicketsExportDTO.Ticket ticket) {
		TicketsExportDTO.TicketLine row = new TicketsExportDTO.TicketLine();
		row.setTicketId(ticket.getId());
		row.setSalesNumber(ticket.getSalesNumber());
		row.setSalesDate(ticket.getSalesDate());
		row.setStatus(ticket.getStatus());
		row.setCashier(ticket.getCashier());
		row.setSessionNumber(ticket.getSessionNumber());
		row.setCustomerCode(ticket.getCustomerCode());
		row.setCustomerName(ticket.getCustomerName());
		return row;
	}

	private long count(Specification<SalesHeader> filters) {
		CriteriaBuilder cb = entityManager.getCriteriaBuilder();
		CriteriaQuery<Long> query = cb.createQuery(Long.class);
		Root<SalesHeader> root = query.from(SalesHeader.class);
		query.select(cb.count(root)).where(filters.toPredicate(root, query, cb));
		return entityManager.createQuery(query).getSingleResult();
	}

	private List<TicketsExportDTO.Ticket> tickets(Specification<SalesHeader> filters, int limit) {
		CriteriaBuilder cb = entityManager.getCriteriaBuilder();
		CriteriaQuery<Tuple> query = cb.createTupleQuery();
		Root<SalesHeader> root = query.from(SalesHeader.class);
		Join<Object, Object> customer = root.join("customer", JoinType.LEFT);
		Join<Object, Object> user = root.join("createdByUser", JoinType.LEFT);
		Join<SalesHeader, CashierSession> session = root.join("cashierSession", JoinType.LEFT);
		Join<Object, Object> cashier = session.join("cashier", JoinType.LEFT);
		Join<Object, Object> member = root.join("loyaltyMember", JoinType.LEFT);
		query.multiselect(root.get("id"), root.get("salesNumber"), root.get("salesDate"), root.get("status"),
				user.get("fullName"), user.get("username"), cashier.get("fullName"), cashier.get("username"),
				session.get("sessionNumber"), customer.get("customerCode"), customer.get("name"),
				member.get("cardNumber"), root.get("subtotal"), root.get("taxAmount"), root.get("discountAmount"),
				root.get("totalAmount"), root.get("paidAmount"), root.get("changeAmount"),
				root.get("loyaltyPointsEarned"), root.get("loyaltyPointsRedeemed"), root.get("synchronizationStatus"),
				root.get("erpNo"), root.get("invoiced"), root.get("invoiceNumber"), root.get("fiscalRegistration"),
				root.get("notes"));
		query.where(filters.toPredicate(root, query, cb));
		query.orderBy(cb.desc(root.get("salesDate")), cb.desc(root.get("id")));
		List<TicketsExportDTO.Ticket> tickets = new ArrayList<>();
		for (Tuple row : entityManager.createQuery(query).setMaxResults(limit).getResultList()) {
			TicketsExportDTO.Ticket ticket = new TicketsExportDTO.Ticket();
			int k = 0;
			ticket.setId((Long) row.get(k++));
			ticket.setSalesNumber((String) row.get(k++));
			ticket.setSalesDate((LocalDateTime) row.get(k++));
			ticket.setStatus(text(row.get(k++)));
			// The ticket's user, else its session's cashier (as the ticket's details)
			String userName = name(row.get(k++), row.get(k++));
			String cashierName = name(row.get(k++), row.get(k++));
			ticket.setCashier(userName != null ? userName : cashierName);
			ticket.setSessionNumber((String) row.get(k++));
			ticket.setCustomerCode((String) row.get(k++));
			ticket.setCustomerName((String) row.get(k++));
			ticket.setLoyaltyCardNumber((String) row.get(k++));
			ticket.setSubtotal((Double) row.get(k++));
			ticket.setTaxAmount((Double) row.get(k++));
			ticket.setDiscountAmount((Double) row.get(k++));
			ticket.setTotalAmount((Double) row.get(k++));
			ticket.setPaidAmount((Double) row.get(k++));
			ticket.setChangeAmount((Double) row.get(k++));
			ticket.setLoyaltyPointsEarned((Integer) row.get(k++));
			ticket.setLoyaltyPointsRedeemed((Integer) row.get(k++));
			ticket.setSynchronizationStatus(text(row.get(k++)));
			ticket.setErpNo((String) row.get(k++));
			ticket.setInvoiced((Boolean) row.get(k++));
			ticket.setInvoiceNumber((String) row.get(k++));
			ticket.setFiscalRegistration((String) row.get(k++));
			ticket.setNotes((String) row.get(k++));
			tickets.add(ticket);
		}
		return tickets;
	}

	private static TicketsExportDTO.Line line(Object[] row, TicketsExportDTO.Ticket ticket, boolean withCost) {
		TicketsExportDTO.Line line = new TicketsExportDTO.Line();
		line.setTicketId(ticket.getId());
		line.setSalesNumber(ticket.getSalesNumber());
		line.setSalesDate(ticket.getSalesDate());
		fill(line, row, withCost);
		return line;
	}

	/** The values of a row of {@link #LINES}. */
	private static void fill(TicketsExportDTO.Line line, Object[] row, boolean withCost) {
		line.setItemCode((String) row[1]);
		line.setItemName((String) row[2]);
		line.setVariantDescription((String) row[3]);
		line.setFamilyName((String) row[4]);
		line.setSubFamilyName((String) row[5]);
		line.setQuantity((BigDecimal) row[6]);
		line.setUnitPrice((Double) row[7]);
		line.setUnitPriceIncludingVat((Double) row[8]);
		line.setDiscountPercentage((Double) row[9]);
		line.setDiscountAmount((Double) row[10]);
		line.setVatPercent((Integer) row[11]);
		line.setVatAmount((Double) row[12]);
		line.setLineTotal((Double) row[13]);
		line.setLineTotalIncludingVat((Double) row[14]);
		if (withCost) {
			line.setUnitCost((BigDecimal) row[15]);
		}
		line.setSellerId(row[16] == null ? null : ((Number) row[16]).longValue());
	}

	/**
	 * 3.7.0, sellers B7: each line's seller code and name (the Lignes sheet's column; none without a seller, so a store
	 * without the module has no column). One query per block of sellers, none when no line names one.
	 */
	private void sellers(List<? extends TicketsExportDTO.Line> lines) {
		List<Long> ids = new ArrayList<>(lines.stream().map(TicketsExportDTO.Line::getSellerId)
				.filter(java.util.Objects::nonNull).collect(Collectors.toCollection(java.util.LinkedHashSet::new)));
		Map<Long, Object[]> byId = new HashMap<>();
		for (int from = 0; from < ids.size(); from += BLOCK) {
			for (Object[] row : rows(SELLERS, ids.subList(from, Math.min(from + BLOCK, ids.size())))) {
				byId.put(((Number) row[0]).longValue(), row);
			}
		}
		for (TicketsExportDTO.Line line : lines) {
			Object[] seller = line.getSellerId() == null ? null : byId.get(line.getSellerId());
			if (seller != null) {
				line.setSellerCode((String) seller[1]);
				line.setSellerName((String) seller[2]);
			}
		}
	}

	@SuppressWarnings("unchecked")
	private List<Object[]> rows(String jpql, List<Long> ids) {
		return entityManager.createQuery(jpql).setParameter("ids", ids).getResultList();
	}

	private static String name(Object fullName, Object username) {
		String full = (String) fullName;
		return full != null && !full.trim().isEmpty() ? full.trim() : (String) username;
	}

	private static String text(Object value) {
		return value == null ? null : value.toString();
	}
}
