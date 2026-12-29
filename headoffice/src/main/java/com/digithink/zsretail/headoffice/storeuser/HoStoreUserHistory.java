package com.digithink.zsretail.headoffice.storeuser;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ChangeFilter;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.digithink.zsretail.headoffice.storeuser.model.HoRole;
import com.digithink.zsretail.headoffice.storeuser.model.HoUser;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserChange;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserChange.Action;
import com.digithink.zsretail.headoffice.storeuser.repository.HoUserChangeRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.13.0: the history of the users and the roles of the stores, written in the transaction of the change; nothing when nothing
 * changed. The same answer as the sellers' (HoSellerHistory). A badge is "GIVEN" or absent, a password never more than given.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE_USERS)
public class HoStoreUserHistory {

	/** The stores of a user of every store. */
	static final String EVERY_STORE = "ALL";
	/** A badge, whichever it is. */
	static final String GIVEN = "GIVEN";
	/** With a switch-off: at once, or at the closing of the session. */
	static final String WHEN = "when";
	static final String NOW = "NOW";
	static final String AT_CLOSING = "AT_CLOSING";
	/** Taken off before the row is written: tells another badge from the same one. */
	private static final String BADGE_NUMBER = "badgeNumber";

	/** The history's two kinds for its filter: the changes of a user, those of a role. The validation is neither. */
	static final Map<String, Collection<Action>> KINDS = new HashMap<>();
	static {
		KINDS.put("USER", Arrays.asList(Action.CREATED, Action.CHANGED, Action.SWITCHED_ON, Action.SWITCHED_OFF, Action.PASSWORD_GIVEN, Action.DELETED));
		KINDS.put("ROLE", Arrays.asList(Action.ROLE_CREATED, Action.ROLE_CHANGED, Action.ROLE_DELETED));
	}

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final TypeReference<List<Map<String, String>>> CHANGES = new TypeReference<List<Map<String, String>>>() {
	};

	private final HoUserChangeRepository rows;
	private final StoreRepository stores;

	public HoStoreUserHistory(HoUserChangeRepository rows, StoreRepository stores) {
		this.rows = rows;
		this.stores = stores;
	}

	void validated(String user) {
		save(user, Action.VALIDATED, null, null, new ArrayList<>());
	}

	/** A user as the history says them: login, name, role (its label), badge, stores. */
	Map<String, String> fields(HoUser user, HoRole role, StoreTargets chosen) {
		Map<String, String> fields = new LinkedHashMap<>();
		fields.put("login", user.getLogin());
		fields.put("name", user.getName());
		fields.put("role", role == null ? null : role.getLabel());
		fields.put("badge", user.getBadgeCode() == null ? null : GIVEN);
		fields.put(BADGE_NUMBER, String.valueOf(user.getBadgeNumber()));
		fields.put("stores", chosen.isAllStores() ? EVERY_STORE
				: stores.findAllById(chosen.getStoreIds()).stream().map(Store::getCode).sorted().collect(Collectors.joining(", ")));
		return fields;
	}

	/** Before or after null: they were created, or deleted. The same on both sides: nothing, unless switched on or off. */
	void changed(String user, Action action, Map<String, String> before, Map<String, String> after) {
		List<Map<String, String>> changes = new ArrayList<>();
		Map<String, String> person = after == null ? before : after;
		boolean anotherBadge = before != null && after != null && !Objects.equals(before.get(BADGE_NUMBER), after.get(BADGE_NUMBER));
		for (String field : person.keySet()) {
			String old = before == null ? null : before.get(field);
			String present = after == null ? null : after.get(field);
			if (!BADGE_NUMBER.equals(field) && (!Objects.equals(old, present) || "badge".equals(field) && anotherBadge)) {
				add(changes, field, old, present);
			}
		}
		if (!changes.isEmpty() || action == Action.SWITCHED_ON || action == Action.SWITCHED_OFF) {
			save(user, action, person.get("login"), person.get("name"), changes);
		}
	}

