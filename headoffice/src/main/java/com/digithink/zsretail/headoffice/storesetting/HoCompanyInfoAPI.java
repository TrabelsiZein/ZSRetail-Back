package com.digithink.zsretail.headoffice.storesetting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

import com.digithink.zsretail.core.companyinfo.CompanyField;
import com.digithink.zsretail.core.companyinfo.CompanyFieldRefusal;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.storesetting.model.HoCompanyInfoReport;
import com.digithink.zsretail.headoffice.storesetting.repository.HoCompanyInfoRepository;

import lombok.Data;

/**
 * 3.13.0: the company information a head office sends to its stores (docs/modules/store-company-info.md). Reading:
 * read:admin-headoffice-store-company-info (or the write right); changing, sending again:
 * write:admin-headoffice-store-company-info. Every refusal: {error, code, params}, 403 FORBIDDEN, 404 UNKNOWN_FIELD, 409 NOT_SET,
 * 400 for a value (REQUIRED, TOO_LONG, NOT_AN_IMAGE, CHARACTERS_NOT_KEPT).
 */
@RestController
@RequestMapping("admin/headoffice/store-company-info")
@ConditionalOnInstallation(Installation.COMPANY_INFO)
public class HoCompanyInfoAPI {

	/** PUT's body: the fields changed, by code. */
	@Data
	public static class Values {
		private Map<String, String> values;
	}

	/** The first version of a store that receives it. */
	private static final int[] FROM_VERSION = { 3, 13, 0 };

	private final HoCompanyInfos infos;
	private final StoreRepository stores;
	private final CurrentUserProvider users;

	public HoCompanyInfoAPI(HoCompanyInfos infos, StoreRepository stores, CurrentUserProvider users) {
		this.infos = infos;
		this.stores = stores;
		this.users = users;
	}

	/**
	 * Every field that can be sent, in the order of the page: [{code, maxLength, required, set, value, changedAt, changedBy,
	 * stores: {different, refused, waiting}}]. {@code set} false: never set here (value null), nothing of it is sent. The logo's
	 * value is its mark ("": no logo): the image by GET /logo, once per mark.
	 */
	@GetMapping
	public ResponseEntity<?> list() {
		if (!canRead()) {
			return forbidden(ZZDataInitializer.STORE_COMPANY_READ_PERMISSION);
		}
		Map<String, HoCompanyInfoRepository.Row> set = infos.all();
		List<StoreSettingsState> states = states(set);
		Map<String, Long> different = HoStoreSettingAPI.count(states, StoreSettingsState::getDifferent);
		Map<String, Long> refused = HoStoreSettingAPI.count(states, StoreSettingsState::getRefused);
		Map<String, Long> waiting = HoStoreSettingAPI.count(states, StoreSettingsState::getWaiting);
		List<Map<String, Object>> rows = new ArrayList<>();
		for (CompanyField field : CompanyField.sentFields()) {
			HoCompanyInfoRepository.Row row = set.get(field.getCode());
			Map<String, Object> line = new LinkedHashMap<>();
			line.put("code", field.getCode());
			line.put("maxLength", field.getMaxLength());
			line.put("required", field.isRequired());
			line.put("set", row != null);
			line.put("value", row == null ? null : row.getValue());
			line.put("changedAt", row == null ? null : row.getChangedAt());
			line.put("changedBy", row == null ? null : row.getChangedBy());
			Map<String, Object> counts = new LinkedHashMap<>();
			counts.put("different", different.getOrDefault(field.getCode(), 0L));
			counts.put("refused", refused.getOrDefault(field.getCode(), 0L));
			counts.put("waiting", waiting.getOrDefault(field.getCode(), 0L));
			line.put("stores", counts);
			rows.add(line);
		}
		return ResponseEntity.ok(rows);
	}

	/** {value}: the image of the logo set here (a data URL), "" without one. */
	@GetMapping("/logo")
	public ResponseEntity<?> logo() {
		return canRead() ? ResponseEntity.ok(Collections.singletonMap("value", infos.logo()))
				: forbidden(ZZDataInitializer.STORE_COMPANY_READ_PERMISSION);
	}

	/** {values: {code: value}}: the new values, sent together to every store, or none when one is refused; answers the list. */
	@PutMapping
	public ResponseEntity<?> change(@RequestBody Values body) {
		return write(() -> infos.change(body.getValues() == null ? Collections.emptyMap() : body.getValues(),
				users.getCurrentUserName()));
	}

	/** The value once more to every store, over what a store changed since; answers the list. */
	@PostMapping("/{code}/send-again")
	public ResponseEntity<?> sendAgain(@PathVariable String code) {
		return write(() -> infos.sendAgain(code, users.getCurrentUserName()));
	}

	/** Every store ({@link StoreSettingsState}), by code; a logo by its mark. No question to the stores. */
	@GetMapping("/stores")
	public ResponseEntity<?> stores() {
		return canRead() ? ResponseEntity.ok(states(infos.all())) : forbidden(ZZDataInitializer.STORE_COMPANY_READ_PERMISSION);
	}

	private List<StoreSettingsState> states(Map<String, HoCompanyInfoRepository.Row> set) {
		List<HoCompanyInfoRepository.Row> ordered = CompanyField.sentFields().stream().map(field -> set.get(field.getCode()))
				.filter(java.util.Objects::nonNull).collect(Collectors.toList());
		Map<Long, HoCompanyInfoReport> told = infos.reports();
		return stores.findAll().stream().sorted(Comparator.comparing(Store::getCode)).map(store -> {
			HoCompanyInfoReport row = told.get(store.getId());
			return new StoreSettingsState(store, ordered, row == null ? null : row.getReport(),
					row == null ? null : row.getReportedAt(), FROM_VERSION, (code, here, there) -> here.equals(there));
		}).collect(Collectors.toList());
	}

	private ResponseEntity<?> write(Runnable action) {
		if (!canWrite()) {
			return forbidden(ZZDataInitializer.STORE_COMPANY_WRITE_PERMISSION);
		}
		try {
			action.run();
		} catch (CompanyFieldRefusal refusal) {
			return HoStoreSettingAPI.refused(CompanyFieldRefusal.UNKNOWN_FIELD.equals(refusal.getCode()) ? HttpStatus.NOT_FOUND
					: CompanyFieldRefusal.NOT_SET.equals(refusal.getCode()) ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST,
					refusal.getMessage(), refusal.getCode(), refusal.getParams());
		}
		return list();
	}

	private boolean canRead() {
		return users.currentUserHasPermission(ZZDataInitializer.STORE_COMPANY_READ_PERMISSION) || canWrite();
	}

	private boolean canWrite() {
		return users.currentUserHasPermission(ZZDataInitializer.STORE_COMPANY_WRITE_PERMISSION);
	}

	private static ResponseEntity<?> forbidden(String right) {
		return HoStoreSettingAPI.refused(HttpStatus.FORBIDDEN, "The company information of the stores needs the right " + right + ".",
				"FORBIDDEN", Collections.singletonMap("right", right));
	}
}
