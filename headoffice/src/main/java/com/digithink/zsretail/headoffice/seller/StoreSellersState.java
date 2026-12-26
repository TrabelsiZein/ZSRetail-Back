package com.digithink.zsretail.headoffice.seller;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.SellerListDTO;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.core.seller.SellerListPlan;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.seller.model.HoSellerReport;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 3.12.0 (ZEN): where one store is with the head office's sellers, from what it last told; and what its list would do there
 * ({@link SellerListPlan}, the store's own rules), before the validation too.
 */
@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class StoreSellersState {

	public enum State {
		/** The store never called the head office. */
		UNKNOWN,
		/** Older than 3.12.0. */
		TOO_OLD,
		/** The store manages its sellers itself. */
		NOT_FOLLOWING,
		/** The store waits for them, but nobody validated the list at the head office. */
		NOT_VALIDATED,
		/** The store does not have its present list yet (or just started: it asks again). */
		WAITING,
		/** The store has its present list. */
		RECEIVED,
		/** The store refuses its present list whole and keeps its own: reason, details. */
		REFUSED,
		/** The store could not write it for a technical cause and tries again at each heartbeat: reason TECHNICAL_ERROR, details. */
		ERROR
	}

	/** A seller of the head office the store does not take: his code is somebody else's there. */
	@Getter
	@AllArgsConstructor
	public static final class Conflict {
		private final String code;
		private final String name;
		private final String storeName;
	}

	/** A seller of the store, his code and his name there. */
	@Getter
	@AllArgsConstructor
	public static final class Person {
		private final String code;
		private final String name;
	}

	/** What the list will do once the store has it; {@code refusal}: it will refuse it (NO_ACTIVE_SELLER). */
	@Getter
	@AllArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static final class Expected {
		private final List<Person> created;
		private final List<Person> takenOver;
		private final List<Person> switchedOff;
		private final String refusal;
	}

	private static final int[] FROM_VERSION = { 3, 12, 0 };

	private final Long storeId;
	private final String code;
	private final String name;
	private final boolean active;
	private final LocalDateTime lastContact;
	private State state;
	/** When the store told its sellers last (it tells them only when they changed); absent: it did not yet. */
	private LocalDateTime toldAt;
	private String reason;
	private Map<String, String> details;
	/** A seller is mandatory on each line there; absent until told. */
	private Boolean mandatory;
	/** Known once the store told its sellers. */
	private List<Conflict> conflicts;
	private Expected expected;
	/**
	 * 3.13.0, only {@link State#WAITING} and once the store told its sellers: the codes of the ones it does not have as they are now (new,
	 * another name, another card, switched on), or still has active though its list does not have them. The others are received.
	 */
	private List<String> waiting;

	StoreSellersState(Store store, boolean validated, SellerListDTO list, HoSellerReport row) {
		this.storeId = store.getId();
		this.code = store.getCode();
		this.name = store.getName();
		this.active = Boolean.TRUE.equals(store.getActive());
		this.lastContact = store.getLastContact();
		ToldSellers told = ToldSellers.read(row);
		if (store.getLastContact() == null) {
			state = State.UNKNOWN;
		} else if (!Store.versionAtLeast(store.getAppVersion(), FROM_VERSION)) {
			state = State.TOO_OLD;
		} else if (!DataOwner.HEAD_OFFICE.name().equals(store.getOwnerSellers())) {
			state = State.NOT_FOLLOWING;
		} else {
			state = !validated ? State.NOT_VALIDATED : told == null ? State.WAITING : state(told, list.getVersion());
			if (told != null) {
				toldAt = row.getReportedAt();
				mandatory = told.isMandatory();
				if (state == State.REFUSED || state == State.ERROR) {
					reason = told.getReason();
					details = told.getDetails();
				}
				compare(told, list);
			}
		}
	}

	private static State state(HeadOfficeHeartbeatDTO.Sellers told, String version) {
		if (version.equals(told.getRefusedVersion()) && told.getReason() != null) {
			return HeadOfficeHeartbeatDTO.Sellers.TECHNICAL_ERROR.equals(told.getReason()) ? State.ERROR : State.REFUSED;
		}
		return version.equals(told.getVersion()) ? State.RECEIVED : State.WAITING;
	}

	private void compare(ToldSellers told, SellerListDTO list) {
		if (told.getRows() == null) {
			return;
		}
		SellerListPlan plan = SellerListPlan.of(list.getSellers(), told.getRows(), told.isMandatory());
		conflicts = new ArrayList<>();
		plan.lines(SellerListPlan.Kind.OTHER_NAME).forEach(line -> conflicts.add(new Conflict(line.getSeller().getCode(),
				line.getSeller().getName(), line.getRow().getName())));
		if (state == State.RECEIVED) {
			return;
		}
		List<Person> off = new ArrayList<>();
		plan.getSwitchedOff().forEach(gone -> off.add(new Person(gone.getCode(), gone.getName())));
		expected = new Expected(people(plan, SellerListPlan.Kind.CREATED), people(plan, SellerListPlan.Kind.TAKEN_OVER), off,
				plan.getRefusal());
		if (state == State.WAITING) {
			waiting = waiting(plan, told);
		}
	}

	private static List<String> waiting(SellerListPlan plan, ToldSellers told) {
		List<String> codes = new ArrayList<>();
		for (SellerListPlan.Line line : plan.getLines()) {
			if (line.getKind() != SellerListPlan.Kind.OTHER_NAME && !hasAsNow(line, told)) {
				codes.add(line.getSeller().getCode());
			}
		}
		plan.getSwitchedOff().forEach(row -> codes.add(row.getCode()));
		return codes;
	}

	private static boolean hasAsNow(SellerListPlan.Line line, ToldSellers told) {
		return line.getKind() == SellerListPlan.Kind.KEPT && line.getRow().isActive()
				&& line.getSeller().getCode().equals(line.getRow().getCode()) && line.getSeller().getName().equals(line.getRow().getName())
				&& told.hasCard(line.getSeller());
	}

	private static List<Person> people(SellerListPlan plan, SellerListPlan.Kind kind) {
		List<Person> people = new ArrayList<>();
		plan.lines(kind).forEach(line -> people.add(new Person(line.getSeller().getCode(), line.getSeller().getName())));
		return people;
	}
}
