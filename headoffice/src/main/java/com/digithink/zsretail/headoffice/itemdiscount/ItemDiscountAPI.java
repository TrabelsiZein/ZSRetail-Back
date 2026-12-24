package com.digithink.zsretail.headoffice.itemdiscount;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import javax.servlet.http.HttpServletResponse;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.service.ConventionCardExcel;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.core.utils.ExportLabels;
import com.digithink.zsretail.core.utils.ExportLabels.Lang;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountChanges.User;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountChanges.Written;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountLineDTO.Status;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Options;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0 (ZEN): the discounts per item at the head office (docs/modules/pricing.md, "The import of the discounts per item",
 * with an example of each answer). The import, the change and the removal ask for the right
 * {@value ZZDataInitializer#ITEM_DISCOUNTS_PERMISSION}, the history for the Items page's (403 ITEM_DISCOUNT_FORBIDDEN). A
 * refusal: {error, code, params}. The dates: yyyy-MM-dd.
 * <p>
 * Only with itemdiscount.enabled=true: else no bean, 404 on every call.
 */
@RestController
@ConditionalOnInstallation(Installation.ITEM_DISCOUNT)
@RequestMapping("admin/headoffice/item-discounts")
@RequiredArgsConstructor
@Log4j2
public class ItemDiscountAPI {

	private static final String READ_PERMISSION = "read:admin-headoffice-items";
	/** The Stores page's. */
	private static final String STORES_PERMISSION = "read:admin-headoffice-stores";
	/** The lines of each status in a preview's answer; all of them are in its Excel file. */
	static final int LINES_PER_STATUS = 200;

	private final ItemDiscountChanges changes;
	private final CurrentUserProvider users;
	private final StoreRepository stores;

	private interface Answer {
		Object get() throws IOException;
	}

	private ResponseEntity<Object> answer(String permission, Answer answer) throws IOException {
		try {
			if (!users.currentUserHasPermission(permission)) {
				throw new ConventionException(403, "ITEM_DISCOUNT_FORBIDDEN", "Your role does not have the right " + permission
						+ ".", "permission", permission);
			}
			return ResponseEntity.ok(answer.get());
		} catch (ConventionException e) {
			log.warn("ItemDiscountAPI::refused: {} {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		}
	}

	private ResponseEntity<Object> writing(Answer answer) throws IOException {
		return answer(ZZDataInitializer.ITEM_DISCOUNTS_PERMISSION, answer);
	}

	private User user() {
		UserAccount user = users.getCurrentUser();
		return new User(user.getUsername(), user.getFullName());
	}

	// ─── The stores ──────────────────────────────────────────────────

	/** The first version of a store that receives the discounts per item. */
	private static final int[] FROM_VERSION = { 3, 12, 0 };

	/**
	 * GET /stores-without: the active stores that will not receive the discounts, by code: {id, code, name, appVersion, reason}.
	 * The reason: VERSION_UNKNOWN (no heartbeat yet), VERSION_TOO_OLD, or PROMOTIONS_NOT_HEAD_OFFICE (it owns its promotions).
	 */
	@GetMapping("/stores-without")
	public ResponseEntity<Object> storesWithout() throws IOException {
		return writing(() -> stores.findAll().stream().filter(store -> !Boolean.FALSE.equals(store.getActive()))
				.filter(store -> reason(store) != null).sorted(Comparator.comparing(Store::getCode)).map(store -> {
					Map<String, Object> line = new LinkedHashMap<>();
					line.put("id", store.getId());
					line.put("code", store.getCode());
					line.put("name", store.getName());
					line.put("appVersion", store.getAppVersion());
					line.put("reason", reason(store));
					return line;
				}).collect(Collectors.toList()));
	}

	/**
	 * GET /stores, for the Stores page: [{storeId, code, state, receivedAt}], every store, by code; [] while there never was a
	 * discount. No question to the stores: what their heartbeats told.
	 */
	@GetMapping("/stores")
	public ResponseEntity<Object> stores() throws IOException {
		return answer(STORES_PERMISSION, () -> {
			Long last = changes.lastChange();
			return last == null ? Collections.emptyList()
					: stores.findAll().stream().sorted(Comparator.comparing(Store::getCode))
							.map(store -> new StoreItemDiscountsState(store, last)).collect(Collectors.toList());
		});
	}

	/** Why a store does not receive them; null: it does. */
	static String reason(Store store) {
		if (store.getAppVersion() == null || store.getAppVersion().trim().isEmpty()) {
			return "VERSION_UNKNOWN";
		}
		if (!Store.versionAtLeast(store.getAppVersion(), FROM_VERSION)) {
			return "VERSION_TOO_OLD";
		}
		return DataOwner.HEAD_OFFICE.name().equals(store.getOwnerPromotions()) ? null : "PROMOTIONS_NOT_HEAD_OFFICE";
	}

	// ─── The import ──────────────────────────────────────────────────

	/** GET /template?lang=fr|en: the empty file, with its help sheet. */
	@GetMapping("/template")
	public ResponseEntity<byte[]> template(@RequestParam(required = false) String lang) {
		boolean english = "en".equalsIgnoreCase(lang);
		return ResponseEntity.ok().contentType(MediaType.parseMediaType(ConventionCardExcel.CONTENT_TYPE))
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\""
						+ (english ? "item-discounts-template.xlsx" : "modele-remises-articles.xlsx") + "\"")
				.body(ItemDiscountFile.template(english));
	}

	/**
	 * POST /preview, multipart: file, startDate (today), endDate (permanent), mode ADD (default) or REPLACE. Writes nothing.
	 * The counts, the fingerprint the confirmation asks for, and at most {@value #LINES_PER_STATUS} lines of each status.
	 */
	@PostMapping("/preview")
	public ResponseEntity<Object> preview(@RequestParam("file") MultipartFile file,
			@RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) String mode) throws IOException {
		return writing(() -> {
			Options options = ItemDiscountChanges.options(startDate, endDate, mode);
			return preview(changes.preview(file.getBytes(), options), options, file.getOriginalFilename());
		});
	}

	/** POST /preview/export, the same request and lang=fr|en|ar: the complete result as an Excel file. */
	@PostMapping("/preview/export")
	public ResponseEntity<Object> export(@RequestParam("file") MultipartFile file,
			@RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) String mode, @RequestParam(required = false) String lang,
			HttpServletResponse response) throws IOException {
		ResponseEntity<Object> refused = writing(() -> {
			Options options = ItemDiscountChanges.options(startDate, endDate, mode);
			ItemDiscountPlan plan = changes.preview(file.getBytes(), options);
			Lang language = ExportLabels.lang(lang);
			response.setContentType(ConventionCardExcel.CONTENT_TYPE);
			response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\""
					+ ExportLabels.get(language, "itemDiscount.fileName") + "-" + options.start + ".xlsx\"");
			ItemDiscountResultExcel.write(plan, options, file.getOriginalFilename(), language, response.getOutputStream());
			return "";
		});
		return refused.getStatusCode().isError() ? refused : null;
	}

	/**
	 * POST /import, the preview's request with its startDate and its fingerprint: writes what it showed. acceptUnknown=true:
	 * a REPLACE goes on although lines have a number no item has.
	 */
	@PostMapping("/import")
	public ResponseEntity<Object> confirm(@RequestParam("file") MultipartFile file,
			@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate startDate,
			@RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate endDate,
			@RequestParam(required = false) String mode, @RequestParam String fingerprint,
			@RequestParam(defaultValue = "false") boolean acceptUnknown) throws IOException {
		return writing(() -> {
			Written written = changes.confirm(file.getBytes(), file.getOriginalFilename(),
					ItemDiscountChanges.options(startDate, endDate, mode), fingerprint, acceptUnknown, user());
			Map<String, Object> body = written(written);
			body.put("counts", counts(written.plan));
			body.put("stoppedNotInFile", written.plan.notInFile());
			return body;
		});
	}

	private static Map<String, Object> preview(ItemDiscountPlan plan, Options options, String fileName) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("fileName", fileName);
		body.put("startDate", options.start);
		body.put("endDate", options.end);
		body.put("mode", options.replace ? "REPLACE" : "ADD");
		body.put("fingerprint", plan.fingerprint());
		body.put("lines", plan.fileLines());
		body.put("counts", counts(plan));
		body.put("stoppedNotInFile", plan.notInFile());
		body.put("codesChanged", plan.changes().size());
		body.put("plannedDeleted", plan.plannedDeleted());
		body.put("warned", plan.warned());
		body.put("unknown", plan.unknown());
		body.put("linesPerStatus", LINES_PER_STATUS);
		Map<String, Object> content = new LinkedHashMap<>();
		for (Status status : Status.values()) {
			content.put(status.name(), first(plan, l -> l.getStatus() == status && (l.getRow() != null)));
		}
		content.put("NOT_IN_FILE", first(plan, l -> l.getRow() == null));
		content.put("WARNED", first(plan, l -> !l.getWarnings().isEmpty()));
		body.put("content", content);
		return body;
	}

	private static List<ItemDiscountLineDTO> first(ItemDiscountPlan plan, Predicate<ItemDiscountLineDTO> which) {
		return plan.lines().stream().filter(which).limit(LINES_PER_STATUS).collect(Collectors.toCollection(ArrayList::new));
	}

	private static Map<String, Object> counts(ItemDiscountPlan plan) {
		Map<String, Object> counts = new LinkedHashMap<>();
		for (Status status : Status.values()) {
			counts.put(status.name(), plan.count(status));
		}
		return counts;
	}

	private static Map<String, Object> written(Written written) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("changeId", written.changeId);
		body.put("codesChanged", written.plan.changes().size());
		return body;
	}

	// ─── One item ────────────────────────────────────────────────────

	@Data
	public static class OneItem {
		/** An ERP item number (all its variants) or an item code. */
		private String code;
		/** One of the two: a percentage (0.5 is 0.5 %; 0 removes), or a new price with VAT. */
		private BigDecimal percentage;
		private BigDecimal newPrice;
		/** Empty: today. */
		private LocalDate startDate;
		/** Empty: permanent. */
		private LocalDate endDate;
		/** True: only what it would do. */
		private boolean dryRun;
	}

	/** POST /item: the discount of one ERP item number or one item code, by the rules of an import of one line. */
	@PostMapping("/item")
	public ResponseEntity<Object> set(@RequestBody OneItem item) throws IOException {
		return writing(() -> one(item.getCode(), item.getPercentage(), item.getNewPrice(), item.getStartDate(), item.getEndDate(),
				item.isDryRun()));
	}

	/** DELETE /item?code=&startDate=&dryRun=: its discount stops from the start date (today). */
	@DeleteMapping("/item")
	public ResponseEntity<Object> remove(@RequestParam String code,
			@RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate startDate,
			@RequestParam(defaultValue = "false") boolean dryRun) throws IOException {
		return writing(() -> one(code, BigDecimal.ZERO, null, startDate, null, dryRun));
	}

	private Object one(String code, BigDecimal percentage, BigDecimal newPrice, LocalDate start, LocalDate end, boolean dryRun) {
		Options options = ItemDiscountChanges.options(start, end, null);
		Written written = changes.set(code, percentage, newPrice, options, dryRun, user());
		Map<String, Object> body = written(written);
		body.put("startDate", options.start);
		body.put("endDate", options.end);
		body.put("line", written.plan.lines().get(0));
		return body;
	}

	// ─── The cancellation ────────────────────────────────────────────

	/**
	 * DELETE /item/planned?code=&startDate=&dryRun=: the discount planned from this day as if it had never been; the state before
	 * comes back. An ERP item number: with its variants.
	 */
	@DeleteMapping("/item/planned")
	public ResponseEntity<Object> cancelPlanned(@RequestParam String code,
			@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate startDate, @RequestParam(defaultValue = "false") boolean dryRun)
			throws IOException {
		return writing(() -> changes.cancelPlanned(code, startDate, dryRun, user()));
	}

	/** POST /changes/{id}/cancel?dryRun=: every code of the change gets back what it had just before, or none does. */
	@PostMapping("/changes/{id}/cancel")
	public ResponseEntity<Object> cancel(@PathVariable long id, @RequestParam(defaultValue = "false") boolean dryRun)
			throws IOException {
		return writing(() -> changes.cancel(id, dryRun, user()));
	}

	// ─── The history ─────────────────────────────────────────────────

	/** GET /changes?page=&size=: the changes, the last first. */
	@GetMapping("/changes")
	public ResponseEntity<Object> changes(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size)
			throws IOException {
		return answer(READ_PERMISSION, () -> changes.changes(page, size));
	}

	/** GET /changes/{id}/lines?page=&size=: the codes a change changed, before and after. */
	@GetMapping("/changes/{id}/lines")
	public ResponseEntity<Object> changeLines(@PathVariable long id, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "50") int size) throws IOException {
		return answer(READ_PERMISSION, () -> changes.changeLines(id, page, size));
	}

	/** GET /changes/item?code=&page=&size=: the history of an ERP item number and its variants, or of one item. */
	@GetMapping("/changes/item")
	public ResponseEntity<Object> changesOf(@RequestParam String code, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "50") int size) throws IOException {
		return answer(READ_PERMISSION, () -> changes.changesOf(code, page, size));
	}
}
