package com.digithink.zsretail.headoffice.storesetting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.core.storesetting.StoreSettingCatalogue;
import com.digithink.zsretail.core.storesetting.StoreSettingRefusal;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.storesetting.model.HoStoreSetting;
import com.digithink.zsretail.headoffice.storesetting.model.HoStoreSettingReport;

import lombok.Data;

/**
 * 3.12.0 (ZEN): the settings a head office sends to its stores (docs/modules/store-settings.md). Reading:
 * read:admin-headoffice-store-settings (or the write right); changing, sending again: write:admin-headoffice-store-settings.
 * Every refusal: {error, code, params}, 403 FORBIDDEN, 400 INVALID_VALUE, 404 UNKNOWN_SETTING, 409 NOT_SET.
 */
@RestController
@RequestMapping("admin/headoffice/store-settings")
@ConditionalOnInstallation(Installation.STORE_SETTINGS)
public class HoStoreSettingAPI {

	/** PUT's body. */
	@Data
	public static class Value {
		private String value;
	}

	/** The first version of a store that receives the settings. */
	private static final int[] FROM_VERSION = { 3, 12, 0 };

	private final HoStoreSettings settings;
	private final StoreRepository stores;
	private final CurrentUserProvider users;

	public HoStoreSettingAPI(HoStoreSettings settings, StoreRepository stores, CurrentUserProvider users) {
		this.settings = settings;
		this.stores = stores;
		this.users = users;
	}

	/**
	 * Every setting that can be sent, in the order of the store's page: [{code, section, type, options, min, max, decimals,
	 * emptyAllowed, set, value, changedAt, changedBy, stores: {different, refused, waiting}}]. {@code set} false: never set
	 * here (value null), nothing of it is sent.
	 */
	@GetMapping
	public ResponseEntity<?> list() {
		if (!canRead()) {
			return forbidden(ZZDataInitializer.STORE_SETTINGS_READ_PERMISSION);
		}
		Map<String, HoStoreSetting> set = settings.all();
		List<StoreSettingsState> states = states(set);
		Map<String, Long> different = count(states, StoreSettingsState::getDifferent);
		Map<String, Long> refused = count(states, StoreSettingsState::getRefused);
		Map<String, Long> waiting = count(states, StoreSettingsState::getWaiting);
		List<Map<String, Object>> rows = new ArrayList<>();
		for (StoreSettingCatalogue.Setting setting : StoreSettingCatalogue.all()) {
			HoStoreSetting row = set.get(setting.getCode());
			Map<String, Object> line = new LinkedHashMap<>();
			line.put("code", setting.getCode());
			line.put("section", setting.getSection());
			line.put("type", setting.getType());
			line.put("options", setting.getOptions());
			line.put("min", setting.getMin());
			line.put("max", setting.getMax());
			line.put("decimals", setting.getDecimals());
			line.put("emptyAllowed", setting.isEmptyAllowed());
			line.put("set", row != null);
			line.put("value", row == null ? null : row.getValue());
			line.put("changedAt", row == null ? null : row.getChangedAt());
			line.put("changedBy", row == null ? null : row.getChangedBy());
			Map<String, Object> counts = new LinkedHashMap<>();
			counts.put("different", different.getOrDefault(setting.getCode(), 0L));
			counts.put("refused", refused.getOrDefault(setting.getCode(), 0L));
			counts.put("waiting", waiting.getOrDefault(setting.getCode(), 0L));
			line.put("stores", counts);
			rows.add(line);
		}
		return ResponseEntity.ok(rows);
	}

	/** {value}: the new value, sent to every store; answers the list. */
	@PutMapping("/{code}")
	public ResponseEntity<?> change(@PathVariable String code, @RequestBody Value body) {
		return write(() -> settings.change(code, body.getValue(), users.getCurrentUserName()));
	}

	/** The value once more to every store, over what a store changed since; answers the list. */
	@PostMapping("/{code}/send-again")
	public ResponseEntity<?> sendAgain(@PathVariable String code) {
		return write(() -> settings.sendAgain(code, users.getCurrentUserName()));
	}

	/** Every store ({@link StoreSettingsState}), by code. No question to the stores: what their heartbeats told. */
	@GetMapping("/stores")
	public ResponseEntity<?> stores() {
		return canRead() ? ResponseEntity.ok(states(settings.all()))
				: forbidden(ZZDataInitializer.STORE_SETTINGS_READ_PERMISSION);
	}

	private List<StoreSettingsState> states(Map<String, HoStoreSetting> set) {
		List<HoStoreSetting> ordered = StoreSettingCatalogue.codes().stream().filter(set::containsKey).map(set::get)
				.collect(Collectors.toList());
		Map<Long, HoStoreSettingReport> told = settings.reports();
		return stores.findAll().stream().sorted(Comparator.comparing(Store::getCode))
				.map(store -> {
					HoStoreSettingReport row = told.get(store.getId());
					return new StoreSettingsState(store, ordered, row == null ? null : row.getReport(),
							row == null ? null : row.getReportedAt(), FROM_VERSION, StoreSettingCatalogue::same);
				}).collect(Collectors.toList());
	}

	static Map<String, Long> count(List<StoreSettingsState> states,
			Function<StoreSettingsState, List<StoreSettingsState.Line>> lines) {
		return states.stream().filter(StoreSettingsState::isActive).flatMap(state -> lines.apply(state).stream())
				.collect(Collectors.groupingBy(StoreSettingsState.Line::getCode, Collectors.counting()));
	}

	private ResponseEntity<?> write(Runnable action) {
		if (!canWrite()) {
			return forbidden(ZZDataInitializer.STORE_SETTINGS_WRITE_PERMISSION);
		}
		try {
			action.run();
		} catch (StoreSettingRefusal refusal) {
			return refused(StoreSettingRefusal.UNKNOWN_SETTING.equals(refusal.getCode()) ? HttpStatus.NOT_FOUND
					: StoreSettingRefusal.NOT_SET.equals(refusal.getCode()) ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST,
					refusal.getMessage(), refusal.getCode(), refusal.getParams());
		}
		return list();
	}

	private boolean canRead() {
		return users.currentUserHasPermission(ZZDataInitializer.STORE_SETTINGS_READ_PERMISSION) || canWrite();
	}

	private boolean canWrite() {
		return users.currentUserHasPermission(ZZDataInitializer.STORE_SETTINGS_WRITE_PERMISSION);
	}

	private static ResponseEntity<?> forbidden(String right) {
		return refused(HttpStatus.FORBIDDEN, "The settings of the stores need the right " + right + ".", "FORBIDDEN",
				Collections.singletonMap("right", right));
	}

	static ResponseEntity<?> refused(HttpStatus status, String message, String code, Map<String, Object> params) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", message);
		body.put("code", code);
		body.put("params", params);
		return ResponseEntity.status(status).body(body);
	}
}
