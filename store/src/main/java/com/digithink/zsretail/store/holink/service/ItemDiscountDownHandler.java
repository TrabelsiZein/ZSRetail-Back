package com.digithink.zsretail.store.holink.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ItemDiscountCopyDTO;
import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.service.ItemDiscounts;
import com.digithink.zsretail.core.service.PromotionService;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.model.DownCursor;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.12.0 (ZEN): the store side of the copies down ITEM_DISCOUNTS, the discounts per item (docs/modules/head-office.md, "The
 * discounts per item in the stores"), where the promotions are the head office's. The rows received for a code take the place of
 * the store's; a code no item of the store has yet is kept, the prices find it when the item arrives. A page is saved whole or
 * not at all (then pulled again); the same page again writes nothing. No tracking row per record: a record never waits and is
 * never refused alone.
 * <p>
 * Pulled only once the head office told, in a heartbeat answer, that it has such discounts ({@link #announced}): a customer
 * without them, or an older head office, gets no request.
 */
@Component
@ConditionalOnInstallation(Installation.PROMOTIONS_FROM_HEAD_OFFICE)
public class ItemDiscountDownHandler implements DownHandler {

	/** The codes asked per page: the head office's most. */
	static final int PAGE_SIZE = 500;

	private static final int TIMEOUT_SECONDS = 60;
	private static final int BATCH = 500;
	private static final String USER = PromotionService.HEAD_OFFICE_USER;

	/**
	 * The table locked until the page is saved (SQL Server; H2 ignores the hint). The price of a sale reads the row through the
	 * index of the codes: a row deleted under such a read could end in a deadlock, the sale's price refused. This way the
	 * read waits for the page, a fraction of a second.
	 */
	static final String LOCK = "select max(id) from item_discount with (tablockx)";

	private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

	private final JdbcTemplate jdbc;
	private final DownCursorRepository cursors;
	private final TransactionTemplate transactions;

	/** The last change the head office told; null: none, or not heard since the start. */
	private volatile Long announced;

	public ItemDiscountDownHandler(JdbcTemplate jdbc, DownCursorRepository cursors, PlatformTransactionManager transactions) {
		this.jdbc = jdbc;
		this.cursors = cursors;
		this.transactions = new TransactionTemplate(transactions);
		this.transactions.setTimeout(TIMEOUT_SECONDS);
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.ITEM_DISCOUNTS;
	}

	@Override
	public int pageSize() {
		return PAGE_SIZE;
	}

	/** The itemDiscountsVersion of a heartbeat answer; null: the head office has none, or is older than 3.12.0. */
	public void announced(Long version) {
		announced = version;
	}

	@Override
	public boolean active() {
		return announced != null;
	}

	/** The head office has a change this store does not have (or its database was restored: the cursor is after its last one). */
	public boolean isBehind() {
		Long last = announced;
		return last != null && !last.equals(cursor());
	}

	/**
	 * What the heartbeat tells the head office: the last change this store has, 0: none. Null, the heartbeat leaves without it:
	 * nothing was told yet (no query), or it cannot be read.
	 */
	public Long received() {
		try {
			return announced == null ? null : cursor();
		} catch (RuntimeException e) {
			return null;
		}
	}

	private Long cursor() {
		String value = cursors.findByDomain(DataDomain.ITEM_DISCOUNTS).map(DownCursor::getCursorValue).orElse("").trim();
		return value.isEmpty() ? 0L : Long.valueOf(value);
	}

	/** Not in the counts of the records received: a page is one line of the exchange log. */
	@Override
	public boolean tracked() {
		return false;
	}

	// ─── A page ──────────────────────────────────────────────────

	/** A row of item_discount; id null: received, not written yet. */
	private static final class Row {
		Long id;
		String code;
		BigDecimal percentage;
		LocalDate start;
		LocalDate end;
		boolean fromHeadOffice;
	}

	@Override
	public DownApplyResult apply(List<JsonNode> records, List<String> removed) {
		Map<String, List<Row>> received = new LinkedHashMap<>();
		List<String> codes = new ArrayList<>(removed);
		records.forEach(record -> {
			codes.add(record.path("code").asText());
			received.put(key(record.path("code").asText()), read(record));
		});
		removed.forEach(code -> received.put(key(code), Collections.emptyList()));
		DownApplyResult result = DownApplyResult.none();
		if (!received.isEmpty()) {
			transactions.executeWithoutResult(status -> write(received, codes, result));
		}
		return result;
	}

	/** An unreadable record refuses its page: applied without it, the store would sell at another price and nobody would know. */
	private static List<Row> read(JsonNode record) {
		ItemDiscountCopyDTO copy;
		try {
			copy = MAPPER.treeToValue(record, ItemDiscountCopyDTO.class);
		} catch (Exception e) {
			throw new IllegalArgumentException("unreadable record " + record.path("code").asText("?") + " (" + SalesCopyFinder.cause(e)
					+ ")", e);
		}
		List<Row> rows = new ArrayList<>();
		for (ItemDiscountCopyDTO.Row discount : copy.getDiscounts()) {
			if (copy.getCode() == null || copy.getCode().trim().isEmpty() || discount.getPercentage() == null
					|| discount.getStartDate() == null) {
				throw new IllegalArgumentException("incomplete record " + copy.getCode());
			}
			Row row = new Row();
			row.code = copy.getCode().trim();
			row.percentage = discount.getPercentage().setScale(ItemDiscount.DECIMALS, RoundingMode.HALF_UP);
			row.start = discount.getStartDate();
			row.end = discount.getEndDate();
			rows.add(row);
		}
		return rows;
	}

	/** Only what differs is written: a row is one code and one start date. */
	private void write(Map<String, List<Row>> received, List<String> codes, DownApplyResult result) {
		Map<String, Map<LocalDate, Row>> stored = stored(codes);
		List<Row> inserted = new ArrayList<>();
		List<Row> updated = new ArrayList<>();
		List<Row> deleted = new ArrayList<>();
		received.forEach((code, rows) -> {
			Map<LocalDate, Row> here = stored.getOrDefault(code, new HashMap<>());
			int before = inserted.size() + updated.size() + deleted.size();
			boolean had = !here.isEmpty();
			for (Row row : rows) {
				Row same = here.remove(row.start);
				if (same == null) {
					inserted.add(row);
				} else if (!same.fromHeadOffice || same.percentage.compareTo(row.percentage) != 0
						|| !Objects.equals(same.end, row.end)) {
					row.id = same.id;
					updated.add(row);
				}
			}
			deleted.addAll(here.values());
			if (before == inserted.size() + updated.size() + deleted.size()) {
				result.addUnchanged();
			} else if (rows.isEmpty() && had) {
				result.addRemoved();
			} else {
				result.addApplied();
			}
		});
		if (inserted.isEmpty() && updated.isEmpty() && deleted.isEmpty()) {
			return;
		}
		jdbc.queryForObject(LOCK, Long.class);
		Timestamp now = Timestamp.valueOf(LocalDateTime.now());
		jdbc.batchUpdate("delete from item_discount where id = ?", deleted, BATCH, (ps, row) -> ps.setLong(1, row.id));
		jdbc.batchUpdate("update item_discount set percentage = ?, end_date = ?, origin = 'HEAD_OFFICE', updated_at = ?,"
				+ " updated_by = ? where id = ?", updated, BATCH, (ps, row) -> {
					ps.setBigDecimal(1, row.percentage);
					day(ps, 2, row.end);
					ps.setTimestamp(3, now);
					ps.setString(4, USER);
					ps.setLong(5, row.id);
				});
		jdbc.batchUpdate("insert into item_discount (active, created_at, created_by, updated_at, updated_by, code, percentage,"
				+ " start_date, end_date, origin) values (?, ?, ?, ?, ?, ?, ?, ?, ?, 'HEAD_OFFICE')", inserted, BATCH, (ps, row) -> {
					ps.setBoolean(1, true);
					ps.setTimestamp(2, now);
					ps.setString(3, USER);
					ps.setTimestamp(4, now);
					ps.setString(5, USER);
					ps.setString(6, row.code);
					ps.setBigDecimal(7, row.percentage);
					ps.setDate(8, Date.valueOf(row.start));
					day(ps, 9, row.end);
				});
		ItemDiscounts.written();
	}

	/** Every row of these codes, by code then start date. */
	private Map<String, Map<LocalDate, Row>> stored(List<String> codes) {
		Map<String, Map<LocalDate, Row>> stored = new HashMap<>();
		for (int from = 0; from < codes.size(); from += BATCH) {
			List<String> chunk = codes.subList(from, Math.min(codes.size(), from + BATCH));
			jdbc.query("select id, code, percentage, start_date, end_date, origin from item_discount where code in ("
					+ String.join(", ", Collections.nCopies(chunk.size(), "?")) + ")", rs -> {
						Row row = new Row();
						row.id = rs.getLong(1);
						row.percentage = rs.getBigDecimal(3);
						row.start = rs.getDate(4).toLocalDate();
						row.end = rs.getDate(5) == null ? null : rs.getDate(5).toLocalDate();
						row.fromHeadOffice = "HEAD_OFFICE".equals(rs.getString(6));
						stored.computeIfAbsent(key(rs.getString(2)), k -> new HashMap<>()).put(row.start, row);
					}, chunk.toArray());
		}
		return stored;
	}

	private static void day(PreparedStatement ps, int index, LocalDate day) throws SQLException {
		if (day == null) {
			ps.setNull(index, Types.DATE);
		} else {
			ps.setDate(index, Date.valueOf(day));
		}
	}

	/** A code in any case, as SQL Server compares it. */
	private static String key(String code) {
		return code.trim().toLowerCase(Locale.ROOT);
	}
}