	void passwordGiven(String user, HoUser to) {
		List<Map<String, String>> changes = new ArrayList<>();
		add(changes, "mustChoose", null, String.valueOf(to.isMustChoose()));
		save(user, Action.PASSWORD_GIVEN, to.getLogin(), to.getName(), changes);
	}

	/** Before null: the role was created; after null: deleted. */
	void roleChanged(String user, HoRole role, String labelBefore, Boolean posBefore, Set<String> rightsBefore, Action action) {
		List<Map<String, String>> changes = new ArrayList<>();
		if (action != Action.ROLE_DELETED) {
			if (!Objects.equals(labelBefore, role.getLabel())) {
				add(changes, "label", labelBefore, role.getLabel());
			}
			if (!Objects.equals(posBefore, role.getPosRole())) {
				add(changes, "posRole", posBefore == null ? null : posBefore.toString(), String.valueOf(role.getPosRole()));
			}
			Set<String> added = new TreeSet<>(role.getRights());
			added.removeAll(rightsBefore);
			Set<String> removed = new TreeSet<>(rightsBefore);
			removed.removeAll(role.getRights());
			if (!added.isEmpty()) {
				add(changes, "rightsAdded", null, String.join(", ", added));
			}
			if (!removed.isEmpty()) {
				add(changes, "rightsRemoved", null, String.join(", ", removed));
			}
		}
		if (!changes.isEmpty() || action == Action.ROLE_DELETED) {
			save(user, action, role.getName(), role.getLabel(), changes);
		}
	}

	private static void add(List<Map<String, String>> changes, String field, String old, String present) {
		Map<String, String> change = new LinkedHashMap<>();
		change.put("field", field);
		if (old != null) {
			change.put("old", old);
		}
		if (present != null) {
			change.put("new", present);
		}
		changes.add(change);
	}

	private void save(String user, Action action, String code, String name, List<Map<String, String>> changes) {
		HoUserChange row = new HoUserChange();
		row.setChangedAt(LocalDateTime.now());
		row.setChangedBy(user == null ? "" : user);
		row.setAction(action);
		row.setCode(code);
		row.setName(name);
		try {
			row.setChanges(changes.isEmpty() ? null : MAPPER.writeValueAsString(changes));
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
		rows.save(row);
	}

	/** {total, page, size, rows: [{id, changedAt, changedBy, action, code, name, changes}]}, the last first. */
	Map<String, Object> page(int page, int size) {
		return page(new ChangeFilter(), page, size);
	}

	/**
	 * The same, of the changes the filters keep (ChangeFilter: the period, the action, who did it, a part of the login, the technical name of a role or the name,
	 * the kind USER or ROLE); `total` counts them. `people`: who appears in the whole history, for the filter's list.
	 */
	Map<String, Object> page(ChangeFilter filter, int page, int size) {
		Page<HoUserChange> found = rows.findAll(filter.<HoUserChange, Action>spec(Action.class, KINDS, "code", "name"),
				ChangeFilter.page(page, size));
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("total", found.getTotalElements());
		answer.put("page", found.getNumber());
		answer.put("size", found.getSize());
		answer.put("rows", found.getContent().stream().map(HoStoreUserHistory::shown).collect(Collectors.toList()));
		answer.put("people", ChangeFilter.people(rows.people()));
		return answer;
	}

	private static Map<String, Object> shown(HoUserChange row) {
		Map<String, Object> line = new LinkedHashMap<>();
		line.put("id", row.getId());
		line.put("changedAt", row.getChangedAt());
		line.put("changedBy", row.getChangedBy());
		line.put("action", row.getAction());
		line.put("code", row.getCode());
		line.put("name", row.getName());
		try {
			line.put("changes", row.getChanges() == null ? new ArrayList<>() : MAPPER.readValue(row.getChanges(), CHANGES));
		} catch (JsonProcessingException e) {
			line.put("changes", new ArrayList<>());
		}
		return line;
	}
}
