package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardBatchInsert;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.link.dto.ConventionCardCopyDTO;
import com.digithink.zsretail.core.link.dto.ConventionCopyDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.service.PromotionService;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, conventions step 6, part D2 (docs/roadmap/conventions.md, "Step 6"): the store side of the copies down
 * CONVENTIONS. Exists only where the promotions are the head office's (the conventions follow ownership.promotions),
 * the module on or off (decision 3: a store whose module is off keeps the data in sync; the engine ignores reserved
 * promotions while it is off). A store that owns its promotions has no such bean: it never pulls the domain.
 * <ul>
 * <li>CONV:&lt;code&gt;: the convention saved by code, origin HEAD_OFFICE; the generation counter (last_card_seq) never
 * touched. A code of a local convention: ERROR on the record, the local row untouched.</li>
 * <li>CARD:&lt;number&gt;: the card saved by number under its convention: status, holder name, employee number (the phone
 * and exported_at never travel and are never written). Its convention not here yet: WAITING, retried every cycle (not
 * an error). A number of a card of a local convention: ERROR, the local card untouched.</li>
 * <li>A page in one transaction: its conventions, cards and tracking rows read in one query each, the new cards and
 * the new tracking rows inserted in JDBC batches. A page the database refuses is applied again record by record, each
 * in its own transaction, so one bad record never stops the others.</li>
 * <li>Before each pull, the local conventions still active are suspended (kept, with their cards): decision 6.</li>
 * <li>A convention removed at the head office: deleted here when no ticket, line, promotion or card of this store uses
 * it, otherwise suspended. A card is never removed by the head office; a CARD: code answered as removed blocks the
 * card (it must not give a benefit the head office no longer knows).</li>
 * <li>No event: the copies received are not admin gestures (decision 16).</li>
 * </ul>
 * See docs/modules/conventions.md, "Step 6: the head office".
 */
@Component
@ConditionalOnInstallation(Installation.PROMOTIONS_FROM_HEAD_OFFICE)
@Log4j2
public class ConventionDownHandler implements DownHandler {

	/** The codes asked per page: the head office's most; 5,000 cards in one cycle of 10 pages. */
	static final int PAGE_SIZE = 500;

	static final String CODE_CLASH = "code already used by a local convention of this store";
	static final String CARD_CLASH = "card number already used by a card of a local convention of this store";
	/** The reason of a card WAITING for its convention, followed by its code. */
	static final String WAITING_FOR = "not in this store: convention ";
	static final String NO_CODE = "?";
	static final String USER = PromotionService.HEAD_OFFICE_USER;

	static final int TIMEOUT_SECONDS = 60;

	static final ObjectMapper COPY_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

	/** How the new cards of a page reach the table: JDBC batches in production, the session's connection in the tests. */
	public interface CardInserts {
		void insert(List<ReceivedCard> cards, LocalDateTime at);
	}

	/** A new card of a page: its convention's id, its number and holder, its status. */
	public static final class ReceivedCard {
		public final long conventionId;
		public final ConventionCardBatchInsert.NewCard card;
		public final String status;

		ReceivedCard(long conventionId, ConventionCardCopyDTO copy) {
			this.conventionId = conventionId;
			this.card = new ConventionCardBatchInsert.NewCard(copy.getCardNumber(), copy.getHolderName(), null,
					copy.getHolderEmployeeNo());
			this.status = copy.getStatus() == null ? ConventionCardStatus.ACTIVE.name() : copy.getStatus().name();
		}
	}

	private final ConventionRepository conventions;
	private final ConventionCardRepository cards;
	private final DownRecordLog records;
	private final TransactionOperations transactions;
	private final CardInserts inserts;

	/** Codes applied by the pulls of the current cycle: the retry that follows skips them. ho-link thread only. */
	private final Set<String> appliedThisCycle = new HashSet<>();

