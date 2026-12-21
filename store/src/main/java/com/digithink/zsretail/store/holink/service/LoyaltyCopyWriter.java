package com.digithink.zsretail.store.holink.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberResultDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyProgramCopyDTO;
import com.digithink.zsretail.core.model.LoyaltyEarningTier;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.MessageConsent;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.repository.MemberFunctionRepository;
import com.digithink.zsretail.core.service.LoyaltyLedger;
import com.digithink.zsretail.core.service.LoyaltyLevels;
import com.digithink.zsretail.core.service.MemberFunctionCodes;
import com.digithink.zsretail.store.holink.enumeration.SalesCopyStatus;
import com.digithink.zsretail.store.holink.model.LoyaltyMemberCopy;
import com.digithink.zsretail.store.holink.repository.LoyaltyMemberCopyRepository;
import com.digithink.zsretail.store.holink.repository.LoyaltyMovementCopyRepository;

/**
 * Head office plan, step 4: writes into this store's loyalty tables what the head office sends (copies down, answers of
 * the live questions, merge answers). Every method runs inside the caller's transaction.
 * <p>
 * <b>The balance shown at the store never goes backwards because of the order of sync.</b> A member's balance and
 * totals here are those of the head office, plus this store's movements the head office has not applied yet: the
 * loyalty_transaction rows of the member (and of a card of this store merged into it) without a SENT row in
 * hol_loyalty_movement_copy, replayed in order with {@link LoyaltyLedger} (never below zero). The pull and the push run
 * one after the other on the ho-link thread, and a movement is marked SENT only after the head office applied it, so a
 * copy received after that already contains it: a movement is counted once, by the head office or as not applied yet.
 * Between two pulls the balance is the one the sale wrote (the push does not touch it).
 */
@Component
@ConditionalOnInstallation(Installation.LOYALTY_FROM_HEAD_OFFICE)
public class LoyaltyCopyWriter {

	static final String HEAD_OFFICE_USER = "HEAD_OFFICE";
	static final String LOCAL_CARD = "card number already used by a local member of this store";
	static final String LOCAL_PROGRAM = "program code already used by a local program of this store";

	private final LoyaltyMemberRepository members;
	private final LoyaltyProgramRepository programs;
	private final MemberFunctionRepository functions;
	private final CustomerRepository customers;
	private final LoyaltyMemberCopyRepository memberCopies;
	private final LoyaltyMovementCopyRepository movementCopies;

	/**
	 * 3.8.0, levels (B3): the levels of this store's active programme (the head office's copy), read once and kept for
	 * {@link #LEVELS_KEPT_NANOS}, so that a pull of many members reads the programme once. Every programme change here
	 * comes through this writer (the programme is read-only at a store whose loyalty the head office owns) and clears it.
	 */
	private volatile KeptLevels keptLevels;
	static final long LEVELS_KEPT_NANOS = 60_000_000_000L;

	public LoyaltyCopyWriter(LoyaltyMemberRepository members, LoyaltyProgramRepository programs,
			MemberFunctionRepository functions, CustomerRepository customers, LoyaltyMemberCopyRepository memberCopies,
			LoyaltyMovementCopyRepository movementCopies) {
		this.members = members;
		this.programs = programs;
		this.functions = functions;
		this.customers = customers;
		this.memberCopies = memberCopies;
		this.movementCopies = movementCopies;
	}

	// ─── Members ─────────────────────────────────────────────────

