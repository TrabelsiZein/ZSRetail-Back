package com.digithink.zsretail.headoffice.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;
import javax.persistence.TypedQuery;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ConsolidatedSalesService.HistoryQuery;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 3.14.0, the two Excel files of the head office's Tickets page (docs/modules/list-exports.md), newest first, with the
 * list's own filters ({@link HoTicketRepository#LIST_FILTERS}): "Tickets", one row per ticket with an amount per payment
 * method, and "Tickets avec lignes", one row per item line with its ticket repeated. {@link ExportLimit#MAX_ROWS} rows at
 * most in each and nothing above: a count, one query for the rows, the rest by blocks; never a query per ticket.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoTicketsExport {

	/** Ticket ids per IN list (SQL Server takes 2,100 parameters). */
	static final int BLOCK = 1000;

	/** A payment whose copy names no method. */
	private static final String NO_METHOD = "-";

	private static final String TICKETS = "select t.id, t.store.id, t.salesNumber, t.salesDate, t.status, t.cashierName,"
			+ " t.cashierLogin, t.sessionNumber, t.customerCode, t.customerName, t.loyaltyCardNumber, t.conventionCode,"
			+ " t.subtotal, t.taxAmount, t.discountAmount, t.loyaltyDeductionAmount, t.totalAmount, t.paidAmount,"
			+ " t.changeAmount, t.loyaltyPointsEarned, t.loyaltyPointsRedeemed, t.invoiceNumber, t.exchangeReturnNumber,"
			+ " t.notes from HoTicket t where ";

	private static final String PAYMENTS = "select p.ticket.id, p.paymentMethodCode, p.paymentMethodName, p.amount"
			+ " from HoTicketPayment p where p.ticket.id in (:ids)";

	private static final String LINES = "select t.store.id, t.salesNumber, t.salesDate, t.status, t.cashierName,"
			+ " t.cashierLogin, t.sessionNumber, t.customerCode, t.customerName, l.itemCode, l.itemName, l.sellerCode,"
			+ " l.sellerName, l.quantity, l.unitPrice, l.unitPriceIncludingVat, l.discountPercentage, l.discountAmount,"
			+ " l.discountSource, l.promotionCode, l.promotionName, l.vatPercent, l.vatAmount, l.lineTotal,"
			+ " l.lineTotalIncludingVat from HoTicket t left join t.lines l where ";

	@PersistenceContext
	private EntityManager entityManager;

	private final StoreRepository stores;
	private final ItemRepository items;

	public HoTicketsExport(StoreRepository stores, ItemRepository items) {
		this.stores = stores;
		this.items = items;
	}

	/** One row per ticket. Throws {@link ExportLimit.TooManyRows} above {@code max}. The query's page is not read. */
	@Transactional(readOnly = true)
	public TicketsFile tickets(HistoryQuery query, int max) {
		ExportLimit.check(filtered("select count(t) from HoTicket t where ", query, "", Long.class).getSingleResult(), max);
		List<Object[]> found = rows(TICKETS, query, "", max);
		Map<Long, Store> byId = storesById();
		Map<String, String> conventions = new HashMap<>();
		if (found.stream().anyMatch(values -> values[11] != null)) {
			entityManager.createQuery("select c.code, c.name from Convention c", Object[].class).getResultList()
					.forEach(c -> conventions.put((String) c[0], (String) c[1]));
		}
		List<Row> rows = new ArrayList<>(found.size());
		Map<Long, Row> byTicket = new LinkedHashMap<>();
		for (Object[] values : found) {
			Row row = row(values, byId.get((Long) values[1]));
			row.setConventionName(conventions.get(row.getConventionCode()));
			rows.add(row);
			byTicket.put((Long) values[0], row);
		}
		TicketsFile file = new TicketsFile();
		file.setRows(rows);
		file.setPaymentMethods(payments(byTicket));
		return file;
	}

	/**
	 * One row per item line; a ticket without lines has one row, its item empty. {@code max} counts these rows. The fiscal
	 * stamp is a line of the copy like another, so it is there once.
	 */
	@Transactional(readOnly = true)
	public List<LineRow> lines(HistoryQuery query, int max) {
		ExportLimit.check(filtered("select count(t) from HoTicket t left join t.lines l where ", query, "", Long.class)
				.getSingleResult(), max);
		List<Object[]> found = rows(LINES, query, ", l.lineNo", max);
		Map<Long, Store> byId = storesById();
		List<LineRow> rows = new ArrayList<>(found.size());
		for (Object[] values : found) {
			rows.add(line(values, byId.get((Long) values[0])));
		}
		ExportItemRow.fill(items, rows);
		return rows;
	}

	/** The rows in the list's order; one more than the limit is asked: copies received since the count never cut the file. */
	private List<Object[]> rows(String select, HistoryQuery query, String thenBy, int max) {
		List<Object[]> found = filtered(select, query, " order by t.salesDate desc, t.id desc" + thenBy, Object[].class)
				.setMaxResults(max + 1).getResultList();
		ExportLimit.check(found.size(), max);
		return found;
	}

	/** The list's filters: with a convention its own query, as {@link HoTicketRepository#searchByConvention}. */
	private <T> TypedQuery<T> filtered(String select, HistoryQuery query, String order, Class<T> type) {
		boolean convention = !query.getConventionCode().isEmpty();
		TypedQuery<T> typed = entityManager.createQuery(select + (convention ? HoTicketRepository.CONVENTION_FILTER : "")
				+ HoTicketRepository.LIST_FILTERS + order, type);
		if (convention) {
			typed.setParameter("conventionCode", query.getConventionCode());
		}
		return typed.setParameter("storeId", query.getStoreId()).setParameter("dateFrom", query.getDateFrom())
				.setParameter("dateTo", query.getDateTo()).setParameter("number", query.getNumber())
				.setParameter("status", query.getStatus()).setParameter("sessionNumber", query.getSessionNumber());
	}

	/** Each ticket's amounts by method code, and the methods they use, by name. */
	private List<Method> payments(Map<Long, Row> byTicket) {
		List<Long> ids = new ArrayList<>(byTicket.keySet());
		Map<String, Method> methods = new TreeMap<>();
		for (int from = 0; from < ids.size(); from += BLOCK) {
			for (Object[] payment : entityManager.createQuery(PAYMENTS, Object[].class)
					.setParameter("ids", ids.subList(from, Math.min(from + BLOCK, ids.size()))).getResultList()) {
				String name = (String) payment[2];
				String code = payment[1] != null ? (String) payment[1] : name != null ? name : NO_METHOD;
				Method method = methods.computeIfAbsent(code, Method::new);
				if (method.getName() == null) {
					method.setName(name);
				}
				if (payment[3] != null) {
					byTicket.get((Long) payment[0]).getPayments().merge(code, (Double) payment[3], HoTicketsExport::sum);
				}
			}
		}
		List<Method> used = new ArrayList<>(methods.values());
		used.forEach(method -> method.setName(method.getName() == null ? method.getCode() : method.getName()));
		used.sort(Comparator.comparing(Method::getName, String.CASE_INSENSITIVE_ORDER));
		return used;
	}

	/** To the millime: 0.1 + 0.2 is 0.3. */
	private static Double sum(Double a, Double b) {
		return BigDecimal.valueOf(a).add(BigDecimal.valueOf(b)).setScale(3, RoundingMode.HALF_UP).doubleValue();
	}

	private Map<Long, Store> storesById() {
		Map<Long, Store> byId = new HashMap<>();
		stores.findAll().forEach(store -> byId.put(store.getId(), store));
		return byId;
	}

	private static Row row(Object[] values, Store store) {
		Row row = new Row();
		row.setStoreCode(store == null ? null : store.getCode());
		row.setStoreName(store == null ? null : store.getName());
		int k = 2;
		row.setSalesNumber((String) values[k++]);
		row.setSalesDate((LocalDateTime) values[k++]);
		row.setStatus((String) values[k++]);
		row.setCashier(first(values[k++], values[k++]));
		row.setSessionNumber((String) values[k++]);
		row.setCustomerCode((String) values[k++]);
		row.setCustomerName((String) values[k++]);
		row.setLoyaltyCardNumber((String) values[k++]);
		row.setConventionCode((String) values[k++]);
		row.setSubtotal((Double) values[k++]);
		row.setTaxAmount((Double) values[k++]);
		row.setDiscountAmount((Double) values[k++]);
		row.setLoyaltyDeductionAmount((Double) values[k++]);
		row.setTotalAmount((Double) values[k++]);
		row.setPaidAmount((Double) values[k++]);
		row.setChangeAmount((Double) values[k++]);
		row.setLoyaltyPointsEarned((Integer) values[k++]);
		row.setLoyaltyPointsRedeemed((Integer) values[k++]);
		row.setInvoiceNumber((String) values[k++]);
		row.setExchangeReturnNumber((String) values[k++]);
		row.setNotes((String) values[k++]);
		return row;
	}

	private static LineRow line(Object[] values, Store store) {
		LineRow row = new LineRow();
		row.setStoreCode(store == null ? null : store.getCode());
		row.setStoreName(store == null ? null : store.getName());
		int k = 1;
		row.setSalesNumber((String) values[k++]);
		row.setSalesDate((LocalDateTime) values[k++]);
		row.setStatus((String) values[k++]);
		row.setCashier(first(values[k++], values[k++]));
		row.setSessionNumber((String) values[k++]);
		row.setCustomerCode((String) values[k++]);
		row.setCustomerName((String) values[k++]);
		row.setItemCode((String) values[k++]);
		row.setItemName((String) values[k++]);
		row.setSellerCode((String) values[k++]);
		row.setSellerName((String) values[k++]);
		row.setQuantity(Quantities.normalize((BigDecimal) values[k++]));
		row.setUnitPrice((Double) values[k++]);
		row.setUnitPriceIncludingVat((Double) values[k++]);
		row.setDiscountPercentage((Double) values[k++]);
		row.setDiscountAmount((Double) values[k++]);
		row.setDiscountSource((String) values[k++]);
		row.setPromotionCode((String) values[k++]);
		row.setPromotionName((String) values[k++]);
		row.setVatPercent((Integer) values[k++]);
		row.setVatAmount((Double) values[k++]);
		row.setLineTotal((Double) values[k++]);
		row.setLineTotalIncludingVat((Double) values[k++]);
		return row;
	}

	/** The cashier's name, else the login. */
	private static String first(Object name, Object login) {
		return name != null ? (String) name : (String) login;
	}

	/** The file "Tickets". */
	@Data
	public static class TicketsFile {
		private List<Row> rows;
		private List<Method> paymentMethods;
	}

	/** A payment method the tickets of the file use. */
	@Data
	public static class Method {
		private final String code;
		private String name;
	}

	/** One ticket. */
	@Data
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static class Row {
		private String storeCode;
		private String storeName;
		private String salesNumber;
		private LocalDateTime salesDate;
		private String status;
		private String cashier;
		private String sessionNumber;
		private String customerCode;
		private String customerName;
		private String loyaltyCardNumber;
		private String conventionCode;
		private String conventionName;
		private Double subtotal;
		private Double taxAmount;
		/** The discount of the whole ticket; those of its lines are in the lines. */
		private Double discountAmount;
		private Double loyaltyDeductionAmount;
		private Double totalAmount;
		/** By method code. */
		private Map<String, Double> payments = new HashMap<>();
		private Double paidAmount;
		private Double changeAmount;
		private Integer loyaltyPointsEarned;
		private Integer loyaltyPointsRedeemed;
		private String invoiceNumber;
		private String exchangeReturnNumber;
		private String notes;
	}

	/** One item line; the ticket's totals and payments are not repeated on it. */
	@Data
	@EqualsAndHashCode(callSuper = true)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static class LineRow extends ExportItemRow {
		private String storeCode;
		private String storeName;
		private String salesNumber;
		private LocalDateTime salesDate;
		private String status;
		private String cashier;
		private String sessionNumber;
		private String customerCode;
		private String customerName;
		private Double discountPercentage;
		private Double discountAmount;
		private String discountSource;
		private String promotionCode;
		private String promotionName;
		private Integer vatPercent;
		private Double vatAmount;
	}
}
