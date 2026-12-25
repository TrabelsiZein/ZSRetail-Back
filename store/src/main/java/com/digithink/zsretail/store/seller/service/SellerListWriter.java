package com.digithink.zsretail.store.seller.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.SellerRow;
import com.digithink.zsretail.core.link.dto.SellerListDTO;
import com.digithink.zsretail.core.seller.SellerListPlan;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.store.seller.model.Seller;
import com.digithink.zsretail.store.seller.repository.SellerRepository;

import lombok.Getter;

/**
 * 3.12.0 (ZEN): writes the head office's list into the sellers of the store, by the rules of {@link SellerListPlan}, in the caller's
 * transaction: whole, or {@link Refused} and nothing. No seller is ever deleted and none changes its id, so the tickets, the held
 * tickets and the returns keep theirs. A list that changes nothing writes nothing.
 */
@Component
@ConditionalOnInstallation(Installation.SELLERS_FROM_HEAD_OFFICE)
public class SellerListWriter {

	/** Who changed a row, in its created_by and updated_by. */
	static final String BY = "headoffice";

	/** The list cannot be applied: nothing written, the store keeps its sellers. */
	@Getter
	public static final class Refused extends RuntimeException {

		private static final long serialVersionUID = 1L;

		/** The list cannot be read: a head office newer than its store. */
		public static final String UNREADABLE = "UNREADABLE";

		private final String reason;
		private final transient Map<String, String> details = new LinkedHashMap<>();

