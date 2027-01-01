package com.digithink.zsretail.headoffice.storesetting;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.storesetting.StoreSettingRefusal;
import com.digithink.zsretail.headoffice.model.Store;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.Getter;

/**
 * 3.12.0 (ZEN): where one store is with the settings of the head office, from what it last told; 3.13.0: with its company
 * information too ({@link HoCompanyInfoAPI}); 3.14.0: with the orders for its ERP jobs (StoreJobsState).
 */
@Getter
public final class StoreSettingsState {

	public enum State {
		/** The store never called the head office. */
		NOT_CONNECTED,
		/** Older than the version that brought them: it receives nothing until it is updated. */
		TOO_OLD,
		/** It did not tell its settings yet (at its next heartbeats). */
		NOT_TOLD,
		/** At least one setting refused. */
		REFUSED,
		/** None refused, at least one the store changed since. */
		DIFFERENT,
		/** At least one not received yet, or received and waiting for the end of the sessions; nothing else. */
		WAITING,
		/** Every setting set here that the store has has the same value there. */
		UP_TO_DATE
	}

	/** A setting set here whose value is not the store's. */
	@Getter
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static final class Line {
		private String code;
		private String headOfficeValue;
		/** Absent: the store has no such setting. */
		private String storeValue;
		/** Refused: the code of the refusal, its English text, the values of its message. Waiting: SESSION_OPEN, or none. */
		private String reason;
		private String message;
		private Map<String, Object> params;
	}

	/** What the head office set: a setting, a field of the company information. */
	public interface Sent {
		String getCode();

		String getValue();

		long getRevision();
	}

	/** Whether a store's value is the head office's. */
	public interface Same {
		boolean same(String code, String headOfficeValue, String storeValue);
	}

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final Long storeId;
	private final String code;
	private final String name;
	private final boolean active;
	private State state;
	/** When the store told its settings last (it tells them only when they changed). */
	private LocalDateTime toldAt;
	private final List<Line> different = new ArrayList<>();
	private final List<Line> refused = new ArrayList<>();
	private final List<Line> waiting = new ArrayList<>();
	/** 3.14.0: refused because the store has not the function (StoreSettingRefusal.SETTING_ABSENT): nothing to correct, in no count. */
	private final List<Line> absent = new ArrayList<>();

	/** {@code told}: what the store last told (the JSON of HeadOfficeHeartbeatDTO.StoreSettings) and when; null: nothing yet. */
	public StoreSettingsState(Store store, Collection<? extends Sent> settings, String told, LocalDateTime toldAt, int[] fromVersion,
			Same same) {
		this.storeId = store.getId();
		this.code = store.getCode();
		this.name = store.getName();
		this.active = Boolean.TRUE.equals(store.getActive());
		HeadOfficeHeartbeatDTO.StoreSettings report = told == null ? null : read(told);
		if (store.getLastContact() == null) {
			state = State.NOT_CONNECTED;
		} else if (!Store.versionAtLeast(store.getAppVersion(), fromVersion)) {
			state = State.TOO_OLD;
		} else if (report == null) {
			state = State.NOT_TOLD;
		} else {
			this.toldAt = toldAt;
			settings.forEach(setting -> compare(setting, report, same));
			state = !refused.isEmpty() ? State.REFUSED : !different.isEmpty() ? State.DIFFERENT
					: !waiting.isEmpty() ? State.WAITING : State.UP_TO_DATE;
		}
	}

	private void compare(Sent setting, HeadOfficeHeartbeatDTO.StoreSettings report, Same same) {
		String here = setting.getCode();
		Line line = new Line();
		line.code = here;
		line.headOfficeValue = setting.getValue();
		line.storeValue = report.getValues() == null ? null : report.getValues().get(here);
		if (line.storeValue != null && same.same(here, line.headOfficeValue, line.storeValue)) {
			return; // whatever happened before: nothing to do
		}
		Long received = report.getReceived() == null ? null : report.getReceived().get(here);
		HeadOfficeHeartbeatDTO.Refusal refusal = report.getRefused() == null ? null : report.getRefused().get(here);
		boolean present = received != null && received >= setting.getRevision();
		if (refusal != null && present && HeadOfficeHeartbeatDTO.StoreSettings.SESSION_OPEN.equals(refusal.getReason())) {
			line.reason = refusal.getReason();
			waiting.add(line);
			return;
		}
		if (refusal != null && (present || HeadOfficeHeartbeatDTO.StoreSettings.TECHNICAL_ERROR.equals(refusal.getReason()))) {
			line.reason = refusal.getReason();
			line.message = refusal.getMessage();
			line.params = refusal.getParams();
			(StoreSettingRefusal.SETTING_ABSENT.equals(line.reason) ? absent : refused).add(line);
		} else {
			(present ? different : waiting).add(line);
		}
	}

	private static HeadOfficeHeartbeatDTO.StoreSettings read(String text) {
		try {
			return MAPPER.readValue(text, HeadOfficeHeartbeatDTO.StoreSettings.class);
		} catch (JsonProcessingException e) {
			return null;
		}
	}
}