	/**
	 * Saves a member of the register by its card: created (origin HEAD_OFFICE) or updated, its balance as described
	 * above. A local member (made before the switch) with that card is not touched: ERROR.
	 */
	public Outcome saveMember(LoyaltyMemberCopyDTO copy) {
		Optional<LoyaltyMember> found = members.findByCardNumber(copy.getCardNumber());
		if (found.isPresent() && found.get().getOrigin() != RecordOrigin.HEAD_OFFICE) {
			return Outcome.error(LOCAL_CARD);
		}
		LoyaltyMember member = found.orElseGet(() -> {
			LoyaltyMember created = new LoyaltyMember();
			created.setCardNumber(copy.getCardNumber());
			created.setOrigin(RecordOrigin.HEAD_OFFICE);
			created.setCreatedBy(HEAD_OFFICE_USER);
			if (copy.getEnrolledAt() != null) {
				created.setCreatedAt(copy.getEnrolledAt());
			}
			return created;
		});
		List<Object> before = found.isPresent() ? signature(member) : null;
		member.setFirstName(copy.getFirstName());
		member.setLastName(copy.getLastName());
		member.setPhone(copy.getPhone());
		member.setEmail(copy.getEmail());
		member.setBirthDate(copy.getBirthDate());
		if (copy.getMemberFunctionCode() != null) {
			member.setMemberFunction(MemberFunctionCodes.resolve(functions, copy.getMemberFunctionCode(),
					copy.getMemberFunctionName()));
		}
		// The head office resolves the link against its own customer table (empty in practice): a copy without a link,
		// or with a code unknown here, never erases the store's own link
		if (copy.getCustomerCode() != null) {
			customers.findByCustomerCode(copy.getCustomerCode()).ifPresent(member::setCustomer);
		}
		member.setActive(copy.getActive() == null ? Boolean.TRUE : copy.getActive());
		// 3.3.0, communication step 5: the head office's consent as it is; none (an older head office) keeps ours
		MessageConsent.copy(member, copy.getMessageConsent(), copy.getMessageConsentAt(), copy.getMessageConsentBy());
		// 3.6.0, loyalty rule D: the head office's first conversion, or ours when it has none yet (our REDEEMED movement
		// not applied there, or an older head office); the earliest of the two, never cleared
		member.setFirstConversionAt(earliest(member.getFirstConversionAt(), copy.getFirstConversionAt()));
		LoyaltyLedger.State state = balance(copy, member.getId());
		member.setLoyaltyPoints(state.getBalance());
		member.setTotalPointsEarned(state.getEarned());
		member.setTotalPointsRedeemed(state.getRedeemed());
		// 3.8.0, levels: the last purchase, the latest of ours and the head office's; the level, with a validity of 0 the
		// one of the balance shown here (the head office's plus our movements not applied there yet), otherwise the head
		// office's as received (none, an older head office: ours kept)
		member.setLastPurchaseAt(latest(member.getLastPurchaseAt(), copy.getLastPurchaseAt()));
		LoyaltyLevels.Settings levels = levels();
		if (levels.isEnabled() && levels.getValidityMonths() == 0) {
			member.setLevelName(levels.levelFor(state.getBalance()));
		} else if (copy.getLevelName() != null) {
			member.setLevelName(copy.getLevelName());
		}
		if (before != null && before.equals(signature(member))) {
			return Outcome.unchanged();
		}
		member.setUpdatedBy(HEAD_OFFICE_USER);
		members.save(member);
		return Outcome.written();
	}

	/**
	 * The head office balance and totals of the copy plus this store's movements not applied there yet: those of the
	 * member (memberId, null when it is new here) and of the cards of this store merged into it.
	 */
	LoyaltyLedger.State balance(LoyaltyMemberCopyDTO copy, Long memberId) {
		LoyaltyLedger.State state = new LoyaltyLedger.State(copy.getLoyaltyPoints(), copy.getTotalPointsEarned(),
				copy.getTotalPointsRedeemed());
		List<Long> ids = new ArrayList<>();
		if (memberId != null) {
			ids.add(memberId);
		}
		for (LoyaltyMemberCopy merged : memberCopies.findBySurvivingCardNumber(copy.getCardNumber())) {
			ids.add(merged.getMemberId());
		}
		if (ids.isEmpty()) {
			return state;
		}
		for (Object[] row : movementCopies.findNotApplied(ids, SalesCopyStatus.SENT)) {
			LoyaltyTransactionType type = (LoyaltyTransactionType) row[1];
			int points = row[2] == null ? 0 : ((Number) row[2]).intValue();
			int delta = LoyaltyLedger.deltaOf(type, points, (Integer) row[3], (Integer) row[4]);
			// 3.7.0, exchange 2e: a return of another store's ticket is linked to that sale too (its snapshot number)
			LoyaltyLedger.apply(state, type, delta, row[5] != null || (row.length > 6 && row[6] != null));
		}
		return state;
	}

