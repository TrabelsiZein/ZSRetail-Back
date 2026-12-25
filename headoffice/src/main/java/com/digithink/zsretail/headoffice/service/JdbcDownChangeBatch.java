package com.digithink.zsretail.headoffice.service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.model.enumeration.DataDomain;

/**
 * The change rows of many codes for one store, or for every store (store_id null), written inside the caller's transaction
 * (JdbcTemplate joins the JPA transaction's connection). The same rows as the JPA path of {@link CopiesDownFeed}: per code, the
 * row gets its new number (updated_at now); a code without a row gets one (active, created and updated now, created by
 * System, as _BaseEntity). Used where thousands of codes change at once: a store's stock point, a data import, the item images.
 * <p>
 * 3.12.0: one statement for {@value #BATCH} codes, no more one or two per code: 40,000 codes in 4 s, they took 17 s.
 */
@Component
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class JdbcDownChangeBatch {

	/** Codes per statement. Measured on ZEN's 346,000 rows: 1,000 are slower (SQL Server then reads the table). */
	static final int BATCH = 500;

	private final JdbcTemplate jdbc;

	public JdbcDownChangeBatch(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** versions: code to its new number, in order, each code once. */
	public void write(DataDomain domain, long storeId, Map<String, Long> versions) {
		write(domain, Long.valueOf(storeId), versions);
	}

	/** 3.1.1: the every-store rows (store_id null) of these codes, as {@link #write} for one store. */
	public void writeEveryStore(DataDomain domain, Map<String, Long> versions) {
		write(domain, null, versions);
	}

	/**
	 * The statement for this many codes. The casts: the driver sends text as nvarchar, domain and record_code are varchar;
	 * without them SQL Server converts the column and cannot seek uk_ho_down_change (227 s for 16,038 codes on the rehearsal).
	 */
	static String statement(int codes, boolean everyStore) {
		return "MERGE INTO ho_down_change AS h USING (SELECT * FROM (VALUES "
				+ String.join(", ", Collections.nCopies(codes, "(CAST(? AS varchar(100)), CAST(? AS bigint))"))
				+ ") AS x (code, version)) AS v ON (h.domain = CAST(? AS varchar(20)) AND h.record_code = v.code AND h.store_id "
				+ (everyStore ? "IS NULL" : "= CAST(? AS bigint)") + ")"
				+ " WHEN MATCHED THEN UPDATE SET change_version = v.version, updated_at = ?"
				+ " WHEN NOT MATCHED THEN INSERT (active, created_at, created_by, updated_at, change_version, domain, record_code,"
				+ " store_id) VALUES (1, ?, 'System', ?, v.version, CAST(? AS varchar(20)), v.code, "
				+ (everyStore ? "NULL" : "CAST(? AS bigint)") + ");";
	}

	private void write(DataDomain domain, Long storeId, Map<String, Long> versions) {
		Timestamp now = Timestamp.valueOf(LocalDateTime.now());
		List<Map.Entry<String, Long>> entries = new ArrayList<>(versions.entrySet());
		for (int from = 0; from < entries.size(); from += BATCH) {
			List<Map.Entry<String, Long>> chunk = entries.subList(from, Math.min(from + BATCH, entries.size()));
			List<Object> values = new ArrayList<>();
			for (Map.Entry<String, Long> entry : chunk) {
				values.add(entry.getKey());
				values.add(entry.getValue());
			}
			values.add(domain.name());
			if (storeId != null) {
				values.add(storeId);
			}
			values.addAll(Arrays.asList(now, now, now, domain.name()));
			if (storeId != null) {
				values.add(storeId);
			}
			int written = jdbc.update(statement(chunk.size(), storeId == null), values.toArray());
			if (written != chunk.size()) { // never guess: the caller's transaction is undone
				throw new IllegalStateException("ho_down_change: " + written + " rows written for " + chunk.size() + " codes of "
						+ (storeId == null ? "every store" : "store " + storeId));
			}
		}
	}
}
