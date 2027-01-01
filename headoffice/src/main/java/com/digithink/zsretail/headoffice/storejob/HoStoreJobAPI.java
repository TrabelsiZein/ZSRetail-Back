package com.digithink.zsretail.headoffice.storejob;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.core.storejob.StoreJobRefusal;
import com.digithink.zsretail.headoffice.service.ChangeFilter;
import com.digithink.zsretail.headoffice.storejob.HoStoreJobActions.Form;
import com.digithink.zsretail.headoffice.storejob.HoStoreJobActions.Outcome;

/**
 * 3.14.0: the ERP jobs of the stores (docs/modules/store-jobs.md); without storejobs.enabled=true: no bean, 404. Reading:
 * read:admin-headoffice-store-jobs (or the write right); every change: write:admin-headoffice-store-jobs. A change says
 * {storeId} or {allStores: true} and answers {sent, skipped, stores}: what each store was sent, the active stores left out and why, and
 * the list as it is now. A refusal: {error, code, params} ({@link HoStoreJobRefusal}, StoreJobRefusal WRONG_SCHEDULE), 403 FORBIDDEN.
 */
@RestController
@RequestMapping("admin/headoffice/store-jobs")
@ConditionalOnInstallation(Installation.STORE_JOBS)
public class HoStoreJobAPI {

	private final HoStoreJobs jobs;
	private final HoStoreJobActions actions;
	private final HoStoreJobHistory history;
	private final CurrentUserProvider users;

	public HoStoreJobAPI(HoStoreJobs jobs, HoStoreJobActions actions, HoStoreJobHistory history, CurrentUserProvider users) {
		this.jobs = jobs;
		this.actions = actions;
		this.history = history;
		this.users = users;
	}

	/** Every store by code ({@link StoreJobsState}). */
	@GetMapping
	public ResponseEntity<?> list() {
		return canRead() ? ResponseEntity.ok(jobs.states()) : forbidden(ZZDataInitializer.STORE_JOBS_READ_PERMISSION);
	}

	/** Who did what, when and for which stores, the last action first (HoStoreJobHistory#page): from, to, action, by, job, store. */
	@GetMapping("/history")
	public ResponseEntity<?> history(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size,
			@RequestParam(required = false) String job, @RequestParam(required = false) String store, ChangeFilter filter) {
		return canRead() ? ResponseEntity.ok(history.page(filter, job, store, page, size))
				: forbidden(ZZDataInitializer.STORE_JOBS_READ_PERMISSION);
	}

	/**
	 * {enabled, storeId | allStores, confirmed}. An export turned on without {confirmed: true}: 409 CONFIRM_EXPORT. Every write:
	 * {preview: true} sends nothing and answers what it would send; {shownStoreIds}: refused when the stores are others by now.
	 */
	@PutMapping("/{job}/enabled")
	public ResponseEntity<?> enabled(@PathVariable String job, @RequestBody Form form) {
		return write(() -> actions.enable(job, form, users.getCurrentUserName()));
	}

	/** {schedule, storeId | allStores, gapMinutes}. */
	@PutMapping("/{job}/schedule")
	public ResponseEntity<?> schedule(@PathVariable String job, @RequestBody Form form) {
		return write(() -> actions.schedule(job, form, users.getCurrentUserName()));
	}

	/** {storeId, confirmed}: one run now, in one store; an export without {confirmed: true}: 409 CONFIRM_EXPORT, as above. */
	@PostMapping("/{job}/run")
	public ResponseEntity<?> run(@PathVariable String job, @RequestBody Form form) {
		return write(() -> actions.run(job, form, users.getCurrentUserName()));
	}

	/** {storeId | allStores, confirmed}: the last on or off sent, once more; confirmed as above when it turns an export on. */
	@PostMapping("/{job}/enabled/send-again")
	public ResponseEntity<?> enabledAgain(@PathVariable String job, @RequestBody Form form) {
		return write(() -> actions.sendAgain(job, false, form, users.getCurrentUserName()));
	}

	/** {storeId | allStores}: the last schedule sent to each store, once more. */
	@PostMapping("/{job}/schedule/send-again")
	public ResponseEntity<?> scheduleAgain(@PathVariable String job, @RequestBody Form form) {
		return write(() -> actions.sendAgain(job, true, form, users.getCurrentUserName()));
	}

	/** {fromStoreId, storeId}: the jobs of the first store, but its exports, to the second. */
	@PostMapping("/copy")
	public ResponseEntity<?> copy(@RequestBody Form form) {
		return write(() -> actions.copy(form, users.getCurrentUserName()));
	}

	private ResponseEntity<?> write(Supplier<Outcome> action) {
		if (!canWrite()) {
			return forbidden(ZZDataInitializer.STORE_JOBS_WRITE_PERMISSION);
		}
		try {
			Outcome outcome = action.get();
			Map<String, Object> answer = new LinkedHashMap<>();
			answer.put("sent", outcome.getSent());
			answer.put("skipped", outcome.getSkipped());
			answer.put("stores", jobs.states());
			return ResponseEntity.ok(answer);
		} catch (HoStoreJobRefusal refusal) {
			return refused(refusal.getStatus(), refusal.getMessage(), refusal.getCode(), refusal.getParams());
		} catch (StoreJobRefusal refusal) {
			return refused(HttpStatus.BAD_REQUEST, refusal.getMessage(), refusal.getCode(), refusal.getParams());
		}
	}

	private boolean canRead() {
		return users.currentUserHasPermission(ZZDataInitializer.STORE_JOBS_READ_PERMISSION) || canWrite();
	}

	private boolean canWrite() {
		return users.currentUserHasPermission(ZZDataInitializer.STORE_JOBS_WRITE_PERMISSION);
	}

	private static ResponseEntity<?> forbidden(String right) {
		return refused(HttpStatus.FORBIDDEN, "The ERP jobs of the stores need the right " + right + ".", "FORBIDDEN",
				Collections.singletonMap("right", right));
	}

	private static ResponseEntity<?> refused(HttpStatus status, String message, String code, Map<String, Object> params) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", message);
		body.put("code", code);
		body.put("params", params);
		return ResponseEntity.status(status).body(body);
	}
}