	@Autowired
	public ConventionDownHandler(ConventionRepository conventions, ConventionCardRepository cards, DownRecordLog records,
			PlatformTransactionManager transactionManager, JdbcTemplate jdbc) {
		this(conventions, cards, records, timed(transactionManager), (list, at) -> jdbc.batchUpdate(
				ConventionCardBatchInsert.SQL, list, 1000,
				(ps, row) -> ConventionCardBatchInsert.bind(ps, row.conventionId, row.card, USER, at, row.status)));
	}

	/** With given transactions and inserts: used by the tests. */
	public ConventionDownHandler(ConventionRepository conventions, ConventionCardRepository cards, DownRecordLog records,
			TransactionOperations transactions, CardInserts inserts) {
		this.conventions = conventions;
		this.cards = cards;
		this.records = records;
		this.transactions = transactions;
		this.inserts = inserts;
	}

	private static TransactionTemplate timed(PlatformTransactionManager transactionManager) {
		TransactionTemplate template = new TransactionTemplate(transactionManager);
		template.setTimeout(TIMEOUT_SECONDS);
		return template;
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.CONVENTIONS;
	}

	@Override
	public int pageSize() {
		return PAGE_SIZE;
	}

	/** Decision 6: the local conventions still active are suspended (kept, with their cards), at every cycle. */
	@Override
	public int deactivateLocal() {
		Integer count = transactions.execute(status -> {
			List<Convention> local = conventions.findActiveLocal();
			for (Convention convention : local) {
				convention.setStatus(ConventionStatus.SUSPENDED);
				convention.setUpdatedBy(USER);
				conventions.save(convention);
			}
			return local.size();
		});
		return count == null ? 0 : count;
	}

	// ─── A page ──────────────────────────────────────────────────

	@Override
	public DownApplyResult apply(List<JsonNode> page, List<String> removed) {
		DownApplyResult result = DownApplyResult.none();
		List<Copy> copies = new ArrayList<>();
		for (JsonNode record : page) {
			Copy copy = read(record, record.toString());
			if (copy == null) {
				result.addError(NO_CODE, "unreadable record, or without a kind or a code");
				continue;
			}
			copies.add(copy);
		}
		applyPage(copies, result);
		for (String code : removed) {
			try {
				transactions.executeWithoutResult(status -> remove(code, result));
			} catch (RuntimeException e) {
				result.addError(code, "not removed (" + SalesCopyFinder.cause(e) + ")");
			}
		}
		return result;
	}

	/** Every cycle, the records WAITING or in ERROR are applied again from their copy (a card whose convention came). */
	@Override
	public DownApplyResult retry() {
		DownApplyResult result = DownApplyResult.none();
		try {
			List<DownRecord> rows = transactions.execute(status -> records.toRetry(DataDomain.CONVENTIONS));
			List<Copy> copies = new ArrayList<>();
			for (DownRecord row : rows == null ? new ArrayList<DownRecord>() : rows) {
				if (appliedThisCycle.contains(row.getRecordCode())) {
					continue;
				}
				Copy copy = readStored(row.getPayload());
				if (copy == null) {
					result.addError(row.getRecordCode(), row.getReason()); // stays as it is until a new copy comes
					continue;
				}
				copy.payload = null; // a retry keeps the stored copy
				copies.add(copy);
			}
			applyPage(copies, result);
		} finally {
			appliedThisCycle.clear();
		}
		return result;
	}

