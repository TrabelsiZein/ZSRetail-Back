package com.digithink.zsretail.headoffice.storeuser;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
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
import com.digithink.zsretail.core.link.dto.StoreUserListDTO;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.storeuser.StoreRights;
import com.digithink.zsretail.core.storeuser.StoreUserRefusal;
import com.digithink.zsretail.core.storeuser.StoreUserSettings;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ChangeFilter;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserList;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserReport;

/**
 * 3.13.0: the page "Utilisateurs des magasins" of a head office with user.enabled=true (else no bean, 404), the users and the roles
 * of its stores. Reading: read:admin-headoffice-store-users; every change and the validation: write:admin-headoffice-store-users,
 * which reads too. A refusal is {error, code, params} ({@link StoreUserRefusal}), 403 STORE_USER_FORBIDDEN without the right.
 */
@RestController
@RequestMapping("admin/headoffice/store-users")
@ConditionalOnInstallation(Installation.HEAD_OFFICE_USERS)
public class HoStoreUserAPI {

	public static final class ActiveForm {
		public Boolean active;
		/** With active false: at once in each store, an open session or not; absent: at the closing of their session. */
		public Boolean now;
	}

	/** The Stores page's right: it shows the state of each store. */
	static final String STORES_PERMISSION = "read:admin-headoffice-stores";

	private static final Logger log = LoggerFactory.getLogger(HoStoreUserAPI.class);

	private final HoStoreUsers storeUsers;
	private final HoStoreUserLists lists;
	private final HoStoreUserHistory history;
	private final StoreRepository stores;
	private final CurrentUserProvider users;

	public HoStoreUserAPI(HoStoreUsers storeUsers, HoStoreUserLists lists, HoStoreUserHistory history, StoreRepository stores,
			CurrentUserProvider users) {
		this.storeUsers = storeUsers;
		this.lists = lists;
		this.history = history;
		this.stores = stores;
		this.users = users;
	}

	/**
	 * [{id, login, name, roleId, roleName, roleLabel, hasBadge, active, offNow, allStores, storeIds, mustChoose, loginLocked}]: never
	 * the code of a badge, which only the detail of one user gives, to who may change them.
	 */
	@GetMapping
	public ResponseEntity<?> list() {
		return read(storeUsers::list);
	}

	/** The same for one user; with write:admin-headoffice-store-users, badgeCode too: the form shows it to be changed. */
	@GetMapping("/{id}")
	public ResponseEntity<?> get(@PathVariable long id) {
		return read(() -> storeUsers.get(id, canWrite()));
	}

	/** {validated, validatedAt, validatedBy}. */
	@GetMapping("/state")
	public ResponseEntity<?> state() {
		return read(this::validation);
	}

	/** Who changed what and when, the last change first; the address's from, to, action, by, text and kind filter it (ChangeFilter;
	 * HoStoreUserHistory#page). */
	@GetMapping("/history")
	public ResponseEntity<?> history(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size, ChangeFilter filter) {
		return read(() -> history.page(filter, page, size));
	}

	/** The same without a filter. */
	public ResponseEntity<?> history(int page, int size) {
		return history(page, size, new ChangeFilter());
	}

	/** Every store by code ({@link StoreUsersState}). No question to the stores: what their heartbeats told. */
	@GetMapping("/stores")
	public ResponseEntity<?> stores() {
		return answer(users.currentUserHasPermission(STORES_PERMISSION) || canRead(), StoreUserSettings.READ, this::states);
	}

	/** {login, name, roleId, badgeCode, allStores, storeIds, password, mustChoose}; the stores absent: every store. Answers the user. */
	@PostMapping
	public ResponseEntity<?> create(@RequestBody(required = false) HoStoreUsers.Form form) {
		return write(() -> storeUsers.create(form, users.getCurrentUserName()));
	}

	/** The same without the password; the stores or the badge absent: unchanged. Answers the user. */
	@PutMapping("/{id}")
	public ResponseEntity<?> update(@PathVariable long id, @RequestBody(required = false) HoStoreUsers.Form form) {
		return write(() -> storeUsers.update(id, form, users.getCurrentUserName()));
	}

	/** {active, now}; now with active false: switched off at once, whatever their open session. Answers the user. */
	@PutMapping("/{id}/active")
	public ResponseEntity<?> active(@PathVariable long id, @RequestBody(required = false) ActiveForm form) {
		return write(() -> storeUsers.setActive(id, form == null || !Boolean.FALSE.equals(form.active),
				form != null && Boolean.TRUE.equals(form.now), users.getCurrentUserName()));
	}