	/** A member removed for this store (never sent by the head office today): set inactive, kept. */
	public boolean removeMember(String cardNumber) {
		Optional<LoyaltyMember> found = members.findByCardNumber(cardNumber);
		if (!found.isPresent() || found.get().getOrigin() != RecordOrigin.HEAD_OFFICE
				|| !Boolean.TRUE.equals(found.get().getActive())) {
			return false;
		}
		found.get().setActive(false);
		found.get().setUpdatedBy(HEAD_OFFICE_USER);
		members.save(found.get());
		return true;
	}

	/**
	 * A card of this store merged at the head office into the card that has the phone: the local duplicate is set
	 * inactive, the surviving member saved (its balance counts the duplicate's movements not applied yet, which the head
	 * office applies to it as they arrive).
	 */
	public void merge(LoyaltyMemberCopy row, LoyaltyMemberResultDTO result) {
		row.setOutcome(LoyaltyMemberResultDTO.MERGED);
		row.setSurvivingCardNumber(result.getSurvivingCardNumber());
		memberCopies.save(row);
		members.findById(row.getMemberId()).ifPresent(duplicate -> {
			if (Boolean.TRUE.equals(duplicate.getActive())) {
				duplicate.setActive(false);
				duplicate.setUpdatedBy(HEAD_OFFICE_USER);
				members.save(duplicate);
			}
		});
		if (result.getMember() != null && result.getMember().getCardNumber() != null) {
			saveMember(result.getMember());
		}
	}

	// ─── Program ─────────────────────────────────────────────────