	/**
	 * The page in one transaction; refused by the database, record by record, each in its own transaction (a record
	 * still refused alone is an ERROR, tracked in a transaction of its own).
	 */
	private void applyPage(List<Copy> copies, DownApplyResult result) {
		if (copies.isEmpty()) {
			return;
		}
		List<Outcome> outcomes;
		try {
			outcomes = transactions.execute(status -> write(copies));
		} catch (RuntimeException pageRefused) {
			log.warn("Head office link: CONVENTIONS: a page of {} records not saved at once ({}), saved one by one",
					copies.size(), SalesCopyFinder.cause(pageRefused));
			outcomes = new ArrayList<>();
			for (Copy copy : copies) {
				try {
					outcomes.addAll(transactions.execute(status -> write(Collections.singletonList(copy))));
				} catch (RuntimeException e) {
					String reason = "not saved (" + SalesCopyFinder.cause(e) + ")";
					outcomes.add(new Outcome(copy, DownRecordStatus.ERROR, reason, false));
					try {
						transactions.executeWithoutResult(status -> records.track(DataDomain.CONVENTIONS, copy.recordCode,
								copy.name, DownRecordStatus.ERROR, reason, null, copy.payload));
					} catch (RuntimeException ignored) {
						// the row is written at the next cycle; the error is already counted
					}
				}
			}
		}
		for (Outcome outcome : outcomes) {
			switch (outcome.status) {
				case APPLIED:
					// only what applied is skipped by this cycle's retry: a card WAITING on an earlier page is retried
					// in the same cycle once its convention came on a later one
					appliedThisCycle.add(outcome.copy.recordCode);
					if (outcome.written) {
						result.addApplied();
					} else {
						result.addUnchanged();
					}
					break;
				case WAITING:
					result.addWaiting(outcome.copy.recordCode, outcome.reason);
					break;
				default:
					result.addError(outcome.copy.recordCode, outcome.reason);
			}
		}
	}

	/**
	 * Inside one transaction: the conventions of the copies first (a card of the page finds its convention), then the
	 * cards, then the tracking rows. One query for the conventions, one for the cards, one for the tracking rows.
	 */
	private List<Outcome> write(List<Copy> copies) {
		List<Outcome> outcomes = new ArrayList<>();
		Set<String> conventionCodes = new LinkedHashSet<>();
		List<String> numbers = new ArrayList<>();
		for (Copy copy : copies) {
			if (copy.convention != null) {
				conventionCodes.add(copy.convention.getCode());
			} else {
				conventionCodes.add(copy.card.getConventionCode());
				numbers.add(copy.card.getCardNumber());
			}
		}
		Map<String, Convention> byCode = new HashMap<>();
		for (Convention convention : conventions.findByCodeIn(conventionCodes)) {
			byCode.put(convention.getCode(), convention);
		}
		Map<String, DownRecord> known = records.rowsOf(DataDomain.CONVENTIONS,
				copies.stream().map(copy -> copy.recordCode).collect(Collectors.toList()));

		for (Copy copy : copies) {
			if (copy.convention != null) {
				outcomes.add(saveConvention(copy, byCode));
			}
		}
		Map<String, ConventionCard> existing = new HashMap<>();
		if (!numbers.isEmpty()) {
			for (ConventionCard card : cards.findWithConventionByCardNumberIn(numbers)) {
				existing.put(card.getCardNumber(), card);
			}
		}
		List<ReceivedCard> newCards = new ArrayList<>();
		for (Copy copy : copies) {
			if (copy.card != null) {
				outcomes.add(saveCard(copy, byCode, existing, newCards));
			}
		}
		if (!newCards.isEmpty()) {
			inserts.insert(newCards, LocalDateTime.now());
		}

		List<DownRecord> newRows = new ArrayList<>();
		for (Outcome outcome : outcomes) {
			Copy copy = outcome.copy;
			if (known.get(copy.recordCode) == null && copy.payload != null) {
				DownRecord row = new DownRecord();
				row.setDomain(DataDomain.CONVENTIONS);
				row.setRecordCode(copy.recordCode);
				row.setRecordName(copy.name);
				row.setStatus(outcome.status);
				row.setReason(outcome.reason);
				row.setPayload(copy.payload);
				newRows.add(row);
			} else {
				records.track(DataDomain.CONVENTIONS, copy.recordCode, copy.name, outcome.status, outcome.reason, null,
						copy.payload, known);
			}
		}
		records.insertNew(newRows);
		return outcomes;
	}