	/** {password, mustChoose}: another first password, in every store of theirs. Answers the user. */
	@PostMapping("/{id}/password")
	public ResponseEntity<?> password(@PathVariable long id, @RequestBody(required = false) HoStoreUsers.Form form) {
		return write(() -> storeUsers.newPassword(id, form, users.getCurrentUserName()));
	}

	/** Before the validation only: 409 STORE_USER_DELETE_LOCKED. */
	@DeleteMapping("/{id}")
	public ResponseEntity<?> delete(@PathVariable long id) {
		return write(() -> {
			storeUsers.delete(id, users.getCurrentUserName());
			return Collections.singletonMap("deleted", id);
		});
	}

	/** The list is ready: the stores that ask for it receive it. 409 STORE_USER_LIST_EMPTY without an active user. Answers /state. */
	@PostMapping("/validate")
	public ResponseEntity<?> validate() {
		return write(() -> {
			lists.validate(users.getCurrentUserName());
			return validation();
		});
	}

	// ─── The roles ───────────────────────────────────────────────────

	/** [{id, name, label, posRole, rights, users, kept}]. */
	@GetMapping("/roles")
	public ResponseEntity<?> roles() {
		return read(storeUsers::roles);
	}

	/** Every right a store of this version has: what the page may tick. */
	@GetMapping("/rights")
	public ResponseEntity<?> rights() {
		return read(StoreRights::all);
	}

	/** {name, label, posRole, rights}. Answers the role. */
	@PostMapping("/roles")
	public ResponseEntity<?> createRole(@RequestBody(required = false) HoStoreUsers.RoleForm form) {
		return write(() -> storeUsers.createRole(form, users.getCurrentUserName()));
	}

	/**
	 * {label, posRole, rights, confirmed}: its technical name never changes. Answers the role. 400 STORE_ROLE_EMPTY without a right;
	 * 409 STORE_ROLE_LOSES_RIGHTS {rights, users, stores, till} once the list is validated, until confirmed: true.
	 */
	@PutMapping("/roles/{id}")
	public ResponseEntity<?> updateRole(@PathVariable long id, @RequestBody(required = false) HoStoreUsers.RoleForm form) {
		return write(() -> storeUsers.updateRole(id, form, users.getCurrentUserName()));
	}

	/** 409 STORE_ROLE_USED, STORE_ROLE_KEPT (Responsable and Caissier). */
	@DeleteMapping("/roles/{id}")
	public ResponseEntity<?> deleteRole(@PathVariable long id) {
		return write(() -> {
			storeUsers.deleteRole(id, users.getCurrentUserName());
			return Collections.singletonMap("deleted", id);
		});
	}

	private Map<String, Object> validation() {
		Optional<HoUserList> row = lists.validated();
		Map<String, Object> state = new LinkedHashMap<>();
		state.put("validated", row.isPresent());
		state.put("validatedAt", row.map(HoUserList::getValidatedAt).orElse(null));
		state.put("validatedBy", row.map(HoUserList::getValidatedBy).orElse(null));
		return state;
	}

	private List<StoreUsersState> states() {
		List<Store> all = stores.findAll();
		all.sort(Comparator.comparing(Store::getCode));
		boolean validated = lists.validated().isPresent();
		Map<Long, StoreUserListDTO> contents = lists.contents(all.stream().map(Store::getId).collect(Collectors.toList()));
		Map<Long, HoUserReport> told = lists.reports();
		return all.stream().map(store -> new StoreUsersState(store, validated, contents.get(store.getId()), told.get(store.getId())))
				.collect(Collectors.toList());
	}

	private boolean canRead() {
		return users.currentUserHasPermission(StoreUserSettings.READ) || canWrite();
	}

	private boolean canWrite() {
		return users.currentUserHasPermission(StoreUserSettings.WRITE);
	}

	private ResponseEntity<?> read(Supplier<Object> call) {
		return answer(canRead(), StoreUserSettings.READ, call);
	}

	private ResponseEntity<?> write(Supplier<Object> call) {
		return answer(canWrite(), StoreUserSettings.WRITE, call);
	}

	private static ResponseEntity<?> answer(boolean allowed, String permission, Supplier<Object> call) {
		try {
			if (!allowed) {
				throw StoreUserRefusal.forbidden(permission);
			}
			return ResponseEntity.ok(call.get());
		} catch (StoreUserRefusal refused) {
			return ResponseEntity.status(refused.getStatus()).body(refused.body());
		} catch (RuntimeException e) {
			// neither its message nor its stack trace: a database's may quote a row, with the hash of a password or a badge
			StackTraceElement[] trace = e.getStackTrace();
			log.error("The users of the stores: {} at {}", e.getClass().getSimpleName(), trace.length == 0 ? "?" : trace[0]);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Collections.singletonMap("error", "Internal error"));
		}
	}
}
