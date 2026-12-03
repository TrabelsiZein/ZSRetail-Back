package com.digithink.zsretail.headoffice.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;
import javax.persistence.Query;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.headoffice.dto.ConventionOverrunDTO;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.6.0, conventions step 6, part R1 (decision 13; docs/modules/conventions.md, "The overruns (part R1, head office)"):
 * the cards whose use in the network went over a limit of their convention in a month, computed from the ticket and
 * return copies (U1's columns), nothing stored, read only. N1's counting rules: the stores whose reported
 * owner_promotions is HEAD_OFFICE only; tickets COMPLETED or REFUNDED; a use while convention_use is 1; the calendar day
 * and month of the payment (completed_date); a COMPLETED return gives its amount back to the month (and day) of the
 * original sale. Judged with today's limits of the convention (each row says the limit); a convention without limits
 * never appears. One row per card, per limit, per period: the day for uses per day, the month for the two others.
 * <p>
 * The amounts in SQL with Quantities.roundExactSum's steps: each float to decimal(38,18) (SQL Server rounds the float's
 * binary value), the sum exact, rounded half up to 9 decimals, then to the millime; proved on SQL Server against
 * roundExactSum (docs). The rows are sorted and paged in the query (OFFSET / FETCH). Each page row's stores: one more
 * query for the page's cards, their day sums at 18 decimals added in Java the same way.
 * <p>
 * Step 5, part B2: the month's queries also say {@code convention_code is not null}: the date-led indexes are filtered
 * on it since B2 (SQL Server uses a filtered index only when the query implies its filter). The same rows as before: a
 * copy with a card always carries its convention's code, and a row without a code never joined a convention.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoConventionOverrunService {

	public static final String USES_PER_DAY = "USES_PER_DAY";
	public static final String USES_PER_MONTH = "USES_PER_MONTH";
	public static final String AMOUNT_PER_MONTH = "AMOUNT_PER_MONTH";
	static final String[] KINDS = { null, USES_PER_DAY, USES_PER_MONTH, AMOUNT_PER_MONTH };

	public static final int MAX_PAGE_SIZE = 100;
	public static final String MONTH_INVALID = "CONVENTION_OVERRUN_MONTH_INVALID";

	@PersistenceContext
	private EntityManager entities;

	@Autowired
	private StoreRepository stores;

	private Supplier<LocalDate> today = LocalDate::now;

	public HoConventionOverrunService() {
	}

	/** The tests: the collaborators given. */
	HoConventionOverrunService(EntityManager entities, StoreRepository stores, Supplier<LocalDate> today) {
		this.entities = entities;
		this.stores = stores;
		this.today = today;
	}

	// ─── The calls ───────────────────────────────────────────────────

	/** The page of overruns of a month ("yyyy-MM", the current month when blank) with the filters (null: none). */
	@Transactional(readOnly = true)
	public Map<String, Object> list(String month, Long conventionId, Long storeId, String search, int page, int size) {
		YearMonth ym = month(month);
		int p = Math.max(0, page);
		int s = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
		List<Long> headOffice = new ArrayList<>(stores.promotionsFromHeadOfficeIds());
		List<ConventionOverrunDTO> content = new ArrayList<>();
		long total = 0;
		if (!headOffice.isEmpty()) {
			Filters f = new Filters(ym, conventionId, storeId, search, headOffice);
			total = ((Number) f.bind(entities.createNativeQuery("select count(*) " + FROM_ROWS)).getSingleResult())
					.longValue();
			if (total > 0) {
				content = rows(ym, f, headOffice, (long) p * s, s);
			}
		}
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("month", ym.toString());
		result.put("content", content);
		result.put("totalElements", total);
		result.put("totalPages", (int) ((total + s - 1) / s));
		result.put("number", p);
		result.put("size", s);
		return result;
	}

	/** A page of rows (the page's order), with each one's stores. */
	private List<ConventionOverrunDTO> rows(YearMonth ym, Filters f, List<Long> headOffice, long offset, int size) {
		Query rows = f.bind(entities.createNativeQuery(SELECT_ROWS + FROM_ROWS + ORDER_ROWS));
		rows.setParameter("offset", offset);
		rows.setParameter("size", size);
		List<ConventionOverrunDTO> content = new ArrayList<>();
		for (Object row : rows.getResultList()) {
			content.add(row(ym, (Object[]) row));
		}
		addStores(ym, headOffice, content);
		return content;
	}

	/** The rows read by pages of this many (each page's card numbers in one IN list). */
	static final int EXPORT_CHUNK = 1000;

	/**
	 * Part B4: the Excel file of the filters on screen (as {@link #list}): the header block and the count, then every
	 * row in the page's order by pages of {@value #EXPORT_CHUNK}, at most the file's limit.
	 */
	@Transactional(readOnly = true)
	public void export(String month, Long conventionId, Long storeId, String search, ConventionOverrunExcel excel) {
		YearMonth ym = month(month);
		List<Long> headOffice = new ArrayList<>(stores.promotionsFromHeadOfficeIds());
		Filters f = new Filters(ym, conventionId, storeId, search, headOffice);
		long total = headOffice.isEmpty() ? 0
				: ((Number) f.bind(entities.createNativeQuery("select count(*) " + FROM_ROWS)).getSingleResult())
						.longValue();
		String convention = null;
		if (conventionId != null) {
			Convention c = entities.find(Convention.class, conventionId);
			convention = c == null ? "#" + conventionId : c.getCode() + " — " + c.getName();
		}
		String store = null;
		if (storeId != null) {
			Store st = stores.findById(storeId).orElse(null);
			store = st == null ? "#" + storeId : st.getCode() + " — " + st.getName();
		}
		excel.begin(ym, convention, store, search, LocalDateTime.now(), total);
		long last = Math.min(total, excel.getLimit());
		for (long offset = 0; offset < last; offset += EXPORT_CHUNK) {
			for (ConventionOverrunDTO row : rows(ym, f, headOffice, offset, (int) Math.min(EXPORT_CHUNK, last - offset))) {
				excel.row(row);
			}
		}
	}

	/** The number of overrun rows of a month, every convention and store. */
	@Transactional(readOnly = true)
	public Map<String, Object> count(String month) {
		YearMonth ym = month(month);
		List<Long> headOffice = new ArrayList<>(stores.promotionsFromHeadOfficeIds());
		long count = headOffice.isEmpty() ? 0
				: ((Number) new Filters(ym, null, null, null, headOffice)
						.bind(entities.createNativeQuery("select count(*) " + FROM_ROWS)).getSingleResult()).longValue();
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("month", ym.toString());
		result.put("count", count);
		return result;
	}

	/** The month asked ("yyyy-MM"; blank: the current one); 400 CONVENTION_OVERRUN_MONTH_INVALID otherwise. */
	public YearMonth month(String month) {
		if (month == null || month.trim().isEmpty()) {
			return YearMonth.from(today.get());
		}
		try {
			return YearMonth.parse(month.trim());
		} catch (DateTimeParseException e) {
			throw new ConventionException(HttpStatus.BAD_REQUEST.value(), MONTH_INVALID,
					"month is not a month (yyyy-MM): " + month, "month", month);
		}
	}

	// ─── The rows' query ─────────────────────────────────────────────

	/**
	 * Every candidate group of the month: (1) a card's uses of a day, (2) of the month, (3) its amount of the month
	 * (tickets less the returns given back to that month). {@code mine}: the filter store's tickets (and returns, for the
	 * amount) in the group. The status literals are varchar (the columns' type); the codes and numbers nvarchar.
	 */
	static final String DAY_USES = "select t.convention_card_number card, t.convention_code code,"
			+ " cast(t.completed_date as date) on_day, count(*) uses,"
			+ " sum(case when t.store_id = :storeId then 1 else 0 end) mine"
			+ " from ho_ticket t where t.convention_card_number is not null and t.convention_code is not null"
			+ " and t.completed_date >= :from and t.completed_date < :to"
			+ " and t.status in ('COMPLETED', 'REFUNDED') and t.convention_use = 1 and t.store_id in (:stores)"
			+ " group by t.convention_card_number, t.convention_code, cast(t.completed_date as date)";

	/**
	 * The month's uses are the sum of the day groups (not a second grouping of the tickets by card: SQL Server would
	 * then read the card-led U1 index whole, every month kept, to group in its order).
	 */
	static final String GROUPS = "select 1 row_kind, du.card, du.code, du.on_day, du.uses,"
			+ " cast(null as decimal(38,3)) amount, du.mine from (" + DAY_USES + ") du"
			+ " union all"
			+ " select 2, dm.card, dm.code, cast(null as date), sum(dm.uses), cast(null as decimal(38,3)), sum(dm.mine)"
			+ " from (" + DAY_USES + ") dm group by dm.card, dm.code"
			+ " union all"
			+ " select 3, a.card, a.code, cast(null as date), cast(null as int),"
			+ " cast(round(round(sum(a.amount), 9), 3) as decimal(38,3)), sum(a.mine) from ("
			+ " select t.convention_card_number card, t.convention_code code,"
			+ " cast(t.convention_amount as decimal(38,18)) amount,"
			+ " case when t.store_id = :storeId then 1 else 0 end mine"
			+ " from ho_ticket t where t.convention_card_number is not null and t.convention_code is not null"
			+ " and t.completed_date >= :from and t.completed_date < :to"
			+ " and t.status in ('COMPLETED', 'REFUNDED') and t.convention_amount is not null"
			+ " and t.store_id in (:stores)"
			+ " union all"
			+ " select r.convention_card_number, r.convention_code, -cast(r.convention_amount as decimal(38,18)),"
			+ " case when r.store_id = :storeId then 1 else 0 end"
			+ " from ho_return r where r.convention_card_number is not null and r.convention_code is not null"
			+ " and r.original_completed_date >= :from and r.original_completed_date < :to"
			+ " and r.status = 'COMPLETED' and r.convention_amount is not null and r.store_id in (:stores)"
			+ ") a group by a.card, a.code";

	/** The groups over a limit of today (none: never), joined to their convention and card (the holder). */
	static final String FROM_ROWS = "from (" + GROUPS + ") g"
			+ " join convention c on c.code = g.code"
			+ " left join convention_card cc on cc.card_number = g.card and cc.convention_id = c.id"
			+ " where ((g.row_kind = 1 and c.max_uses_per_day is not null and g.uses > c.max_uses_per_day)"
			+ " or (g.row_kind = 2 and c.max_uses_per_month is not null and g.uses > c.max_uses_per_month)"
			+ " or (g.row_kind = 3 and c.max_amount_per_month is not null"
			+ " and g.amount > cast(c.max_amount_per_month as decimal(38,3))))"
			+ " and (:conventionId = 0 or c.id = :conventionId)"
			+ " and (:storeId = 0 or g.mine > 0)"
			+ " and (:pattern = '%' or upper(g.card) like upper(:pattern) escape '\\'"
			+ " or upper(cc.holder_name) like upper(:pattern) escape '\\')";

	static final String SELECT_ROWS = "select c.id, c.code, c.name, g.card, cc.holder_name, g.row_kind, g.on_day, g.uses,"
			+ " g.amount, c.max_uses_per_day, c.max_uses_per_month, c.max_amount_per_month ";

	static final String ORDER_ROWS = " order by c.code, g.card, g.row_kind, g.on_day"
			+ " offset :offset rows fetch next :size rows only";

	/** The filters bound: the month's range, the stores, 0 for "no convention / no store", '%' for no search. */
	static final class Filters {

		final LocalDateTime from;
		final LocalDateTime to;
		final long conventionId;
		final long storeId;
		final String pattern;
		final Collection<Long> stores;

		Filters(YearMonth month, Long conventionId, Long storeId, String search, Collection<Long> stores) {
			this.from = month.atDay(1).atStartOfDay();
			this.to = from.plusMonths(1);
			this.conventionId = conventionId == null ? 0L : conventionId;
			this.storeId = storeId == null ? 0L : storeId;
			this.pattern = pattern(search);
			this.stores = stores;
		}

		Query bind(Query q) {
			q.setParameter("from", from);
			q.setParameter("to", to);
			q.setParameter("stores", stores);
			q.setParameter("storeId", storeId);
			q.setParameter("conventionId", conventionId);
			q.setParameter("pattern", pattern);
			return q;
		}
	}

	/** "%" for no search; otherwise "%text%", trimmed, LIKE's own characters escaped. */
	static String pattern(String search) {
		if (search == null || search.trim().isEmpty()) {
			return "%";
		}
		String text = search.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_").replace("[", "\\[");
		return "%" + text + "%";
	}

	private static ConventionOverrunDTO row(YearMonth month, Object[] r) {
		ConventionOverrunDTO dto = new ConventionOverrunDTO();
		dto.setConventionId(((Number) r[0]).longValue());
		dto.setConventionCode((String) r[1]);
		dto.setConventionName((String) r[2]);
		dto.setCardNumber((String) r[3]);
		dto.setHolderName((String) r[4]);
		int kind = ((Number) r[5]).intValue();
		dto.setLimit(KINDS[kind]);
		dto.setMonth(month.toString());
		if (kind == 1) {
			dto.setDay(date(r[6]).toString());
		}
		if (kind == 3) {
			BigDecimal actual = decimal(r[8]).setScale(3, RoundingMode.HALF_UP);
			BigDecimal max = BigDecimal.valueOf(((Number) r[11]).doubleValue()).setScale(3, RoundingMode.HALF_UP);
			dto.setMax(max);
			dto.setActual(actual);
			dto.setOver(actual.subtract(max));
		} else {
			long uses = ((Number) r[7]).longValue();
			long max = ((Number) r[kind == 1 ? 9 : 10]).longValue();
			dto.setMax(BigDecimal.valueOf(max));
			dto.setActual(BigDecimal.valueOf(uses));
			dto.setOver(BigDecimal.valueOf(uses - max));
		}
		return dto;
	}

	// ─── Each row's stores ───────────────────────────────────────────

	/**
	 * Per store, card, code and day: the uses (convention_use 1) and the amount at 18 decimals (tickets, less the
	 * returns given back to that day's sale). A return counts at the store that made it (a store's part can be
	 * negative when it took back another store's sale).
	 */
	static final String PARTS = "select x.store_id, x.card, x.code, x.on_day, sum(x.use1) uses, sum(x.amount) amount from ("
			+ " select t.store_id, t.convention_card_number card, t.convention_code code, cast(t.completed_date as date) on_day,"
			+ " case when t.convention_use = 1 then 1 else 0 end use1,"
			+ " cast(coalesce(t.convention_amount, 0) as decimal(38,18)) amount"
			+ " from ho_ticket t where t.convention_card_number in (:cards)"
			+ " and t.completed_date >= :from and t.completed_date < :to"
			+ " and t.status in ('COMPLETED', 'REFUNDED') and t.store_id in (:stores)"
			+ " union all"
			+ " select r.store_id, r.convention_card_number, r.convention_code, cast(r.original_completed_date as date), 0,"
			+ " -cast(coalesce(r.convention_amount, 0) as decimal(38,18))"
			+ " from ho_return r where r.convention_card_number in (:cards)"
			+ " and r.original_completed_date >= :from and r.original_completed_date < :to"
			+ " and r.status = 'COMPLETED' and r.store_id in (:stores)"
			+ ") x group by x.store_id, x.card, x.code, x.on_day";

	private void addStores(YearMonth month, List<Long> headOffice, List<ConventionOverrunDTO> rows) {
		if (rows.isEmpty()) {
			return;
		}
		Set<String> cards = new HashSet<>();
		rows.forEach(r -> cards.add(r.getCardNumber()));
		Query q = entities.createNativeQuery(PARTS);
		q.setParameter("cards", cards);
		q.setParameter("from", month.atDay(1).atStartOfDay());
		q.setParameter("to", month.atDay(1).atStartOfDay().plusMonths(1));
		q.setParameter("stores", headOffice);
		// card|code -> store -> day -> {uses, amount at 18}
		Map<String, Map<Long, Map<LocalDate, Object[]>>> parts = new HashMap<>();
		Set<Long> storeIds = new HashSet<>();
		for (Object o : q.getResultList()) {
			Object[] r = (Object[]) o;
			long store = ((Number) r[0]).longValue();
			storeIds.add(store);
			parts.computeIfAbsent(r[1] + "|" + r[2], k -> new TreeMap<>()).computeIfAbsent(store, k -> new TreeMap<>())
					.put(date(r[3]), new Object[] { ((Number) r[4]).longValue(), decimal(r[5]) });
		}
		Map<Long, Store> named = new HashMap<>();
		stores.findAllById(storeIds).forEach(s -> named.put(s.getId(), s));
		for (ConventionOverrunDTO row : rows) {
			LocalDate day = row.getDay() == null ? null : LocalDate.parse(row.getDay());
			List<ConventionOverrunDTO.StorePart> list = new ArrayList<>();
			for (Map.Entry<Long, Map<LocalDate, Object[]>> store : parts
					.getOrDefault(row.getCardNumber() + "|" + row.getConventionCode(), Collections.emptyMap()).entrySet()) {
				long uses = 0;
				BigDecimal amount = BigDecimal.ZERO;
				boolean any = false;
				for (Map.Entry<LocalDate, Object[]> d : store.getValue().entrySet()) {
					if (day != null && !day.equals(d.getKey())) {
						continue;
					}
					any = true;
					uses += (Long) d.getValue()[0];
					amount = amount.add((BigDecimal) d.getValue()[1]);
				}
				if (!any) {
					continue;
				}
				Store s = named.get(store.getKey());
				ConventionOverrunDTO.StorePart part = new ConventionOverrunDTO.StorePart();
				part.setStoreId(store.getKey());
				part.setCode(s == null ? null : s.getCode());
				part.setName(s == null ? null : s.getName());
				part.setUses(uses);
				part.setAmount(amount.setScale(9, RoundingMode.HALF_UP).setScale(3, RoundingMode.HALF_UP));
				list.add(part);
			}
			list.sort((a, b) -> String.valueOf(a.getCode()).compareTo(String.valueOf(b.getCode())));
			row.setStores(list);
		}
	}

	private static BigDecimal decimal(Object value) {
		return value instanceof BigDecimal ? (BigDecimal) value : new BigDecimal(value.toString());
	}

	private static LocalDate date(Object value) {
		if (value instanceof java.sql.Date) {
			return ((java.sql.Date) value).toLocalDate();
		}
		if (value instanceof LocalDate) {
			return (LocalDate) value;
		}
		if (value instanceof java.util.Date) {
			return new java.sql.Date(((java.util.Date) value).getTime()).toLocalDate();
		}
		return LocalDate.parse(value.toString().substring(0, 10));
	}
}