	private Outcome saveConvention(Copy copy, Map<String, Convention> byCode) {
		ConventionCopyDTO received = copy.convention;
		Convention convention = byCode.get(received.getCode());
		if (convention != null && convention.getOrigin() != RecordOrigin.HEAD_OFFICE) {
			return new Outcome(copy, DownRecordStatus.ERROR, CODE_CLASH, false); // the local row untouched
		}
		// 3.6.0 (ZEN): the accepted payment methods as the store keeps them (a copy of before has none: every method)
		received.setAcceptedPaymentMethodCodes(ConventionPaymentMethods.normalise(received.getAcceptedPaymentMethodCodes()));
		if (convention != null && ConventionCopyDTO.of(convention).equals(received)) {
			return new Outcome(copy, DownRecordStatus.APPLIED, null, false);
		}
		boolean created = convention == null;
		if (created) {
			convention = new Convention();
			convention.setCode(received.getCode());
			convention.setOrigin(RecordOrigin.HEAD_OFFICE);
			convention.setLastCardSeq(0L);
			convention.setActive(true);
			convention.setCreatedBy(USER);
		}
		convention.setName(received.getName());
		convention.setOrganisation(received.getOrganisation());
		convention.setStartDate(received.getStartDate());
		convention.setEndDate(received.getEndDate());
		convention.setStatus(received.getStatus());
		convention.setRecognition(received.getRecognition());
		convention.setMaxUsesPerDay(received.getMaxUsesPerDay());
		convention.setMaxUsesPerMonth(received.getMaxUsesPerMonth());
		convention.setMaxAmountPerMonth(received.getMaxAmountPerMonth());
		convention.setCardPrefix(received.getCardPrefix());
		if (received.getCardDigits() != null) {
			convention.setCardDigits(received.getCardDigits());
		}
		// 3.6.0 (ZEN): kept as received, a code unknown here included (it still applies at the sale)
		convention.getAcceptedPaymentMethodCodes().clear();
		convention.getAcceptedPaymentMethodCodes().addAll(received.getAcceptedPaymentMethodCodes());
		convention.setUpdatedBy(USER);
		byCode.put(received.getCode(), conventions.saveAndFlush(convention)); // flushed: the batch of cards needs its id
		return new Outcome(copy, DownRecordStatus.APPLIED, null, true);
	}

	private Outcome saveCard(Copy copy, Map<String, Convention> byCode, Map<String, ConventionCard> existing,
			List<ReceivedCard> newCards) {
		ConventionCardCopyDTO received = copy.card;
		Convention convention = byCode.get(received.getConventionCode());
		if (convention == null) { // its convention not here yet: retried every cycle, not an error
			return new Outcome(copy, DownRecordStatus.WAITING, WAITING_FOR + received.getConventionCode(), false);
		}
		if (convention.getOrigin() != RecordOrigin.HEAD_OFFICE) { // the convention's own record is the ERROR
			return new Outcome(copy, DownRecordStatus.WAITING, WAITING_FOR + received.getConventionCode()
					+ " (its code is a local convention's)", false);
		}
		ConventionCard card = existing.get(received.getCardNumber());
		if (card == null) {
			newCards.add(new ReceivedCard(convention.getId(), received));
			return new Outcome(copy, DownRecordStatus.APPLIED, null, true);
		}
		if (card.getConvention().getOrigin() != RecordOrigin.HEAD_OFFICE) {
			return new Outcome(copy, DownRecordStatus.ERROR, CARD_CLASH, false); // the local card untouched
		}
		ConventionCardStatus status = received.getStatus() == null ? ConventionCardStatus.ACTIVE : received.getStatus();
		if (Objects.equals(card.getConvention().getId(), convention.getId()) && card.getStatus() == status
				&& Objects.equals(card.getHolderName(), received.getHolderName())
				&& Objects.equals(card.getHolderEmployeeNo(), received.getHolderEmployeeNo())) {
			return new Outcome(copy, DownRecordStatus.APPLIED, null, false);
		}
		card.setConvention(convention);
		card.setStatus(status);
		card.setHolderName(received.getHolderName());
		card.setHolderEmployeeNo(received.getHolderEmployeeNo()); // never the phone, never exported_at
		card.setUpdatedBy(USER);
		cards.save(card);
		return new Outcome(copy, DownRecordStatus.APPLIED, null, true);
	}

	// ─── Removed at the head office ──────────────────────────────