	/**
	 * Saves the head office program by its code (origin HEAD_OFFICE) and, when it is active, sets every other active
	 * program inactive: the store applies one program, the head office's. A local program with that code: ERROR.
	 */
	public Outcome saveProgram(LoyaltyProgramCopyDTO copy) {
		Optional<LoyaltyProgram> found = programs.findByProgramCode(copy.getProgramCode());
		if (found.isPresent() && found.get().getOrigin() != RecordOrigin.HEAD_OFFICE) {
			return Outcome.error(LOCAL_PROGRAM);
		}
		LoyaltyProgram program = found.orElseGet(() -> {
			LoyaltyProgram created = new LoyaltyProgram();
			created.setProgramCode(copy.getProgramCode());
			created.setOrigin(RecordOrigin.HEAD_OFFICE);
			created.setCreatedBy(HEAD_OFFICE_USER);
			return created;
		});
		List<Object> before = found.isPresent() ? signature(program) : null;
		program.setName(copy.getName() == null ? copy.getProgramCode() : copy.getName());
		program.setDescription(copy.getDescription());
		program.setStartDate(copy.getStartDate() == null ? LocalDate.now() : copy.getStartDate());
		program.setEndDate(copy.getEndDate());
		program.setPointsPerDinar(copy.getPointsPerDinar() == null ? 0.0 : copy.getPointsPerDinar());
		program.setPointValueMillimes(copy.getPointValueMillimes() == null ? 0 : copy.getPointValueMillimes());
		program.setMinimumRedemptionPoints(
				copy.getMinimumRedemptionPoints() == null ? 0 : copy.getMinimumRedemptionPoints());
		program.setFirstConversionMinBalance(copy.getFirstConversionMinBalance()); // 3.6.0, rule D (null: off)
		program.setRedemptionSuspendedFrom(copy.getRedemptionSuspendedFrom()); // 3.10.0 (null: no suspension)
		program.setRedemptionSuspendedTo(copy.getRedemptionSuspendedTo());
		program.setCardNumberAutomatic(copy.getCardNumberAutomatic()); // 3.11.0 (null: free entry)
		program.setPromotionLinesEarnPoints(copy.getPromotionLinesEarnPoints()); // 3.6.0, rule A (null: yes)
		program.setClearanceLinesEarnPoints(copy.getClearanceLinesEarnPoints()); // 3.6.0, rule B (null: yes)
		program.setMaximumRedemptionPercentage(
				copy.getMaximumRedemptionPercentage() == null ? 0.0 : copy.getMaximumRedemptionPercentage());
		program.setPointsExpiryDays(copy.getPointsExpiryDays());
		List<LoyaltyEarningTier> tiers = new ArrayList<>();
		if (copy.getEarningTiers() != null) {
			for (LoyaltyProgramCopyDTO.Tier tier : copy.getEarningTiers()) {
				tiers.add(new LoyaltyEarningTier(tier.getThresholdAmount(), tier.getPointsPerDinar()));
			}
		}
		if (program.getEarningTiers() == null) {
			program.setEarningTiers(tiers);
		} else if (!program.getEarningTiers().equals(tiers)) {
			program.getEarningTiers().clear();
			program.getEarningTiers().addAll(tiers);
		}
		// 3.8.0, levels: as the head office holds them (an older head office: off, none, 0 months); never checked here
		program.setLevelsEnabled(copy.getLevelsEnabled());
		program.setLevelValidityMonths(copy.getLevelValidityMonths());
		List<LoyaltyProgramLevel> levels = new ArrayList<>();
		if (copy.getLevels() != null) {
			for (LoyaltyProgramCopyDTO.Level level : copy.getLevels()) {
				if (level != null) {
					levels.add(new LoyaltyProgramLevel(level.getName(), level.getMinPoints(), level.getLevelKey()));
				}
			}
		}
		levels = LoyaltyLevels.sortedCopies(levels);
		LoyaltyLevels.keepKeysByName(levels, program.getLevels()); // 3.10.0: an older head office sends no key
		if (program.getLevels() == null) {
			program.setLevels(levels);
		} else if (!LoyaltyLevels.sameWithKeys(LoyaltyLevels.sortedCopies(program.getLevels()), levels)) {
			program.getLevels().clear();
			program.getLevels().addAll(levels);
		}
		program.setActive(copy.getActive() == null ? Boolean.TRUE : copy.getActive());
		boolean written = false;
		if (before == null || !before.equals(signature(program))) {
			program.setUpdatedBy(HEAD_OFFICE_USER);
			program = programs.save(program);
			written = true;
		}
		if (Boolean.TRUE.equals(program.getActive())) {
			for (LoyaltyProgram other : programs.findByActiveTrue()) {
				if (!other.getId().equals(program.getId())) {
					other.setActive(false);
					other.setUpdatedBy(HEAD_OFFICE_USER);
					programs.save(other);
					written = true;
				}
			}
		}
		keptLevels = null; // 3.8.0: read the levels again
		return written ? Outcome.written() : Outcome.unchanged();
	}

	/** The head office program closed or deleted: set inactive here, kept (its transactions point to it). */
	public boolean removeProgram(String programCode) {
		Optional<LoyaltyProgram> found = programs.findByProgramCode(programCode);
		if (!found.isPresent() || found.get().getOrigin() != RecordOrigin.HEAD_OFFICE
				|| !Boolean.TRUE.equals(found.get().getActive())) {
			return false;
		}
		found.get().setActive(false);
		found.get().setUpdatedBy(HEAD_OFFICE_USER);
		programs.save(found.get());
		keptLevels = null; // 3.8.0: read the levels again
		return true;
	}

	// ─── Local records ───────────────────────────────────────────

	/**
	 * The active members and programs made at this store before its loyalty was owned by the head office (origin null or
	 * LOCAL) are set inactive, kept; returns how many. Once done there are none: members created here since are of the
	 * register.
	 */
	public int deactivateLocal() {
		keptLevels = null; // 3.8.0: read the levels again
		int count = 0;
		for (LoyaltyMember member : members.findActiveNotFrom(RecordOrigin.HEAD_OFFICE)) {
			member.setActive(false);
			member.setUpdatedBy(HEAD_OFFICE_USER);
			members.save(member);
			count++;
		}
		for (LoyaltyProgram program : programs.findActiveNotFrom(RecordOrigin.HEAD_OFFICE)) {
			program.setActive(false);
			program.setUpdatedBy(HEAD_OFFICE_USER);
			programs.save(program);
			count++;
		}
		return count;
	}

