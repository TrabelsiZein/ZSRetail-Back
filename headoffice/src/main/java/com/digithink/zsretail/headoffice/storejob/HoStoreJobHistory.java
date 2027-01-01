package com.digithink.zsretail.headoffice.storejob;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.headoffice.service.ChangeFilter;
import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobChange;
import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobChange.Action;
import com.digithink.zsretail.headoffice.storejob.repository.HoStoreJobChangeRepository;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.Data;
import lombok.NoArgsConstructor;

/** 3.14.0: the history of the ERP jobs of the stores, one line per action, written in the transaction of the action. */
@Service
@ConditionalOnInstallation(Installation.STORE_JOBS)
public class HoStoreJobHistory {

	/** What one store was sent. */
	@Data
	@NoArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static class StoreLine {
		private Long storeId;
		private String code;
		private String name;
		/** StoreJobOrder's code to the value: the schedule is the store's own hour. */
		private Map<String, String> values;
		/** An export turned on, or run: the documents that waited there, as last told; absent: not known. */
		private Long waiting;
		/** A preview only, an export turned on: its next run when it is more than 24 hours away, nothing leaves before; else absent. */
		private String notBefore;
	}

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final TypeReference<List<StoreLine>> LINES = new TypeReference<List<StoreLine>>() {
	};

	private final HoStoreJobChangeRepository rows;

	public HoStoreJobHistory(HoStoreJobChangeRepository rows) {
		this.rows = rows;
	}

	/** {@code change}: its action and its own fields; the rest is written here. */
	void add(HoStoreJobChange change, List<StoreLine> stores, String user) {
		change.setChangedAt(LocalDateTime.now());
		change.setChangedBy(user == null ? "" : user);
		change.setStores(write(stores));
		rows.save(change);
	}

	/**
	 * {total, page, size, rows, people}, the last action first. The filters: ChangeFilter's period, action and who did it (no text
	 * here), {@code job} (ErpSyncJobType; a copy has none) and {@code store} (its code).
	 */
	Map<String, Object> page(ChangeFilter filter, String job, String store, int page, int size) {
		filter.setText(null);
		Specification<HoStoreJobChange> kept = filter.spec(Action.class, Collections.emptyMap());
		if (!blank(job)) {
			ErpSyncJobType asked = Arrays.stream(ErpSyncJobType.values()).filter(one -> one.name().equals(job.trim())).findFirst()
					.orElse(null);
			kept = kept.and((root, query, cb) -> asked == null ? cb.disjunction() : cb.equal(root.get("job"), asked));
		}
		if (!blank(store)) { // the code between its JSON quotes: S1 is not S10
			String like = "%" + escape("\"code\":" + write(store.trim())) + "%";
			kept = kept.and((root, query, cb) -> cb.like(root.get("stores"), like, '\\'));
		}
		Page<HoStoreJobChange> found = rows.findAll(kept, ChangeFilter.page(page, size));
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("total", found.getTotalElements());
		answer.put("page", found.getNumber());
		answer.put("size", found.getSize());
		answer.put("rows", found.getContent().stream().map(HoStoreJobHistory::shown).collect(Collectors.toList()));
		answer.put("people", ChangeFilter.people(rows.people()));
		return answer;
	}

	private static Map<String, Object> shown(HoStoreJobChange row) {
		Map<String, Object> line = new LinkedHashMap<>();
		line.put("id", row.getId());
		line.put("changedAt", row.getChangedAt());
		line.put("changedBy", row.getChangedBy());
		line.put("action", row.getAction());
		line.put("job", row.getJob());
		line.put("schedule", row.getSchedule());
		line.put("gapMinutes", row.getGapMinutes());
		line.put("fromStore", row.getFromStore());
		try {
			line.put("stores", MAPPER.readValue(row.getStores(), LINES));
		} catch (JsonProcessingException e) {
			line.put("stores", new ArrayList<>());
		}
		return line;
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}

	private static String escape(String text) {
		return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private static String write(Object value) {
		try {
			return MAPPER.writeValueAsString(value);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}
}
