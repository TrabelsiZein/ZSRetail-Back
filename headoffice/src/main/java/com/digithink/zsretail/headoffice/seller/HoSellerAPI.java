package com.digithink.zsretail.headoffice.seller;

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
import com.digithink.zsretail.core.link.dto.SellerListDTO;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.seller.SellerRefusal;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.seller.model.HoSellerList;
import com.digithink.zsretail.headoffice.seller.model.HoSellerReport;
import com.digithink.zsretail.headoffice.service.ChangeFilter;

/**
 * 3.12.0 (ZEN): the page "Vendeurs" of a head office with seller.enabled=true (else no bean, 404). Reading:
 * read:admin-headoffice-sellers; every change and the validation: write:admin-headoffice-sellers, which reads too. A refusal is
 * {error, code, params} ({@link SellerRefusal}), 403 SELLER_FORBIDDEN without the right.
 */
@RestController
@RequestMapping("admin/headoffice/sellers")
@ConditionalOnInstallation(Installation.HEAD_OFFICE_SELLERS)
public class HoSellerAPI {

	public static final class ActiveForm {
		public Boolean active;
	}

	/** The Stores page's right: it shows the state of each store. */
	static final String STORES_PERMISSION = "read:admin-headoffice-stores";

	private static final Logger log = LoggerFactory.getLogger(HoSellerAPI.class);

	private final HoSellers sellers;
	private final HoSellerLists lists;
	private final HoSellerHistory history;
	private final StoreRepository stores;
	private final CurrentUserProvider users;

	public HoSellerAPI(HoSellers sellers, HoSellerLists lists, HoSellerHistory history, StoreRepository stores,
			CurrentUserProvider users) {
		this.sellers = sellers;
		this.lists = lists;
		this.history = history;
		this.stores = stores;
		this.users = users;
	}

	/** [{id, code, name, cardNumber, active, allStores, storeIds, codeLocked}]: active first, then by name. */
	@GetMapping
	public ResponseEntity<?> list() {
		return read(sellers::list);
	}

	@GetMapping("/{id}")
	public ResponseEntity<?> get(@PathVariable long id) {
		return read(() -> sellers.get(id));
	}

	/** {validated, validatedAt, validatedBy}. */
	@GetMapping("/state")
	public ResponseEntity<?> state() {
		return read(this::validation);
	}

	/** Who changed what and when, the last change first; the address's from, to, action, by, text filter it (ChangeFilter;
	 * HoSellerHistory#page). */
	@GetMapping("/history")
	public ResponseEntity<?> history(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size, ChangeFilter filter) {
		return read(() -> history.page(filter, page, size));
	}

	/** The same without a filter. */
	public ResponseEntity<?> history(int page, int size) {
		return history(page, size, new ChangeFilter());
	}

	/** Every store by code ({@link StoreSellersState}). No question to the stores: what their heartbeats told. */
	@GetMapping("/stores")
	public ResponseEntity<?> stores() {
		return answer(users.currentUserHasPermission(STORES_PERMISSION) || canRead(), SellerSettings.HEAD_OFFICE_READ, this::states);
	}

	/** {code, name, allStores, storeIds}; the stores absent: every store. Answers the seller. */
	@PostMapping
	public ResponseEntity<?> create(@RequestBody(required = false) HoSellers.Form form) {
		return write(() -> sellers.create(form, users.getCurrentUserName()));
	}

	/** {code, name, allStores, storeIds}; the stores absent: unchanged. Answers the seller. */
	@PutMapping("/{id}")
	public ResponseEntity<?> update(@PathVariable long id, @RequestBody(required = false) HoSellers.Form form) {
		return write(() -> sellers.update(id, form, users.getCurrentUserName()));
	}

	/** {active}. Answers the seller. */
	@PutMapping("/{id}/active")
	public ResponseEntity<?> active(@PathVariable long id, @RequestBody(required = false) ActiveForm form) {
		return write(() -> sellers.setActive(id, form == null || !Boolean.FALSE.equals(form.active), users.getCurrentUserName()));
	}

	/** Another card number. Answers the seller. */
	@PostMapping("/{id}/new-card")
	public ResponseEntity<?> newCard(@PathVariable long id) {
		return write(() -> sellers.newCard(id, users.getCurrentUserName()));
	}

	/** Before the validation only: 409 SELLER_DELETE_LOCKED. */
	@DeleteMapping("/{id}")
	public ResponseEntity<?> delete(@PathVariable long id) {
		return write(() -> {
			sellers.delete(id, users.getCurrentUserName());
			return Collections.singletonMap("deleted", id);
		});
	}

	/** The list is ready: the stores that ask for it receive it. 409 SELLER_LIST_EMPTY without an active seller. Answers /state. */
	@PostMapping("/validate")
	public ResponseEntity<?> validate() {
		return write(() -> {
			lists.validate(users.getCurrentUserName());
			return validation();
		});
	}

	private Map<String, Object> validation() {
		Optional<HoSellerList> row = lists.validated();
		Map<String, Object> state = new LinkedHashMap<>();
		state.put("validated", row.isPresent());
		state.put("validatedAt", row.map(HoSellerList::getValidatedAt).orElse(null));
		state.put("validatedBy", row.map(HoSellerList::getValidatedBy).orElse(null));
		return state;
	}

	private List<StoreSellersState> states() {
		List<Store> all = stores.findAll();
		all.sort(Comparator.comparing(Store::getCode));
		boolean validated = lists.validated().isPresent();
		Map<Long, SellerListDTO> contents = lists.contents(all.stream().map(Store::getId).collect(Collectors.toList()));
		Map<Long, HoSellerReport> told = lists.reports();
		return all.stream().map(store -> new StoreSellersState(store, validated, contents.get(store.getId()), told.get(store.getId())))
				.collect(Collectors.toList());
	}

	private boolean canRead() {
		return users.currentUserHasPermission(SellerSettings.HEAD_OFFICE_READ) || canWrite();
	}

	private boolean canWrite() {
		return users.currentUserHasPermission(SellerSettings.HEAD_OFFICE_WRITE);
	}

	private ResponseEntity<?> read(Supplier<Object> call) {
		return answer(canRead(), SellerSettings.HEAD_OFFICE_READ, call);
	}

	private ResponseEntity<?> write(Supplier<Object> call) {
		return answer(canWrite(), SellerSettings.HEAD_OFFICE_WRITE, call);
	}

	private static ResponseEntity<?> answer(boolean allowed, String permission, Supplier<Object> call) {
		try {
			if (!allowed) {
				throw SellerRefusal.forbidden(permission);
			}
			return ResponseEntity.ok(call.get());
		} catch (SellerRefusal refused) {
			return ResponseEntity.status(refused.getStatus()).body(refused.body());
		} catch (RuntimeException e) {
			log.error("The sellers of the stores: {}", e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Collections.singletonMap("error", e.getMessage()));
		}
	}
}