	private static List<Object> signature(LoyaltyMember m) {
		return Arrays.asList(m.getFirstName(), m.getLastName(), m.getPhone(), m.getEmail(), m.getBirthDate(),
				m.getMemberFunction() == null ? null : m.getMemberFunction().getId(),
				m.getCustomer() == null ? null : m.getCustomer().getId(), m.getActive(), m.getLoyaltyPoints(),
				m.getTotalPointsEarned(), m.getTotalPointsRedeemed(), m.getMessageConsent(), m.getMessageConsentAt(),
				m.getMessageConsentBy(), m.getFirstConversionAt(), m.getLevelName(), m.getLastPurchaseAt()); // 3.8.0
	}

	/** The later of two dates; null when both are. */
	static LocalDateTime latest(LocalDateTime a, LocalDateTime b) {
		if (a == null) {
			return b;
		}
		return b == null || !b.isAfter(a) ? a : b;
	}

	/** 3.8.0: the levels of the active programme here, kept a while (see {@link #keptLevels}). */
	LoyaltyLevels.Settings levels() {
		KeptLevels kept = keptLevels;
		long now = System.nanoTime();
		if (kept == null || now - kept.readAt > LEVELS_KEPT_NANOS) {
			kept = new KeptLevels(LoyaltyLevels.Settings.of(programs.findCurrentActivePrograms(LocalDate.now()).stream()
					.findFirst().orElse(null)), now);
			keptLevels = kept;
		}
		return kept.settings;
	}

	private static final class KeptLevels {
		final LoyaltyLevels.Settings settings;
		final long readAt;

		KeptLevels(LoyaltyLevels.Settings settings, long readAt) {
			this.settings = settings;
			this.readAt = readAt;
		}
	}

	/** The earlier of two dates; null when both are. */
	static LocalDateTime earliest(LocalDateTime a, LocalDateTime b) {
		if (a == null) {
			return b;
		}
		return b == null || !b.isBefore(a) ? a : b;
	}

	private static List<Object> signature(LoyaltyProgram p) {
		return Arrays.asList(p.getName(), p.getDescription(), p.getStartDate(), p.getEndDate(), p.getPointsPerDinar(),
				p.getPointValueMillimes(), p.getMinimumRedemptionPoints(), p.getMaximumRedemptionPercentage(),
				p.getPointsExpiryDays(), p.getEarningTiers() == null ? null : new ArrayList<>(p.getEarningTiers()),
				p.getActive(), p.getFirstConversionMinBalance(), p.getPromotionLinesEarnPoints(),
				p.getClearanceLinesEarnPoints(), p.getLevelsEnabled(), p.getLevelValidityMonths(), // 3.8.0, levels
				LoyaltyLevels.sortedCopies(p.getLevels()),
				LoyaltyLevels.keys(LoyaltyLevels.sortedCopies(p.getLevels())), // 3.10.0: a key alone is written
				p.getRedemptionSuspendedFrom(), p.getRedemptionSuspendedTo(), // 3.10.0: so are the dates alone
				p.getCardNumberAutomatic()); // 3.11.0
	}

	/** What saving one copy gave. */
	public static final class Outcome {

		private final boolean written;
		private final String error;

		private Outcome(boolean written, String error) {
			this.written = written;
			this.error = error;
		}

		static Outcome written() {
			return new Outcome(true, null);
		}

		static Outcome unchanged() {
			return new Outcome(false, null);
		}

		static Outcome error(String reason) {
			return new Outcome(false, reason);
		}

		public boolean isWritten() {
			return written;
		}

		/** Why the copy was not applied; null when applied. */
		public String getError() {
			return error;
		}

		public boolean isApplied() {
			return error == null;
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof Outcome && ((Outcome) other).written == written
					&& Objects.equals(((Outcome) other).error, error);
		}

		@Override
		public int hashCode() {
			return Objects.hash(written, error);
		}
	}
}