	private void remove(String code, DownApplyResult result) {
		boolean tracked = records.remove(DataDomain.CONVENTIONS, code);
		boolean changed = false;
		if (code.startsWith(ConventionCopyDTO.CODE_PREFIX)) {
			changed = removeConvention(code.substring(ConventionCopyDTO.CODE_PREFIX.length()));
		} else if (code.startsWith(ConventionCardCopyDTO.CODE_PREFIX)) {
			changed = blockCard(code.substring(ConventionCardCopyDTO.CODE_PREFIX.length()));
		}
		if (changed || tracked) {
			result.addRemoved();
		}
	}

	/** Deleted when nothing of this store uses it, otherwise suspended; a local convention of that code: nothing. */
	private boolean removeConvention(String code) {
		Optional<Convention> found = conventions.findByCode(code);
		if (!found.isPresent() || found.get().getOrigin() != RecordOrigin.HEAD_OFFICE) {
			return false;
		}
		Convention convention = found.get();
		boolean used = cards.existsByConventionId(convention.getId()) || conventions.countPromotions(convention.getId()) > 0
				|| conventions.countTickets(convention.getId()) > 0 || conventions.countTicketLines(convention.getId()) > 0;
		if (!used) {
			conventions.delete(convention);
			return true;
		}
		if (convention.getStatus() != ConventionStatus.SUSPENDED) {
			convention.setStatus(ConventionStatus.SUSPENDED);
			convention.setUpdatedBy(USER);
			conventions.save(convention);
			return true;
		}
		return false;
	}

	/** A head office card answered as removed (never sent today): blocked, kept. */
	private boolean blockCard(String number) {
		Optional<ConventionCard> found = cards.findWithConventionByCardNumber(number);
		if (!found.isPresent() || found.get().getConvention().getOrigin() != RecordOrigin.HEAD_OFFICE
				|| found.get().getStatus() == ConventionCardStatus.BLOCKED) {
			return false;
		}
		found.get().setStatus(ConventionCardStatus.BLOCKED);
		found.get().setUpdatedBy(USER);
		cards.save(found.get());
		return true;
	}

	// ─── The records ─────────────────────────────────────────────

	/** A record of the page: a convention or a card, its record code, its name for the tracking, its copy. */
	static final class Copy {
		String recordCode;
		String name;
		String payload;
		ConventionCopyDTO convention;
		ConventionCardCopyDTO card;
	}

	/** null: unreadable, no kind, no code. */
	static Copy read(JsonNode record, String payload) {
		if (record == null || record.get("kind") == null) {
			return null;
		}
		try {
			Copy copy = new Copy();
			copy.payload = payload;
			String kind = record.get("kind").asText();
			if (ConventionCopyDTO.KIND.equals(kind)) {
				copy.convention = COPY_MAPPER.treeToValue(record, ConventionCopyDTO.class);
				if (blank(copy.convention.getCode())) {
					return null;
				}
				copy.recordCode = ConventionCopyDTO.recordCode(copy.convention.getCode());
				copy.name = copy.convention.getName();
			} else if (ConventionCardCopyDTO.KIND.equals(kind)) {
				copy.card = COPY_MAPPER.treeToValue(record, ConventionCardCopyDTO.class);
				if (blank(copy.card.getCardNumber()) || blank(copy.card.getConventionCode())) {
					return null;
				}
				copy.recordCode = ConventionCardCopyDTO.recordCode(copy.card.getCardNumber());
				copy.name = copy.card.getCardNumber();
			} else {
				return null;
			}
			return copy;
		} catch (Exception e) {
			return null;
		}
	}

	private static Copy readStored(String payload) {
		try {
			return payload == null ? null : read(COPY_MAPPER.readTree(payload), payload);
		} catch (Exception e) {
			return null;
		}
	}

	private static boolean blank(String text) {
		return text == null || text.trim().isEmpty();
	}

	/** What applying one record gave. */
	private static final class Outcome {
		final Copy copy;
		final DownRecordStatus status;
		final String reason;
		/** Something was written to the conventions or the cards. */
		final boolean written;

		Outcome(Copy copy, DownRecordStatus status, String reason, boolean written) {
			this.copy = copy;
			this.status = status;
			this.reason = reason;
			this.written = written;
		}
	}
}