		public Refused(String reason, String message, String... keysAndValues) {
			super(message);
			this.reason = reason;
			for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
				details.put(keysAndValues[i], keysAndValues[i + 1]);
			}
		}
	}

	/** A seller of the list the store did not take: it has this code for another name. */
	@Getter
	@lombok.AllArgsConstructor
	@lombok.NoArgsConstructor
	public static final class Conflict {
		private String code;
		private String headOfficeName;
		private String storeName;
	}

	/** What a list did: a line per seller changed, in French for the event, in English for the log; and the sellers not taken. */
	@Getter
	public static final class Done {
		private final List<String> french = new ArrayList<>();
		private final List<String> english = new ArrayList<>();
		private final List<Conflict> conflicts = new ArrayList<>();

		private void say(String fr, String en) {
			french.add(fr);
			english.add(en);
		}

		public boolean changed() {
			return !french.isEmpty();
		}
	}

	private final SellerRepository sellers;
	private final SellerCards cards;
	private final GeneralSetupService settings;

	public SellerListWriter(SellerRepository sellers, SellerCards cards, GeneralSetupService settings) {
		this.sellers = sellers;
		this.cards = cards;
		this.settings = settings;
	}

	/** SELLER_MODE is MANDATORY: a sale needs a seller. */
	public boolean mandatory() {
		return SellerSettings.MANDATORY.equals(SellerSettings.mode(settings.findValueByCode(SellerSettings.MODE)));
	}

	/** The sellers of the store as the head office reads them, by code. */
	public List<SellerRow> rows() {
		List<SellerRow> rows = new ArrayList<>();
		for (Seller seller : sellers.findAll()) {
			rows.add(row(seller));
		}
		rows.sort(java.util.Comparator.comparing(SellerRow::getCode));
		return rows;
	}

	private static SellerRow row(Seller seller) {
		return new SellerRow(seller.getCode(), seller.getName(), active(seller), seller.getHeadOfficeKey());
	}

	public Done apply(SellerListDTO list) {
		check(list);
		Map<SellerRow, Seller> present = new LinkedHashMap<>();
		sellers.findAll().forEach(seller -> present.put(row(seller), seller));
		SellerListPlan plan = SellerListPlan.of(list.getSellers(), present.keySet(), mandatory());
		if (plan.getRefusal() != null) {
			throw new Refused(plan.getRefusal(), "The list leaves this store without an active seller, and a seller is mandatory here"
					+ " (SELLER_MODE = MANDATORY): no sale could be paid.");
		}
		cards.remember(); // the cards the list replaces: their numbers are never given again
		Done done = new Done();
		Map<Seller, String> moved = freeCards(plan, present);
		for (SellerListPlan.Line line : plan.getLines()) {
			if (line.getKind() == SellerListPlan.Kind.OTHER_NAME) {
				done.conflicts.add(new Conflict(line.getSeller().getCode(), line.getSeller().getName(), line.getRow().getName()));
			} else {
				write(line, line.getRow() == null ? null : present.get(line.getRow()), moved, done);
			}
		}
		for (SellerRow gone : plan.getSwitchedOff()) {
			Seller seller = present.get(gone);
			seller.setActive(false);
			save(seller);
			done.say(label(seller) + " : désactivé, absent de la liste", label(seller) + ": switched off, not in the list");
		}
		sellers.flush();
		moved.forEach((seller, before) -> { // a seller of the store whose card is another one's in the list: a card of the store again
			if (seller.getCardNumber().startsWith(FREED)) {
				seller.setCardNumber(cards.next());
				save(seller);
				sellers.flush();
				done.say(label(seller) + " : carte " + before + " → " + seller.getCardNumber(),
						label(seller) + ": card " + before + " -> " + seller.getCardNumber());
			}
		});
		return done;
	}

	private void write(SellerListPlan.Line line, Seller present, Map<Seller, String> moved, Done done) {
		SellerListDTO.Seller given = line.getSeller();
		if (present == null) {
			Seller created = new Seller();
			created.setCode(given.getCode());
			created.setName(given.getName());
			created.setCardNumber(given.getCardNumber());
			created.setHeadOfficeKey(given.getKey());
			created.setActive(true);
			created.setCreatedBy(BY);
			save(created);
			done.say(label(created) + " : créé, carte " + given.getCardNumber(), label(created) + ": created, card "
					+ given.getCardNumber());
			return;
		}
		List<String> french = new ArrayList<>();
		List<String> english = new ArrayList<>();
		if (line.getKind() == SellerListPlan.Kind.TAKEN_OVER) {
			french.add("repris");
			english.add("taken over");
		}
		if (!given.getCode().equals(present.getCode())) {
			french.add("code " + present.getCode() + " → " + given.getCode());
			english.add("code " + present.getCode() + " -> " + given.getCode());
		}
		if (!given.getName().equals(present.getName())) {
			french.add("nom " + present.getName() + " → " + given.getName());
			english.add("name " + present.getName() + " -> " + given.getName());
		}
		if (!given.getCardNumber().equals(present.getCardNumber())) {
			String before = moved.getOrDefault(present, present.getCardNumber());
			french.add("carte " + before + " → " + given.getCardNumber());
			english.add("card " + before + " -> " + given.getCardNumber());
		}
		if (!active(present)) {
			french.add("réactivé");
			english.add("active again");
		}
		if (french.isEmpty()) {
			return;
		}
		present.setCode(given.getCode());
		present.setName(given.getName());
		present.setCardNumber(given.getCardNumber());
		present.setHeadOfficeKey(given.getKey());
		present.setActive(true);
		save(present);
		done.say(label(present) + " : " + String.join(", ", french), label(present) + ": " + String.join(", ", english));
	}

	/** A card given up, until its seller has another one: never a number a till reads. */
	private static final String FREED = "-";

	/**
	 * Two sellers never have the same card (uk_seller_card_number), not even while the list is written: a seller who holds a card
	 * the list gives to somebody else gives it up first. The sellers concerned, with the card they had. Nobody, usually.
	 */
	private Map<Seller, String> freeCards(SellerListPlan plan, Map<SellerRow, Seller> present) {
		Map<String, Seller> wanted = new HashMap<>();
		for (SellerListPlan.Line line : plan.getLines()) {
			if (line.getKind() != SellerListPlan.Kind.OTHER_NAME) {
				wanted.put(upper(line.getSeller().getCardNumber()), line.getRow() == null ? null : present.get(line.getRow()));
			}
		}
		Map<Seller, String> moved = new java.util.IdentityHashMap<>();
		for (Seller seller : present.values()) {
			String card = upper(seller.getCardNumber());
			if (wanted.containsKey(card) && wanted.get(card) != seller) {
				moved.put(seller, seller.getCardNumber());
				seller.setCardNumber(FREED + seller.getId());
				save(seller);
			}
		}
		if (!moved.isEmpty()) {
			sellers.flush();
		}
		return moved;
	}

	/** What this version of the store can write; the head office checks the same before it sends. */
	private static void check(SellerListDTO list) {
		if (list == null || list.getSellers() == null) {
			throw unreadable("no list");
		}
		Set<String> codes = new HashSet<>();
		Set<String> keys = new HashSet<>();
		Set<String> cards = new HashSet<>();
		for (SellerListDTO.Seller seller : list.getSellers()) {
			if (!filled(seller.getCode(), Seller.CODE_LENGTH) || !filled(seller.getName(), Seller.NAME_LENGTH)
					|| !filled(seller.getCardNumber(), Seller.CARD_NUMBER_LENGTH) || !filled(seller.getKey(), Seller.HEAD_OFFICE_KEY_LENGTH)
					|| !codes.add(upper(seller.getCode())) || !keys.add(seller.getKey()) || !cards.add(upper(seller.getCardNumber()))) {
				throw unreadable("seller " + seller.getCode());
			}
		}
	}

	private static boolean filled(String value, int length) {
		return value != null && !value.trim().isEmpty() && value.length() <= length;
	}

	public static Refused unreadable(String value) {
		return new Refused(Refused.UNREADABLE, "This store cannot read the head office's list of sellers (" + value
				+ "): it is older than its head office.", "value", value);
	}

	private void save(Seller seller) {
		seller.setUpdatedBy(BY);
		sellers.save(seller);
	}

	private static boolean active(Seller seller) {
		return !Boolean.FALSE.equals(seller.getActive());
	}

	private static String label(Seller seller) {
		return seller.getCode() + " (" + seller.getName() + ")";
	}

	private static String upper(String value) {
		return value.trim().toUpperCase(Locale.ROOT);
	}
}
