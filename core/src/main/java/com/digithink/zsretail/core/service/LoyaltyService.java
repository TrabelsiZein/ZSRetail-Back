package com.digithink.zsretail.core.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.dto.CreateLoyaltyMemberRequestDTO;
import com.digithink.zsretail.core.dto.LoyaltyConfigDTO;
import com.digithink.zsretail.core.dto.LoyaltyMemberDTO;
import com.digithink.zsretail.core.dto.LoyaltyMemberSearchDTO;
import com.digithink.zsretail.core.dto.LoyaltyProgramDTO;
import com.digithink.zsretail.core.dto.LoyaltyTransactionDTO;
import com.digithink.zsretail.core.exception.LoyaltyRedeemRefusal;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.LoyaltyEarningTier;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.LoyaltyTransaction;
import com.digithink.zsretail.core.model.MemberFunction;
import com.digithink.zsretail.core.model.MessageConsent;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.repository.LoyaltyTransactionRepository;
import com.digithink.zsretail.core.repository.MemberFunctionRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;

import lombok.extern.log4j.Log4j2;

@Service
@Log4j2
public class LoyaltyService {

	@Autowired
	private LoyaltyMemberRepository loyaltyMemberRepository;

	@Autowired
	private LoyaltyProgramRepository loyaltyProgramRepository;

	@Autowired
	private LoyaltyTransactionRepository loyaltyTransactionRepository;

	@Autowired
	private GeneralSetupRepository generalSetupRepository;

	@Autowired
	private CustomerRepository customerRepository;

	@Autowired
	private MemberFunctionRepository memberFunctionRepository;

	/**
	 * Head office plan, step 4 (shared loyalty): present on a head office and on a store whose loyalty is owned by its
	 * head office; null otherwise (loyalty LOCAL), and in the tests that build this service by hand.
	 */
	@Autowired(required = false)
	private LoyaltyNetworkHooks networkHooks;

	/**
	 * 3.6.0, loyalty rule C: the ticket's saved payments, read at the sale (pointsPaymentShare). Absent in the tests that
	 * build this service by hand: every ticket then earns on all of it, as before.
	 */
	@Autowired(required = false)
	private PaymentRepository paymentRepository;

	/**
	 * 3.6.0, loyalty rules A and B: the sale's saved lines, read at the sale only when a rule is off (LoyaltyEligibility).
	 * Absent in the tests that build this service by hand: every line then earns, as before.
	 */
	@Autowired(required = false)
	private SalesLineRepository salesLineRepository;

	/**
	 * 3.7.0, loyalty members step 2a: the check of a card number typed at the creation (always in the application; the
	 * tests that build this service by hand give one, InMemoryLoyalty, or type no card).
	 */
	@Autowired(required = false)
	private LoyaltyCardCheck cardCheck;

	// ───────────────────────────────────────────────────────────────
	// Configuration
	// ───────────────────────────────────────────────────────────────

	public boolean isLoyaltyEnabled() {
		return generalSetupRepository.findByCode("LOYALTY_ENABLED")
				.map(gs -> "true".equalsIgnoreCase(gs.getValeur()))
				.orElse(false);
	}

	public Optional<LoyaltyProgram> getActiveProgram() {
		return loyaltyProgramRepository.findCurrentActivePrograms(LocalDate.now()).stream().findFirst();
	}

	public LoyaltyConfigDTO getLoyaltyConfig() {
		boolean enabled = isLoyaltyEnabled();
		Optional<LoyaltyProgram> programOpt = getActiveProgram();

		LoyaltyConfigDTO.LoyaltyProgramDTO programDTO = null;
		if (programOpt.isPresent()) {
			LoyaltyProgram p = programOpt.get();
			programDTO = new LoyaltyConfigDTO.LoyaltyProgramDTO(
					p.getId(), p.getProgramCode(), p.getName(), p.getDescription(),
					p.getStartDate() != null ? p.getStartDate().toString() : null,
					p.getEndDate() != null ? p.getEndDate().toString() : null,
					p.getPointsPerDinar(), p.getPointValueMillimes(),
					p.getMinimumRedemptionPoints(), p.getMaximumRedemptionPercentage(),
					p.getPointsExpiryDays(), sortedTierCopies(p), // 3.1.1: the till's preview of the points earned
					p.getFirstConversionMinBalance(), // 3.6.0, rule D
					p.getPromotionLinesEarnPoints(), p.getClearanceLinesEarnPoints(), // 3.6.0, rules A and B
					LoyaltyLevels.enabled(p), LoyaltyLevels.validityMonths(p), LoyaltyLevels.sorted(p), // 3.8.0, levels
					text(p.getRedemptionSuspendedFrom()), text(p.getRedemptionSuspendedTo()), // 3.10.0
					redemptionSuspended(p, LocalDate.now()),
					Boolean.TRUE.equals(p.getCardNumberAutomatic())); // 3.11.0
		}

		return new LoyaltyConfigDTO(enabled, programDTO);
	}

	// ───────────────────────────────────────────────────────────────
	// Member Management
	// ───────────────────────────────────────────────────────────────

	/** 3.7.0 (loyalty members step 1): the most members the POS search answers (it says when there are more). */
	public static final int SEARCH_LIMIT = 50;

	/**
	 * The POS member search. Active members only; 3.5.0: the spaces typed between two words count as one ("Test  Tombola").
	 * 3.7.0 (loyalty members step 1): a text that is an active member's whole card number (typed or scanned, any case)
	 * answers that member alone, read on the card's unique index (exactCard); otherwise the search on the card, the names
	 * and the phone, at most {@value #SEARCH_LIMIT} members, oldest first, truncated when more hold the text.
	 */
	public LoyaltyMemberSearchDTO searchMembers(String query) {
		String text = query == null ? "" : query.trim();
		Optional<LoyaltyMember> card = exactCard(text);
		if (card.isPresent() && Boolean.TRUE.equals(card.get().getActive())) {
			return LoyaltyMemberSearchDTO.card(toMemberDTO(card.get()), SEARCH_LIMIT);
		}
		List<LoyaltyMember> members = loyaltyMemberRepository.searchMembers(text.replaceAll("\\s+", " "),
				PageRequest.of(0, SEARCH_LIMIT + 1));
		boolean truncated = members.size() > SEARCH_LIMIT;
		return LoyaltyMemberSearchDTO.found(members.stream().limit(SEARCH_LIMIT).map(this::toMemberDTO)
				.collect(Collectors.toList()), truncated, SEARCH_LIMIT);
	}

	/** 3.7.0: the member whose card number is this text, trimmed (blank: none). Any case in SQL Server (the index's). */
	private Optional<LoyaltyMember> exactCard(String text) {
		return text == null || text.trim().isEmpty() ? Optional.empty()
				: loyaltyMemberRepository.findByCardNumber(text.trim());
	}

	public Optional<LoyaltyMemberDTO> getMemberByCardNumber(String cardNumber) {
		return loyaltyMemberRepository.findByCardNumber(cardNumber)
				.map(this::toMemberDTO);
	}

	public Optional<LoyaltyMemberDTO> getMemberById(Long id) {
		return loyaltyMemberRepository.findById(id)
				.map(this::toMemberDTO);
	}

	/**
	 * 3.3.0, communication step 5: the members page with its consent filter, true or false (null: every member, as
	 * {@link #getMembersPage(String, Pageable)}). 3.7.0 (loyalty members step 1): a search that is a member's whole card
	 * number (typed or scanned) answers that member alone, active or not, read on the card's index, when the consent
	 * filter keeps it; otherwise the search of before.
	 */
	public Page<LoyaltyMemberDTO> getMembersPage(String search, Boolean consent, Pageable pageable) {
		Optional<LoyaltyMember> card = exactCard(search)
				.filter(m -> consent == null || consent.equals(Boolean.TRUE.equals(m.getMessageConsent())));
		if (card.isPresent()) {
			List<LoyaltyMemberDTO> content = pageable.getPageNumber() == 0
					? java.util.Collections.singletonList(toMemberDTO(card.get()))
					: java.util.Collections.emptyList();
			return new PageImpl<>(content, pageable, 1);
		}
		if (consent == null) {
			return getMembersPage(search, pageable);
		}
		Page<LoyaltyMember> page = loyaltyMemberRepository.findAllBySearchTermAndConsent(search != null ? search : "",
				consent, pageable);
		return new PageImpl<>(page.getContent().stream().map(this::toMemberDTO).collect(Collectors.toList()), pageable,
				page.getTotalElements());
	}

	/**
	 * 3.8.0, loyalty member levels F2: the Members page with a level filter: one level's name ({@code level}, case
	 * ignored for a whole card number; on SQL Server the column's collation), or the members without a level
	 * ({@code noLevel}); neither, the page of before. A whole card number answers its member alone when the filters keep
	 * it, as without a level filter.
	 */
	public Page<LoyaltyMemberDTO> getMembersPage(String search, Boolean consent, String level, boolean noLevel,
			Pageable pageable) {
		return getMembersPage(search, consent, level, noLevel, null, pageable);
	}

	/**
	 * 3.8.0, F3: {@link #getMembersPage(String, Boolean, String, boolean, Pageable)} and the card's state: {@code active}
	 * true the active cards, false the others (false or null), null every card. The page's "Actifs / Inactifs" was a
	 * filter of the page already read (its total and its pages wrong); filtered in the query now, with the others.
	 */
	public Page<LoyaltyMemberDTO> getMembersPage(String search, Boolean consent, String level, boolean noLevel,
			Boolean active, Pageable pageable) {
		String name = level == null || level.trim().isEmpty() ? null : level.trim();
		if (name == null && !noLevel && active == null) {
			return getMembersPage(search, consent, pageable);
		}
		Optional<LoyaltyMember> card = exactCard(search)
				.filter(m -> active == null || active.equals(Boolean.TRUE.equals(m.getActive())))
				.filter(m -> consent == null || consent.equals(Boolean.TRUE.equals(m.getMessageConsent())))
				.filter(m -> noLevel ? m.getLevelName() == null || m.getLevelName().isEmpty()
						: name == null || name.equalsIgnoreCase(m.getLevelName()));
		if (card.isPresent()) {
			List<LoyaltyMemberDTO> content = pageable.getPageNumber() == 0
					? java.util.Collections.singletonList(toMemberDTO(card.get()))
					: java.util.Collections.emptyList();
			return new PageImpl<>(content, pageable, 1);
		}
		Page<LoyaltyMember> page = loyaltyMemberRepository.findAll(
				com.digithink.zsretail.core.repository.LoyaltyMemberSpecs.page(search, consent, name, noLevel, active),
				pageable);
		return new PageImpl<>(page.getContent().stream().map(this::toMemberDTO).collect(Collectors.toList()), pageable,
				page.getTotalElements());
	}

	/**
	 * 3.8.0, loyalty member levels F2: the active programme's levels by starting points while they are on; null when off
	 * or no programme is active (the Members page then shows nothing of the levels).
	 */
	public List<String> activeLevelNames() {
		LoyaltyProgram program = getActiveProgram().orElse(null);
		if (!LoyaltyLevels.enabled(program)) {
			return null;
		}
		return LoyaltyLevels.sorted(program).stream().map(LoyaltyProgramLevel::getName).collect(Collectors.toList());
	}

	/**
	 * 3.8.0, loyalty member levels F2: the members (active or not) per level, read in one query: each level of
	 * {@code names} in that order (0 when none), then a name no longer in the list (a member not reclassified yet), then
	 * the members without a level (name null) when there are some. Names compared ignoring case, as the levels' rules.
	 */
	public List<com.digithink.zsretail.core.dto.LoyaltyLevelCountDTO> levelCounts(List<String> names) {
		java.util.Map<String, long[]> byName = new java.util.LinkedHashMap<>();
		java.util.Map<String, String> shown = new java.util.HashMap<>();
		for (String n : names) {
			byName.put(n.toLowerCase(java.util.Locale.ROOT), new long[1]);
			shown.put(n.toLowerCase(java.util.Locale.ROOT), n);
		}
		long none = 0;
		for (Object[] row : loyaltyMemberRepository.countByLevel()) {
			String name = (String) row[0];
			long count = ((Number) row[1]).longValue();
			if (name == null || name.trim().isEmpty()) {
				none += count;
				continue;
			}
			String key = name.toLowerCase(java.util.Locale.ROOT);
			shown.putIfAbsent(key, name);
			byName.computeIfAbsent(key, k -> new long[1])[0] += count;
		}
		List<com.digithink.zsretail.core.dto.LoyaltyLevelCountDTO> counts = new ArrayList<>();
		byName.forEach((key, count) -> counts.add(new com.digithink.zsretail.core.dto.LoyaltyLevelCountDTO(
				shown.get(key), count[0], names.stream().anyMatch(n -> n.equalsIgnoreCase(shown.get(key))))));
		if (none > 0) {
			counts.add(new com.digithink.zsretail.core.dto.LoyaltyLevelCountDTO(null, none, false));
		}
		return counts;
	}

	/** 3.3.0, communication step 5: how many members accept to receive messages. */
	public long countMembersWithConsent() {
		return loyaltyMemberRepository.countByMessageConsentTrue();
	}

	public Page<LoyaltyMemberDTO> getMembersPage(String search, Pageable pageable) {
		Page<LoyaltyMember> page = loyaltyMemberRepository.findAllBySearchTerm(
				search != null ? search : "", pageable);
		List<LoyaltyMemberDTO> dtos = page.getContent().stream()
				.map(this::toMemberDTO)
				.collect(Collectors.toList());
		return new PageImpl<>(dtos, pageable, page.getTotalElements());
	}

	/**
	 * 2.2.2: the member's function asked: required only when at least one active function exists (active not false, as
	 * the screens list them), refused when unknown; null when none is asked and no active function exists (the member
	 * is then saved without one). A database with functions behaves as before.
	 */
	public MemberFunction memberFunctionFor(Long memberFunctionId) {
		if (memberFunctionId == null) {
			if (memberFunctionRepository.countActive() > 0) {
				throw new IllegalArgumentException("La fonction du membre est obligatoire");
			}
			return null;
		}
		return memberFunctionRepository.findById(memberFunctionId)
				.orElseThrow(() -> new IllegalArgumentException("Fonction du membre introuvable: " + memberFunctionId));
	}

	@Transactional
	public LoyaltyMemberDTO createMember(CreateLoyaltyMemberRequestDTO request) {
		MemberFunction memberFunction = memberFunctionFor(request.getMemberFunctionId());

		String phone = validatePhone(request.getPhone(), null);

		// 3.7.0, loyalty members step 2a: a card typed or scanned is checked and kept as typed; none, made as before
		String typed = LoyaltyCardCheck.normalise(request.getCardNumber());
		// 3.11.0: none may be typed when the programme's numbers are automatic. Here and not in LoyaltyCardCheck, which the
		// Excel import and the head office's reception of a store's member share: both keep their numbers
		if (typed != null && getActiveProgram().map(LoyaltyProgram::getCardNumberAutomatic).orElse(false)) {
			throw new LoyaltyCardException(LoyaltyCardRefusal.automatic(typed));
		}
		if (typed != null) {
			cardCheck().require(typed);
		}

		LoyaltyMember member = new LoyaltyMember();
		member.setCardNumber(typed != null ? typed : generateCardNumber());
		member.setFirstName(request.getFirstName());
		member.setLastName(request.getLastName());
		member.setPhone(phone);
		member.setEmail(request.getEmail());
		member.setMemberFunction(memberFunction);
		member.setActive(true);
		member.setCreatedBy("System");
		member.setUpdatedBy("System");
		// 3.3.0, communication step 5: the tick of the enrolment (null: not shown, no consent)
		MessageConsent.apply(member, request.getMessageConsent(), MessageConsent.currentUser(), LocalDateTime.now());

		if (request.getBirthDate() != null && !request.getBirthDate().isBlank()) {
			try {
				member.setBirthDate(LocalDate.parse(request.getBirthDate(), DateTimeFormatter.ISO_LOCAL_DATE));
			} catch (Exception e) {
				log.warn("Could not parse birth date: {}", request.getBirthDate());
			}
		}

		if (request.getCustomerId() != null) {
			customerRepository.findById(request.getCustomerId())
					.ifPresent(member::setCustomer);
		}

		// 3.8.0, levels: enrolled while the active programme's levels are on, the level that starts at 0
		LoyaltyProgram active = getActiveProgram().orElse(null);
		if (LoyaltyLevels.enabled(active)) {
			member.setLevelName(LoyaltyLevels.levelFor(active.getLevels(), 0));
		}

		if (networkHooks != null) {
			networkHooks.beforeMemberCreated(member);
		}
		member = loyaltyMemberRepository.save(member);
		if (networkHooks != null) {
			networkHooks.afterMemberSaved(member, true);
		}
		log.info("Created loyalty member: {}", member.getCardNumber());
		return toMemberDTO(member);
	}

	@Transactional
	public LoyaltyMemberDTO updateMember(Long id, CreateLoyaltyMemberRequestDTO request) {
		LoyaltyMember member = loyaltyMemberRepository.findById(id)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty member not found: " + id));
		requireSameCard(member, request.getCardNumber()); // 3.7.0: the card never changes

		MemberFunction memberFunction = memberFunctionFor(request.getMemberFunctionId());

		// The phone rules run only when the number changes, so a member saved before them
		// (shared or 7-digit number) can still be edited without retyping it.
		String phone = normalizePhone(request.getPhone());
		if (!phone.equals(member.getPhone())) {
			phone = validatePhone(request.getPhone(), member.getId());
		}

		member.setFirstName(request.getFirstName());
		member.setLastName(request.getLastName());
		member.setPhone(phone);
		member.setEmail(request.getEmail());
		if (memberFunction != null) { // 2.2.2: none asked and none active: the member keeps the one it has (if any)
			member.setMemberFunction(memberFunction);
		}
		member.setUpdatedBy("System");
		// 3.3.0, communication step 5: the tick of the form; null (not shown) leaves the consent as it is
		MessageConsent.apply(member, request.getMessageConsent(), MessageConsent.currentUser(), LocalDateTime.now());

		if (request.getBirthDate() != null && !request.getBirthDate().isBlank()) {
			try {
				member.setBirthDate(LocalDate.parse(request.getBirthDate(), DateTimeFormatter.ISO_LOCAL_DATE));
			} catch (Exception e) {
				log.warn("Could not parse birth date: {}", request.getBirthDate());
			}
		} else {
			member.setBirthDate(null);
		}

		if (request.getCustomerId() != null) {
			Customer customer = customerRepository.findById(request.getCustomerId()).orElse(null);
			member.setCustomer(customer);
		} else {
			member.setCustomer(null);
		}

		member = loyaltyMemberRepository.save(member);
		if (networkHooks != null) {
			networkHooks.afterMemberSaved(member, false);
		}
		return toMemberDTO(member);
	}

	@Transactional
	public LoyaltyMemberDTO toggleMemberActive(Long id) {
		LoyaltyMember member = loyaltyMemberRepository.findById(id)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty member not found: " + id));
		member.setActive(!Boolean.TRUE.equals(member.getActive()));
		member.setUpdatedBy("System");
		member = loyaltyMemberRepository.save(member);
		if (networkHooks != null) {
			networkHooks.afterMemberSaved(member, false);
		}
		return toMemberDTO(member);
	}

	@Transactional
	public LoyaltyMemberDTO linkCustomer(Long memberId, Long customerId) {
		LoyaltyMember member = loyaltyMemberRepository.findById(memberId)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty member not found: " + memberId));

		if (customerId != null) {
			Customer customer = customerRepository.findById(customerId)
					.orElseThrow(() -> new IllegalArgumentException("Customer not found: " + customerId));
			member.setCustomer(customer);
		} else {
			member.setCustomer(null);
		}
		member.setUpdatedBy("System");
		member = loyaltyMemberRepository.save(member);
		if (networkHooks != null) {
			networkHooks.afterMemberSaved(member, false);
		}
		return toMemberDTO(member);
	}

	// ───────────────────────────────────────────────────────────────
	// Points Operations
	// ───────────────────────────────────────────────────────────────

	/**
	 * Earn points after a completed sale, with no fiscal stamp to exclude.
	 * See {@link #earnPoints(Long, SalesHeader, CashierSession, double)}.
	 */
	@Transactional
	public int earnPoints(Long memberId, SalesHeader salesHeader, CashierSession cashierSession) {
		return earnPoints(memberId, salesHeader, cashierSession, 0.0);
	}

	/**
	 * Earn points after a completed sale.
	 * Flat program (no tiers): points = floor(totalAmountTND × pointsPerDinar), unchanged.
	 * Tiered program: amount = total minus the fiscal stamp; the rate of the tier the
	 * amount is strictly above applies to the whole ticket; points = floor(amount × rate).
	 * 3.6.0, loyalty step 3: the goods money earned on (the total less the stamp) is written on the ticket
	 * (loyaltyEarnBase), saved by the caller, for the ticket's returns.
	 * 3.6.0, loyalty rule C: the amount is the share paid with methods that give points ({@link #pointsPaymentShare});
	 * the tier is chosen on it; 0 points: no EARNED row. A later change of a payment's method does not recalculate.
	 * 3.6.0, loyalty rules A and B: with a rule off, the lines that earn nothing are marked (LoyaltyEligibility) and the
	 * amount is also times the share of the goods TTC that earns (the eligible lines; the ticket discount and the points
	 * spent reduce them as they reduce the whole ticket); a flat programme counts the stamp in the same share. Every line
	 * earning: exactly the amount of before.
	 */
	@Transactional
	public int earnPoints(Long memberId, SalesHeader salesHeader, CashierSession cashierSession,
			double taxStampAmount) {
		if (!isLoyaltyEnabled()) return 0;

		LoyaltyMember member = loyaltyMemberRepository.findById(memberId)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty member not found: " + memberId));

		if (!Boolean.TRUE.equals(member.getActive())) {
			log.warn("Skipping earn points for inactive member: {}", member.getCardNumber());
			return 0;
		}

		LoyaltyProgram program = getActiveProgram().orElse(null);
		if (program == null) {
			log.warn("No active loyalty program found, skipping earnPoints");
			return 0;
		}

		double saleAmount = salesHeader.getTotalAmount() != null ? salesHeader.getTotalAmount() : 0.0;
		// 3.6.0, loyalty step 3: the goods money the points are earned on (the total less the stamp), kept on the
		// ticket for its returns. Rule C (step 4): times the share paid with methods that give points; exactly the
		// amount of before when every method gives points (share 1)
		double paymentShare = pointsPaymentShare(salesHeader);
		// Rules A and B: the share of the goods that earns (1 when every line earns: share = paymentShare exactly)
		double eligibleRatio = eligibleRatio(program, salesHeader);
		double share = eligibleRatio >= 1.0 ? paymentShare : paymentShare * eligibleRatio;
		double goodsMoney = roundToMillimes(Math.max(0.0, saleAmount - Math.max(0.0, taxStampAmount)));
		double earnBase = share >= 1.0 ? goodsMoney : roundToMillimes(goodsMoney * share);
		salesHeader.setLoyaltyEarnBase(earnBase);
		int earnedPoints;
		Double tierRate = null;
		if (sortedTierCopies(program).isEmpty()) {
			// Flat program: base amount and formula unchanged (the stamp included); rules C, A, B: the share of that total
			earnedPoints = share >= 1.0 ? (int) Math.floor(saleAmount * program.getPointsPerDinar())
					: (int) Math.floor(roundToMillimes(saleAmount * share) * program.getPointsPerDinar() + 1e-9);
		} else {
			tierRate = resolvePointsPerDinar(program, earnBase);
			// The epsilon only absorbs binary rounding (524.9999999999 must count as 525)
			earnedPoints = (int) Math.floor(earnBase * tierRate + 1e-9);
		}

		if (earnedPoints <= 0) return 0;

		int balanceBefore = member.getLoyaltyPoints();
		int balanceAfter = balanceBefore + earnedPoints;

		member.setLoyaltyPoints(balanceAfter);
		member.setTotalPointsEarned(member.getTotalPointsEarned() + earnedPoints);
		member.setUpdatedBy("System");
		applyLevel(program, member, balanceBefore, true); // 3.8.0, levels: a sale that moved points
		loyaltyMemberRepository.save(member);

		LoyaltyTransaction tx = new LoyaltyTransaction();
		tx.setLoyaltyMember(member);
		tx.setLoyaltyProgram(program);
		tx.setSalesHeader(salesHeader);
		tx.setCashierSession(cashierSession);
		tx.setType(LoyaltyTransactionType.EARNED);
		tx.setPoints(earnedPoints);
		tx.setBalanceBefore(balanceBefore);
		tx.setBalanceAfter(balanceAfter);
		String description = "Points earned from sale #" + salesHeader.getSalesNumber();
		if (tierRate != null) {
			description += " (" + formatRate(tierRate) + " pts/TND)";
		}
		if (eligibleRatio < 1.0) { // 3.6.0, loyalty rules A and B
			description += " (" + Math.round(eligibleRatio * 100.0) + "% of the goods earning points)";
		}
		if (paymentShare < 1.0) { // 3.6.0, loyalty rule C
			description += " (" + Math.round(paymentShare * 100.0) + "% paid with methods giving points)";
		}
		tx.setDescription(description);
		tx.setCreatedBy("System");

		if (program.getPointsExpiryDays() != null) {
			tx.setExpiryDate(LocalDate.now().plusDays(program.getPointsExpiryDays()));
		}

		loyaltyTransactionRepository.save(tx);
		log.info("Earned {} points for member {} from sale {}", earnedPoints, member.getCardNumber(), salesHeader.getSalesNumber());
		return earnedPoints;
	}

	/**
	 * 3.6.0, loyalty rules A and B (ZEN): with a rule off, marks the sale's lines that earn nothing (saved here) and gives
	 * the share of its goods TTC that earns; exactly 1, without reading a line, when both rules are on, without the line
	 * table (hand-built tests) and for an unsaved ticket.
	 */
	double eligibleRatio(LoyaltyProgram program, SalesHeader salesHeader) {
		if (LoyaltyEligibility.everyLineEarns(program) || salesLineRepository == null || salesHeader == null
				|| salesHeader.getId() == null) {
			return 1.0;
		}
		LoyaltyEligibility.Result result = LoyaltyEligibility.mark(program, salesHeader,
				salesLineRepository.findBySalesHeader(salesHeader));
		for (SalesLine line : result.marked()) {
			salesLineRepository.save(line);
		}
		return result.ratio();
	}

	/**
	 * 3.6.0, loyalty rule C (ZEN): the share of the ticket paid with methods that give points
	 * ({@link PaymentMethod#getGivesLoyaltyPoints()}, null is yes), from its saved payments, never from the till:
	 * (payments with such methods − the change when cash is one of them) / (all payments − the change), between 0 and 1.
	 * The change is given back from cash only (SalesHeaderService.changeAmount). Cancelled and refunded payments do not
	 * count. Exactly 1 when every payment's method gives points, without payments and without the payment table (a sale
	 * as before). Points spent are not a payment: they already lower the total. 3.7.0, exchange part 1b: the payment made
	 * with an exchange's own voucher (Payment.exchangeCredit) always gives points, whatever its method's flag.
	 */
	double pointsPaymentShare(SalesHeader salesHeader) {
		if (paymentRepository == null || salesHeader == null || salesHeader.getId() == null) return 1.0;
		List<Payment> payments = paymentRepository.findBySalesHeader(salesHeader);
		if (payments == null || payments.isEmpty()) return 1.0;
		double paid = 0.0;
		double eligible = 0.0;
		boolean cashGivesPoints = false;
		boolean every = true;
		for (Payment payment : payments) {
			if (payment == null || payment.getStatus() == TransactionStatus.CANCELLED
					|| payment.getStatus() == TransactionStatus.REFUNDED) {
				continue;
			}
			double amount = payment.getTotalAmount() == null ? 0.0 : Math.max(0.0, payment.getTotalAmount());
			PaymentMethod method = payment.getPaymentMethod();
			paid += amount;
			if (method == null || Boolean.TRUE.equals(payment.getExchangeCredit())
					|| !Boolean.FALSE.equals(method.getGivesLoyaltyPoints())) {
				eligible += amount;
				cashGivesPoints |= method != null && method.getType() == PaymentMethodType.CLIENT_ESPECES;
			} else {
				every = false;
			}
		}
		if (every) return 1.0;
		double change = salesHeader.getChangeAmount() == null ? 0.0 : Math.max(0.0, salesHeader.getChangeAmount());
		double net = paid - change;
		if (net <= 0.0) return 1.0; // nothing paid: nothing to share (and nothing earned)
		double share = (eligible - (cashGivesPoints ? change : 0.0)) / net;
		return Math.max(0.0, Math.min(1.0, share));
	}

	/**
	 * Redeem points at payment time, for a ticket without fiscal stamp.
	 * See {@link #redeemPoints(Long, int, SalesHeader, CashierSession, double)}.
	 */
	@Transactional
	public double redeemPoints(Long memberId, int pointsToRedeem, SalesHeader salesHeader, CashierSession cashierSession) {
		return redeemPoints(memberId, pointsToRedeem, salesHeader, cashierSession, 0.0);
	}

	/**
	 * Redeem points at payment time.
	 * Validates the member has enough points and redemption is within program limits.
	 * The maximum percentage applies to the ticket amount after other discounts and before
	 * points, fiscal stamp excluded (points never pay the stamp): the same base as the POS.
	 */
	@Transactional
	public double redeemPoints(Long memberId, int pointsToRedeem, SalesHeader salesHeader, CashierSession cashierSession,
			double taxStampAmount) {
		return redeemPoints(memberId, pointsToRedeem, salesHeader, cashierSession, taxStampAmount, null);
	}

	/**
	 * 3.11.0: the same with {@code goodsAmount}, what points may pay, worked out by the caller from the ticket's own lines
	 * (after the other discounts, before points, the stamp apart), so that a total sent by the till cannot raise the limit;
	 * null: the total sent plus the deduction, less the stamp, as before. At 100 % one last point is taken when that amount
	 * is no whole number of points, and the deduction is then the amount itself: 12.990 at 50 millimes a point is 260
	 * points, 12.990 deducted (the till's rule: loyalty-amount.js, pointsForTicket).
	 * @return the amount deducted
	 */
	@Transactional
	public double redeemPoints(Long memberId, int pointsToRedeem, SalesHeader salesHeader, CashierSession cashierSession,
			double taxStampAmount, Double goodsAmount) {
		if (!isLoyaltyEnabled() || pointsToRedeem <= 0) return 0.0;

		LoyaltyMember member = loyaltyMemberRepository.findById(memberId)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty member not found: " + memberId));

		if (networkHooks != null) {
			networkHooks.beforeRedeem(member, pointsToRedeem); // step 5: a store may need a fresh balance
		}

		LoyaltyProgram program = getActiveProgram()
				.orElseThrow(() -> new IllegalStateException("No active loyalty program found"));

		if (redemptionSuspended(program, LocalDate.now())) { // 3.10.0: no use of points on these days; off with empty dates
			throw LoyaltyRedeemRefusal.suspended(program.getRedemptionSuspendedFrom(), program.getRedemptionSuspendedTo());
		}

		checkFirstConversion(program, member); // 3.6.0, rule D; then the rules of before, unchanged

		if (member.getLoyaltyPoints() < pointsToRedeem) {
			throw new IllegalArgumentException(
					"Insufficient points: member has " + member.getLoyaltyPoints() + " but " + pointsToRedeem + " requested");
		}

		if (pointsToRedeem < program.getMinimumRedemptionPoints()) {
			throw new IllegalArgumentException(
					"Minimum redemption is " + program.getMinimumRedemptionPoints() + " points");
		}

		double deductionTND = (pointsToRedeem * program.getPointValueMillimes()) / 1000.0;

		// Validate against maximum redemption percentage. Without the goods amount: the POS sends the ticket total already
		// net of this deduction, so the limit applies to that total plus the deduction, minus the stamp.
		if (goodsAmount != null || salesHeader.getTotalAmount() != null) {
			double amountBeforePoints = goodsAmount != null ? roundToMillimes(Math.max(0.0, goodsAmount))
					: salesHeader.getTotalAmount() + deductionTND - Math.max(0.0, taxStampAmount);
			double maxDeduction = amountBeforePoints * (program.getMaximumRedemptionPercentage() / 100.0);
			// 3.11.0: at 100 %, the last point may be worth more than what is left; never one point after it
			boolean lastPoint = goodsAmount != null && program.getMaximumRedemptionPercentage() >= 100.0
					&& deductionTND - program.getPointValueMillimes() / 1000.0 < amountBeforePoints - 0.0005;
			if (deductionTND > maxDeduction + 0.0005 && !lastPoint) { // half-millime tolerance for binary rounding
				throw new IllegalArgumentException(
						"Redemption exceeds maximum allowed (" + program.getMaximumRedemptionPercentage() + "% of sale total)");
			}
			if (goodsAmount != null) {
				deductionTND = Math.min(deductionTND, amountBeforePoints);
			}
		}

		int balanceBefore = member.getLoyaltyPoints();
		int balanceAfter = balanceBefore - pointsToRedeem;

		member.setLoyaltyPoints(balanceAfter);
		member.setTotalPointsRedeemed(member.getTotalPointsRedeemed() + pointsToRedeem);
		if (member.getFirstConversionAt() == null) {
			member.setFirstConversionAt(LocalDateTime.now()); // 3.6.0, rule D: never cleared, a return included
		}
		member.setUpdatedBy("System");
		applyLevel(program, member, balanceBefore, true); // 3.8.0, levels: a sale that moved points
		loyaltyMemberRepository.save(member);

		LoyaltyTransaction tx = new LoyaltyTransaction();
		tx.setLoyaltyMember(member);
		tx.setLoyaltyProgram(program);
		tx.setSalesHeader(salesHeader);
		tx.setCashierSession(cashierSession);
		tx.setType(LoyaltyTransactionType.REDEEMED);
		tx.setPoints(pointsToRedeem);
		tx.setBalanceBefore(balanceBefore);
		tx.setBalanceAfter(balanceAfter);
		tx.setDescription("Points redeemed on sale #" + salesHeader.getSalesNumber() + " (= " + String.format("%.3f", deductionTND) + " TND)");
		tx.setCreatedBy("System");
		loyaltyTransactionRepository.save(tx);

		log.info("Redeemed {} points ({} TND) for member {} on sale {}", pointsToRedeem, deductionTND, member.getCardNumber(), salesHeader.getSalesNumber());
		return deductionTND;
	}

	/** 3.10.0: whether the programme suspends the use of points that day: from the first day to the last, both included. */
	static boolean redemptionSuspended(LoyaltyProgram program, LocalDate day) {
		LocalDate from = program.getRedemptionSuspendedFrom();
		LocalDate to = program.getRedemptionSuspendedTo();
		return from != null && to != null && !day.isBefore(from) && !day.isAfter(to);
	}

	/** 3.10.0: both days or neither, the last not before the first; a request error (400) otherwise. */
	private static void checkRedemptionSuspension(LoyaltyProgram program) {
		LocalDate from = program.getRedemptionSuspendedFrom();
		LocalDate to = program.getRedemptionSuspendedTo();
		if ((from == null) != (to == null)) {
			throw new IllegalArgumentException("The suspension of the use of points needs its first and its last day, or neither");
		}
		if (from != null && to.isBefore(from)) {
			throw new IllegalArgumentException("The last day of the suspension of the use of points is before the first");
		}
	}

	private static String text(LocalDate day) {
		return day == null ? null : day.toString();
	}

	/**
	 * 3.6.0, loyalty rule D: a member who has never converted points cannot convert until the balance reaches the
	 * programme's minimum balance for the first conversion (null or 0: off). "Never converted": no firstConversionAt and
	 * no REDEEMED row here (the row is read only when the rule could refuse: a database whose backfill script was not run
	 * keeps the behaviour of before for its converted members). Once converted, only minimumRedemptionPoints applies.
	 */
	private void checkFirstConversion(LoyaltyProgram program, LoyaltyMember member) {
		int minBalance = program.getFirstConversionMinBalance() == null ? 0 : program.getFirstConversionMinBalance();
		int balance = member.getLoyaltyPoints() == null ? 0 : member.getLoyaltyPoints();
		if (minBalance <= 0 || balance >= minBalance || member.getFirstConversionAt() != null) {
			return;
		}
		if (loyaltyTransactionRepository.existsByLoyaltyMemberAndType(member, LoyaltyTransactionType.REDEEMED)) {
			return;
		}
		throw LoyaltyRedeemRefusal.firstConversionBalance(minBalance, balance);
	}

	/**
	 * Adjusts the member's points after a full or partial return of a sale. Cumulative over every
	 * return of the same ticket, so nothing is ever given back or removed twice:
	 * 1) points converted on the sale are given back in proportion to the goods returned so far
	 *    (an ADJUSTED row linked to the sale and the return, shown as "+" in the history);
	 * 2) points earned by the sale are recalculated with the sale's program on the money kept for
	 *    the goods not returned, and only the difference is removed (REVERSED row).
	 *
	 * @param goodsGross    goods TTC of the original ticket before header discount, fiscal stamp excluded
	 * @param returnedGross goods TTC returned so far on this ticket, this return included
	 * @param stampAmount   the original ticket's fiscal stamp amount (0 if none)
	 */
	@Transactional
	public void applyReturn(Long memberId, SalesHeader originalSale, ReturnHeader returnHeader,
			double goodsGross, double returnedGross, double stampAmount) {
		applyReturn(memberId, originalSale, returnHeader, goodsGross, returnedGross, stampAmount, null, null);
	}

	/**
	 * 3.6.0, loyalty rules A and B: the same for a ticket with lines that earned no points ({@code eligibleGross} the goods
	 * TTC of the lines that earned, {@code returnedEligibleGross} what was returned of them so far, this return included):
	 * the points removed follow the share returned of the lines that earned (returning a line that earned nothing removes
	 * nothing); the converted points given back still follow the share of all the goods. Null: every line earned (the
	 * 6-argument form).
	 */
	@Transactional
	public void applyReturn(Long memberId, SalesHeader originalSale, ReturnHeader returnHeader,
			double goodsGross, double returnedGross, double stampAmount, Double eligibleGross,
			Double returnedEligibleGross) {
		applyReturn(memberId, originalSale, returnHeader, goodsGross, returnedGross, stampAmount, eligibleGross,
				returnedEligibleGross, PointsElsewhere.NONE);
	}

	/**
	 * 3.7.0, exchange part 2e: the same in the store that sold the ticket when other stores of the network gave some of it
	 * back meanwhile. The caller counts their goods in {@code returnedGross} (and {@code returnedEligibleGross});
	 * {@code elsewhere} is what their returns already took of the ticket's points, counted with this store's own rows, so
	 * that the cumulative difference never removes or gives back the same points twice.
	 */
	@Transactional
	public void applyReturn(Long memberId, SalesHeader originalSale, ReturnHeader returnHeader,
			double goodsGross, double returnedGross, double stampAmount, Double eligibleGross,
			Double returnedEligibleGross, PointsElsewhere elsewhere) {
		if (!isLoyaltyEnabled()) return;

		LoyaltyMember member = loyaltyMemberRepository.findById(memberId)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty member not found: " + memberId));
		PointsElsewhere others = elsewhere == null ? PointsElsewhere.NONE : elsewhere;

		List<LoyaltyTransaction> redeemedTxs = loyaltyTransactionRepository
				.findByLoyaltyMemberAndSalesHeaderAndType(member, originalSale, LoyaltyTransactionType.REDEEMED);
		// Manual adjustments are never linked to a sale, so ADJUSTED rows on the sale are give-backs
		int alreadyGivenBack = sumPoints(loyaltyTransactionRepository
				.findByLoyaltyMemberAndSalesHeaderAndType(member, originalSale, LoyaltyTransactionType.ADJUSTED))
				+ others.givenBack;
		List<LoyaltyTransaction> earnedTxs = loyaltyTransactionRepository
				.findByLoyaltyMemberAndSalesHeaderAndType(member, originalSale, LoyaltyTransactionType.EARNED);
		int earned = sumPoints(earnedTxs);
		int alreadyReversed = earned <= 0 ? 0 : sumPoints(loyaltyTransactionRepository
				.findByLoyaltyMemberAndSalesHeaderAndType(member, originalSale, LoyaltyTransactionType.REVERSED))
				+ others.reversed;
		TicketPoints points = new TicketPoints(originalSale, originalSale.getSalesNumber(),
				redeemedTxs.isEmpty() ? null : redeemedTxs.get(0).getLoyaltyProgram(), sumPoints(redeemedTxs),
				alreadyGivenBack, earnedTxs.isEmpty() ? null : earnedTxs.get(0).getLoyaltyProgram(), earned, alreadyReversed,
				originalSale);
		reverse(member, points, returnHeader, goodsGross, returnedGross, stampAmount, eligibleGross,
				returnedEligibleGross, "");
	}

	/**
	 * 3.7.0, exchange part 2e: the return here of a ticket sold by another store of the network (not in this database),
	 * with the same rules as {@link #applyReturn}: {@code sale} carries the ticket's points as the head office answered
	 * them and what the earlier returns of the ticket took (every store); {@code program} the programme the points were
	 * earned with (the store's copy of it). The rows written link this store's return and no sale (the sale is the other
	 * store's): the job LOYALTY_PUSH sends them up with the ticket's number. Loyalty off: nothing, {0, 0}.
	 *
	 * @return {points given back, points removed} by this return
	 */
	@Transactional
	public int[] applyForeignReturn(Long memberId, ForeignSale sale, LoyaltyProgram program, ReturnHeader returnHeader,
			double goodsGross, double returnedGross, double stampAmount, Double eligibleGross,
			Double returnedEligibleGross) {
		if (!isLoyaltyEnabled()) return new int[] { 0, 0 };
		LoyaltyMember member = loyaltyMemberRepository.findById(memberId)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty member not found: " + memberId));
		// The rules read the earn base and the total of the ticket: a ticket of another store, never saved here
		SalesHeader figures = new SalesHeader();
		figures.setTotalAmount(sale.totalAmount);
		figures.setLoyaltyEarnBase(sale.earnBase);
		TicketPoints points = new TicketPoints(null, sale.salesNumber, program, sale.redeemed, sale.givenBackBefore,
				program, sale.earned, sale.reversedBefore, figures);
		return reverse(member, points, returnHeader, goodsGross, returnedGross, stampAmount, eligibleGross,
				returnedEligibleGross, sale.storeCode == null ? "" : " (store " + sale.storeCode + ")");
	}

	/** 3.7.0, exchange 2e: what returns made in other stores already took of a ticket's points. */
	public static final class PointsElsewhere {
		public static final PointsElsewhere NONE = new PointsElsewhere(0, 0);
		final int reversed;
		final int givenBack;

		public PointsElsewhere(int reversed, int givenBack) {
			this.reversed = Math.max(0, reversed);
			this.givenBack = Math.max(0, givenBack);
		}
	}

	/** 3.7.0, exchange 2e: a ticket of another store as the head office answers it, for {@link #applyForeignReturn}. */
	public static final class ForeignSale {
		final String storeCode;
		final String salesNumber;
		final Double totalAmount;
		final Double earnBase;
		final int earned;
		final int redeemed;
		final int reversedBefore;
		final int givenBackBefore;

		public ForeignSale(String storeCode, String salesNumber, Double totalAmount, Double earnBase, int earned,
				int redeemed, int reversedBefore, int givenBackBefore) {
			this.storeCode = storeCode;
			this.salesNumber = salesNumber;
			this.totalAmount = totalAmount;
			this.earnBase = earnBase;
			this.earned = Math.max(0, earned);
			this.redeemed = Math.max(0, redeemed);
			this.reversedBefore = Math.max(0, reversedBefore);
			this.givenBackBefore = Math.max(0, givenBackBefore);
		}
	}

	/** A ticket's points and what its returns already took: the inputs of the rules, wherever the ticket was sold. */
	private static final class TicketPoints {
		final SalesHeader linkedSale;
		final String salesNumber;
		final LoyaltyProgram redeemProgram;
		final int redeemed;
		final int alreadyGivenBack;
		final LoyaltyProgram earnProgram;
		final int earned;
		final int alreadyReversed;
		final SalesHeader figures;

		TicketPoints(SalesHeader linkedSale, String salesNumber, LoyaltyProgram redeemProgram, int redeemed,
				int alreadyGivenBack, LoyaltyProgram earnProgram, int earned, int alreadyReversed, SalesHeader figures) {
			this.linkedSale = linkedSale;
			this.salesNumber = salesNumber;
			this.redeemProgram = redeemProgram;
			this.redeemed = redeemed;
			this.alreadyGivenBack = alreadyGivenBack;
			this.earnProgram = earnProgram;
			this.earned = earned;
			this.alreadyReversed = alreadyReversed;
			this.figures = figures;
		}
	}

	/**
	 * The rules of a return, cumulative over every return of the ticket: 1) the points converted on the sale go back in
	 * proportion to the goods returned so far (ADJUSTED); 2) the points the returned goods earned are removed, recalculated
	 * on what is kept, only the difference with what was already removed (REVERSED). {points given back, points removed}.
	 */
	private int[] reverse(LoyaltyMember member, TicketPoints ticket, ReturnHeader returnHeader, double goodsGross,
			double returnedGross, double stampAmount, Double eligibleGross, Double returnedEligibleGross,
			String storeNote) {
		// Share of the ticket's goods returned so far; a full return counts as exactly 1
		double returnedShare = (goodsGross <= 0 || returnedGross >= goodsGross - 0.0005)
				? 1.0 : Math.max(0.0, returnedGross / goodsGross);

		// 1) Give converted points back in proportion to the goods returned
		int toGiveBack = (int) Math.floor(ticket.redeemed * returnedShare + 1e-9) - ticket.alreadyGivenBack;
		if (toGiveBack > 0) {
			int balanceBefore = member.getLoyaltyPoints();
			int balanceAfter = balanceBefore + toGiveBack;
			member.setLoyaltyPoints(balanceAfter);
			member.setTotalPointsRedeemed(Math.max(0, member.getTotalPointsRedeemed() - toGiveBack));
			member.setUpdatedBy("System");
			applyLevel(levelsProgramOfReturn(ticket.redeemProgram, ticket.earnProgram), member, balanceBefore, false); // 3.8.0
			loyaltyMemberRepository.save(member);

			LoyaltyTransaction tx = new LoyaltyTransaction();
			tx.setLoyaltyMember(member);
			tx.setLoyaltyProgram(ticket.redeemProgram);
			tx.setSalesHeader(ticket.linkedSale);
			tx.setReturnHeader(returnHeader);
			tx.setType(LoyaltyTransactionType.ADJUSTED);
			tx.setPoints(toGiveBack);
			tx.setBalanceBefore(balanceBefore);
			tx.setBalanceAfter(balanceAfter);
			tx.setDescription("Points given back after return #" + returnHeader.getReturnNumber()
					+ " of sale #" + ticket.salesNumber + storeNote + " (points converted on the sale)");
			tx.setCreatedBy("System");
			loyaltyTransactionRepository.save(tx);
			log.info("Gave back {} converted points to member {} due to return {}", toGiveBack,
					member.getCardNumber(), returnHeader.getReturnNumber());
		}

		// 2) Remove only the points the returned goods earned, recalculated on what is kept
		if (ticket.earned <= 0) return new int[] { Math.max(0, toGiveBack), 0 };
		// Rules A and B: the share returned of the lines that earned (the same share when every line earned)
		double earnedShare = returnedShare;
		if (eligibleGross != null && eligibleGross > 0) {
			double returnedEligible = returnedEligibleGross == null ? 0.0 : returnedEligibleGross;
			earnedShare = returnedEligible >= eligibleGross - 0.0005 ? 1.0 : Math.max(0.0, returnedEligible / eligibleGross);
		}
		int removed = pointsRemovedAfterReturn(ticket.earnProgram, ticket.figures, earnedShare, stampAmount, ticket.earned);
		int toReverse = Math.max(0, removed - ticket.alreadyReversed);
		if (toReverse <= 0) return new int[] { Math.max(0, toGiveBack), 0 };

		int balanceBefore = member.getLoyaltyPoints();
		int balanceAfter = Math.max(0, balanceBefore - toReverse);
		member.setLoyaltyPoints(balanceAfter);
		member.setTotalPointsEarned(Math.max(0, member.getTotalPointsEarned() - toReverse));
		member.setUpdatedBy("System");
		applyLevel(levelsProgramOfReturn(ticket.earnProgram, ticket.redeemProgram), member, balanceBefore, false); // 3.8.0
		loyaltyMemberRepository.save(member);

		LoyaltyTransaction tx = new LoyaltyTransaction();
		tx.setLoyaltyMember(member);
		tx.setLoyaltyProgram(ticket.earnProgram);
		tx.setSalesHeader(ticket.linkedSale);
		tx.setReturnHeader(returnHeader);
		tx.setType(LoyaltyTransactionType.REVERSED);
		tx.setPoints(toReverse);
		tx.setBalanceBefore(balanceBefore);
		tx.setBalanceAfter(balanceAfter);
		tx.setDescription("Points reversed due to return #" + returnHeader.getReturnNumber()
				+ " of sale #" + ticket.salesNumber + storeNote);
		tx.setCreatedBy("System");
		loyaltyTransactionRepository.save(tx);

		log.info("Reversed {} points for member {} due to return {}", toReverse, member.getCardNumber(), returnHeader.getReturnNumber());
		return new int[] { Math.max(0, toGiveBack), toReverse };
	}

	/**
	 * Points to have removed from a sale once returnedShare of its goods was returned (cumulative, at most
	 * earned). The money returned earns its points as a sale does, rounded down at the sale's rate (I-57:
	 * 24.657 TND returned removes 24 points, not 25); a tiered program also removes what the money kept loses
	 * when it falls to a lower tier. A full return removes everything earned.
	 * 3.6.0, loyalty step 3: the goods money is the ticket's loyalty_earn_base, the amount the points were earned on;
	 * a ticket without one (before 3.6.0) keeps the total less the stamp, as before.
	 */
	static int pointsRemovedAfterReturn(LoyaltyProgram program, SalesHeader sale, double returnedShare,
			double stampAmount, int earned) {
		if (program == null || returnedShare >= 1.0) return earned;
		double goodsMoney;
		if (sale.getLoyaltyEarnBase() != null) {
			goodsMoney = roundToMillimes(Math.max(0.0, sale.getLoyaltyEarnBase()));
		} else {
			double total = sale.getTotalAmount() != null ? sale.getTotalAmount() : 0.0;
			goodsMoney = roundToMillimes(Math.max(0.0, total - Math.max(0.0, stampAmount)));
		}
		double goodsMoneyKept = roundToMillimes(goodsMoney * (1.0 - returnedShare));
		double goodsMoneyReturned = roundToMillimes(goodsMoney - goodsMoneyKept);
		int removed;
		if (sortedTierCopies(program).isEmpty()) {
			removed = (int) Math.floor(goodsMoneyReturned * program.getPointsPerDinar() + 1e-9);
		} else {
			double saleRate = resolvePointsPerDinar(program, goodsMoney);
			double keptRate = resolvePointsPerDinar(program, goodsMoneyKept);
			removed = (int) Math.floor(goodsMoneyReturned * saleRate + 1e-9)
					+ (int) Math.floor(goodsMoneyKept * saleRate + 1e-9)
					- (int) Math.floor(goodsMoneyKept * keptRate + 1e-9);
		}
		return Math.min(earned, Math.max(0, removed));
	}

	private static int sumPoints(List<LoyaltyTransaction> transactions) {
		if (transactions == null) return 0;
		return transactions.stream().mapToInt(t -> t.getPoints() != null ? t.getPoints() : 0).sum();
	}


	/**
	 * Admin manual point adjustment.
	 * delta is signed: positive = add, negative = remove.
	 */
	/** 3.4.0, event log step 9: points adjusted by hand, programs saved / deleted (absent in hand-built tests). */
	@Autowired(required = false)
	private com.digithink.zsretail.core.eventlog.service.AdminEvents adminEvents;

	@Transactional
	public LoyaltyMemberDTO adjustPoints(Long memberId, int delta, String reason, String adjustedBy) {
		if (reason == null || reason.isBlank()) {
			throw new IllegalArgumentException("Reason is required for point adjustment");
		}

		LoyaltyMember member = loyaltyMemberRepository.findById(memberId)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty member not found: " + memberId));

		int balanceBefore = member.getLoyaltyPoints();
		int balanceAfter = Math.max(0, balanceBefore + delta);
		int actualDelta = balanceAfter - balanceBefore;

		member.setLoyaltyPoints(balanceAfter);
		member.setUpdatedBy(adjustedBy);

		if (delta > 0) {
			member.setTotalPointsEarned(member.getTotalPointsEarned() + actualDelta);
		} else if (delta < 0 && actualDelta < 0) {
			member.setTotalPointsRedeemed(member.getTotalPointsRedeemed() + Math.abs(actualDelta));
		}
		applyLevel(getActiveProgram().orElse(null), member, balanceBefore, false); // 3.8.0, levels: an adjustment

		loyaltyMemberRepository.save(member);

		LoyaltyTransaction tx = new LoyaltyTransaction();
		tx.setLoyaltyMember(member);
		tx.setType(LoyaltyTransactionType.ADJUSTED);
		tx.setPoints(Math.abs(actualDelta));
		tx.setBalanceBefore(balanceBefore);
		tx.setBalanceAfter(balanceAfter);
		tx.setDescription("Manual adjustment by " + adjustedBy + ": " + reason + " (delta: " + (delta > 0 ? "+" : "") + delta + ")");
		tx.setCreatedBy(adjustedBy);
		loyaltyTransactionRepository.save(tx);
		if (networkHooks != null) {
			networkHooks.afterMemberSaved(member, false);
		}

		log.info("Manual adjustment of {} points for member {} by {}. Reason: {}", delta, member.getCardNumber(), adjustedBy, reason);
		if (adminEvents != null) { // 3.4.0, event log step 9: written once the adjustment commits
			adminEvents.loyaltyPointsAdjusted(member.getId(), memberLabel(member), balanceBefore, balanceAfter, reason);
		}
		return toMemberDTO(member);
	}

	/** 3.4.0: a member as the event names it: "card - first last". */
	static String memberLabel(LoyaltyMember m) {
		String name = ((m.getFirstName() == null ? "" : m.getFirstName()) + " " + (m.getLastName() == null ? "" : m.getLastName()))
				.trim();
		return (m.getCardNumber() == null ? "" : m.getCardNumber()) + (name.isEmpty() ? "" : " - " + name);
	}

	// ───────────────────────────────────────────────────────────────
	// Loyalty Programs
	// ───────────────────────────────────────────────────────────────

	public List<LoyaltyProgramDTO> getAllPrograms() {
		LocalDate today = LocalDate.now();
		return loyaltyProgramRepository.findAllByOrderByStartDateDesc().stream()
				.map(p -> toProgramDTO(p, today))
				.collect(Collectors.toList());
	}

	@Transactional
	public LoyaltyProgramDTO activateNewProgram(LoyaltyProgram newProgram) {
		// Validate tiers before any side effect (closing the current program)
		List<LoyaltyEarningTier> tiers = normalizeTiers(newProgram.getEarningTiers());
		newProgram.setEarningTiers(tiers != null ? tiers : new ArrayList<>());
		checkFirstConversionMinBalance(newProgram.getFirstConversionMinBalance()); // 3.6.0, rule D
		checkRedemptionSuspension(newProgram); // 3.10.0
		// 3.8.0, levels: the form's levels, checked with the switch on; absent: off, none, 0 months
		boolean levelsOn = Boolean.TRUE.equals(newProgram.getLevelsEnabled());
		List<LoyaltyProgramLevel> levels = LoyaltyLevels.normalize(
				newProgram.getLevels() != null ? newProgram.getLevels() : new ArrayList<>(), levelsOn);
		LoyaltyLevels.checkValidity(newProgram.getLevelValidityMonths(), levelsOn);
		newProgram.setLevelsEnabled(levelsOn);
		newProgram.setLevelValidityMonths(
				newProgram.getLevelValidityMonths() == null ? 0 : newProgram.getLevelValidityMonths());
		LoyaltyLevels.assignKeys(levels, null); // 3.10.0: a new programme, new keys
		newProgram.setLevels(levels);
		// 3.8.0, B5: a new programme with its levels on: every member reclassified at the next run once it is the active one
		newProgram.setLevelsReclassRequestedAt(levelsOn ? java.time.LocalDateTime.now() : null);

		LocalDate today = LocalDate.now();

		// 3.11.0: the card number setting is the installation's habit: not sent, it follows the programme before
		if (newProgram.getCardNumberAutomatic() == null) {
			newProgram.setCardNumberAutomatic(previousProgram().map(LoyaltyProgram::getCardNumberAutomatic).orElse(null));
		}

		// Close any currently-active programs (ignore endDate — may be null or set in future)
		for (LoyaltyProgram current : loyaltyProgramRepository.findByActiveTrue()) {
			LocalDate closeOn = today;
			if (newProgram.getStartDate() != null && !newProgram.getStartDate().isAfter(today)) {
				closeOn = newProgram.getStartDate().minusDays(1);
				if (closeOn.isBefore(current.getStartDate() != null ? current.getStartDate() : closeOn)) {
					closeOn = today;
				}
			}
			current.setEndDate(closeOn);
			current.setActive(false);
			current.setUpdatedBy("System");
			loyaltyProgramRepository.save(current);
			if (networkHooks != null) {
				networkHooks.afterProgramSaved(current);
			}
			log.info("Closed loyalty program: {} (endDate={})", current.getProgramCode(), closeOn);
		}

		newProgram.setActive(true);
		newProgram.setCreatedBy("System");
		newProgram.setUpdatedBy("System");

		if (newProgram.getStartDate() == null) {
			newProgram.setStartDate(today);
		}

		LoyaltyProgram saved = loyaltyProgramRepository.save(newProgram);
		if (networkHooks != null) {
			networkHooks.afterProgramSaved(saved);
		}
		log.info("Activated new loyalty program: {}", saved.getProgramCode());
		if (adminEvents != null) adminEvents.loyaltyProgramSaved(null, saved); // 3.4.0, event log step 9
		return toProgramDTO(saved, today);
	}

	/** 3.11.0: the programme a new one follows: the active one, else the latest that started. */
	private Optional<LoyaltyProgram> previousProgram() {
		List<LoyaltyProgram> active = loyaltyProgramRepository.findByActiveTrue();
		return (active.isEmpty() ? loyaltyProgramRepository.findAllByOrderByStartDateDesc() : active).stream().findFirst();
	}

	@Transactional
	public LoyaltyProgramDTO updateProgram(Long id, LoyaltyProgram patch) {
		LoyaltyProgram existing = loyaltyProgramRepository.findById(id)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty program not found: " + id));
		java.util.Map<String, String> before = com.digithink.zsretail.core.eventlog.service.AdminEvents.describe(existing); // 3.4.0: changed in place below

		// 3.8.0, levels: never locked; each absent = unchanged; checked first, for the state the programme will have
		boolean levelsOn = patch.getLevelsEnabled() != null ? patch.getLevelsEnabled() : LoyaltyLevels.enabled(existing);
		List<LoyaltyProgramLevel> levels = LoyaltyLevels.normalize(patch.getLevels() != null ? patch.getLevels()
				: levelsOn ? LoyaltyLevels.sorted(existing) : null, levelsOn);
		Integer validityMonths = patch.getLevelValidityMonths() != null ? patch.getLevelValidityMonths()
				: existing.getLevelValidityMonths();
		LoyaltyLevels.checkValidity(validityMonths, levelsOn);
		// 3.8.0, B5: the levels as they were, to ask for a reclassification when the save changes them
		boolean levelsWereOn = LoyaltyLevels.enabled(existing);
		int validityBefore = LoyaltyLevels.validityMonths(existing);
		List<LoyaltyProgramLevel> levelsBefore = LoyaltyLevels.sorted(existing);

		long txCount = loyaltyTransactionRepository.countByLoyaltyProgram(existing);
		boolean canEditAll = (txCount == 0);

		// Always-editable (safe) fields
		if (patch.getName() != null && !patch.getName().isBlank()) {
			existing.setName(patch.getName());
		}
		existing.setDescription(patch.getDescription());
		existing.setEndDate(patch.getEndDate());
		// 3.10.0: never locked; written as sent, like the end date: empty clears the suspension
		checkRedemptionSuspension(patch);
		existing.setRedemptionSuspendedFrom(patch.getRedemptionSuspendedFrom());
		existing.setRedemptionSuspendedTo(patch.getRedemptionSuspendedTo());
		// 3.6.0, rule D: never locked (the customer may change it at any time); absent = unchanged, 0 = off
		if (patch.getFirstConversionMinBalance() != null) {
			checkFirstConversionMinBalance(patch.getFirstConversionMinBalance());
			existing.setFirstConversionMinBalance(patch.getFirstConversionMinBalance());
		}
		// 3.6.0, rules A and B: never locked either; absent = unchanged
		if (patch.getPromotionLinesEarnPoints() != null) {
			existing.setPromotionLinesEarnPoints(patch.getPromotionLinesEarnPoints());
		}
		if (patch.getClearanceLinesEarnPoints() != null) {
			existing.setClearanceLinesEarnPoints(patch.getClearanceLinesEarnPoints());
		}
		// 3.11.0: never locked; absent = unchanged, false = free entry
		if (patch.getCardNumberAutomatic() != null) {
			existing.setCardNumberAutomatic(patch.getCardNumberAutomatic());
		}
		// 3.8.0, levels (checked above): the switch, the validity, the list (replaced only when it differs)
		if (patch.getLevelsEnabled() != null) {
			existing.setLevelsEnabled(patch.getLevelsEnabled());
		}
		if (patch.getLevelValidityMonths() != null) {
			existing.setLevelValidityMonths(patch.getLevelValidityMonths());
		}
		// 3.10.0: each level's fixed key; a key alone is written too, and is not a change of the levels (below)
		if (levels != null) {
			LoyaltyLevels.assignKeys(levels, levelsBefore);
			if (!LoyaltyLevels.sameWithKeys(levels, levelsBefore)) {
				replaceLevels(existing, levels);
			}
		}
		// 3.8.0, B5: levels on after the save, and the switch went on, the validity or the list changed: every member
		// reclassified at the next run (a save that changes nothing in the levels asks for nothing)
		if (LoyaltyLevels.enabled(existing) && (!levelsWereOn || LoyaltyLevels.validityMonths(existing) != validityBefore
				|| !LoyaltyLevels.sorted(existing).equals(levelsBefore))) {
			existing.setLevelsReclassRequestedAt(java.time.LocalDateTime.now());
		}

		// Rate / policy fields — only when no transactions reference this program
		if (canEditAll) {
			if (patch.getProgramCode() != null && !patch.getProgramCode().isBlank()) {
				existing.setProgramCode(patch.getProgramCode());
			}
			if (patch.getStartDate() != null) {
				existing.setStartDate(patch.getStartDate());
			}
			if (patch.getPointsPerDinar() != null) {
				existing.setPointsPerDinar(patch.getPointsPerDinar());
			}
			if (patch.getPointValueMillimes() != null) {
				existing.setPointValueMillimes(patch.getPointValueMillimes());
			}
			if (patch.getMinimumRedemptionPoints() != null) {
				existing.setMinimumRedemptionPoints(patch.getMinimumRedemptionPoints());
			}
			if (patch.getMaximumRedemptionPercentage() != null) {
				existing.setMaximumRedemptionPercentage(patch.getMaximumRedemptionPercentage());
			}
			existing.setPointsExpiryDays(patch.getPointsExpiryDays());
			if (patch.getEarningTiers() != null) {
				replaceTiers(existing, normalizeTiers(patch.getEarningTiers()));
			}
		} else {
			// Reject if the caller tried to change a locked field (value differs from existing)
			rejectLockedChange("programCode", existing.getProgramCode(), patch.getProgramCode());
			rejectLockedChange("startDate", existing.getStartDate(), patch.getStartDate());
			rejectLockedChange("pointsPerDinar", existing.getPointsPerDinar(), patch.getPointsPerDinar());
			rejectLockedChange("pointValueMillimes", existing.getPointValueMillimes(), patch.getPointValueMillimes());
			rejectLockedChange("minimumRedemptionPoints", existing.getMinimumRedemptionPoints(), patch.getMinimumRedemptionPoints());
			rejectLockedChange("maximumRedemptionPercentage", existing.getMaximumRedemptionPercentage(), patch.getMaximumRedemptionPercentage());
			rejectLockedChange("pointsExpiryDays", existing.getPointsExpiryDays(), patch.getPointsExpiryDays());
			if (patch.getEarningTiers() != null
					&& !sortedTierCopies(existing).equals(normalizeTiers(patch.getEarningTiers()))) {
				throw new IllegalStateException(
						"Field 'earningTiers' is locked: this program already has loyalty transactions.");
			}
		}

		existing.setUpdatedBy("System");
		LoyaltyProgram saved = loyaltyProgramRepository.save(existing);
		if (networkHooks != null) {
			networkHooks.afterProgramSaved(saved);
		}
		log.info("Updated loyalty program: {} (canEditAll={})", saved.getProgramCode(), canEditAll);
		if (adminEvents != null) adminEvents.loyaltyProgramSaved(before, saved); // 3.4.0, event log step 9
		return toProgramDTO(saved, LocalDate.now());
	}

	@Transactional
	public void deleteProgram(Long id) {
		LoyaltyProgram existing = loyaltyProgramRepository.findById(id)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty program not found: " + id));
		long txCount = loyaltyTransactionRepository.countByLoyaltyProgram(existing);
		if (txCount > 0) {
			throw new IllegalStateException(
					"Cannot delete program '" + existing.getProgramCode() + "': it has " + txCount + " related transaction(s).");
		}
		if (networkHooks != null) {
			networkHooks.beforeProgramDeleted(existing);
		}
		loyaltyProgramRepository.delete(existing);
		log.info("Deleted loyalty program: {}", existing.getProgramCode());
		if (adminEvents != null) adminEvents.loyaltyProgramDeleted(existing); // 3.4.0, event log step 9
	}

	@Transactional
	public LoyaltyProgramDTO deactivateProgram(Long id) {
		LoyaltyProgram existing = loyaltyProgramRepository.findById(id)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty program not found: " + id));
		LocalDate today = LocalDate.now();
		if (!Boolean.TRUE.equals(existing.getActive())
				&& existing.getEndDate() != null && existing.getEndDate().isBefore(today)) {
			throw new IllegalStateException("Program is already inactive.");
		}
		java.util.Map<String, String> before = com.digithink.zsretail.core.eventlog.service.AdminEvents.describe(existing); // 3.4.0
		existing.setActive(false);
		if (existing.getEndDate() == null || existing.getEndDate().isAfter(today)) {
			existing.setEndDate(today);
		}
		existing.setUpdatedBy("System");
		LoyaltyProgram saved = loyaltyProgramRepository.save(existing);
		if (networkHooks != null) {
			networkHooks.afterProgramSaved(saved);
		}
		log.info("Deactivated loyalty program: {}", saved.getProgramCode());
		if (adminEvents != null) adminEvents.loyaltyProgramSaved(before, saved); // 3.4.0, event log step 9
		return toProgramDTO(saved, today);
	}

	/** 3.6.0, rule D: null (off) or 0 and more; a negative value is a request error (400). */
	private static void checkFirstConversionMinBalance(Integer value) {
		if (value != null && value < 0) {
			throw new IllegalArgumentException("The minimum balance for the first conversion cannot be negative");
		}
	}

	private void rejectLockedChange(String field, Object current, Object patched) {
		if (patched == null) return;
		if (current == null || !current.equals(patched)) {
			throw new IllegalStateException(
					"Field '" + field + "' is locked: this program already has loyalty transactions.");
		}
	}

	// ─── Earning tiers ───────────────────────────────────────────────

	/**
	 * Points-per-TND rate for a ticket amount: the rate of the highest tier whose
	 * threshold the amount is strictly above, else the program's base rate.
	 * A ticket exactly on a threshold stays in the lower tier.
	 */
	public static double resolvePointsPerDinar(LoyaltyProgram program, double amount) {
		double rate = program.getPointsPerDinar() != null ? program.getPointsPerDinar() : 0.0;
		for (LoyaltyEarningTier tier : sortedTierCopies(program)) { // ascending thresholds
			if (amount > tier.getThresholdAmount()) {
				rate = tier.getPointsPerDinar();
			}
		}
		return rate;
	}

	/** The program's tiers as sorted copies (ascending threshold); never null. */
	static List<LoyaltyEarningTier> sortedTierCopies(LoyaltyProgram program) {
		List<LoyaltyEarningTier> copies = new ArrayList<>();
		if (program.getEarningTiers() != null) {
			for (LoyaltyEarningTier t : program.getEarningTiers()) {
				if (t != null && t.getThresholdAmount() != null && t.getPointsPerDinar() != null) {
					copies.add(new LoyaltyEarningTier(t.getThresholdAmount(), t.getPointsPerDinar()));
				}
			}
		}
		copies.sort(Comparator.comparing(LoyaltyEarningTier::getThresholdAmount));
		return copies;
	}

	/**
	 * Validates tiers from a create/update request. Returns them sorted by threshold,
	 * thresholds rounded to the millime. Null stays null ("not provided").
	 */
	static List<LoyaltyEarningTier> normalizeTiers(List<LoyaltyEarningTier> tiers) {
		if (tiers == null) return null;
		List<LoyaltyEarningTier> result = new ArrayList<>();
		Set<Double> thresholds = new HashSet<>();
		for (LoyaltyEarningTier t : tiers) {
			if (t == null || t.getThresholdAmount() == null || t.getPointsPerDinar() == null
					|| t.getThresholdAmount().isInfinite() || t.getPointsPerDinar().isInfinite()
					|| !(t.getPointsPerDinar() > 0)) {
				throw new IllegalArgumentException("Each earning tier needs an amount and a rate greater than 0");
			}
			double threshold = roundToMillimes(t.getThresholdAmount());
			if (!(threshold > 0)) {
				throw new IllegalArgumentException("Each earning tier needs an amount and a rate greater than 0");
			}
			if (!thresholds.add(threshold)) {
				throw new IllegalArgumentException("Two earning tiers cannot start at the same amount: " + threshold + " TND");
			}
			result.add(new LoyaltyEarningTier(threshold, t.getPointsPerDinar()));
		}
		result.sort(Comparator.comparing(LoyaltyEarningTier::getThresholdAmount));
		return result;
	}

	private static void replaceTiers(LoyaltyProgram program, List<LoyaltyEarningTier> tiers) {
		if (program.getEarningTiers() == null) {
			program.setEarningTiers(new ArrayList<>(tiers));
		} else {
			program.getEarningTiers().clear();
			program.getEarningTiers().addAll(tiers);
		}
	}

	/**
	 * 3.8.0, loyalty member levels (B2): after a balance change of this member (its new balance already set), its level by
	 * the programme's rules (LoyaltyLevels.afterBalanceChange; at a store whose loyalty the head office owns, the hooks
	 * say so) and, for a sale that moved points ({@code purchase}), the last purchase's date. The programme's levels off,
	 * or no programme: nothing computed, nothing set. Called before the member's save of that change: no extra write.
	 */
	private void applyLevel(LoyaltyProgram program, LoyaltyMember member, int balanceBefore, boolean purchase) {
		if (!LoyaltyLevels.enabled(program)) {
			return;
		}
		boolean heldByHeadOffice = networkHooks != null && networkHooks.levelsHeldByHeadOffice();
		member.setLevelName(LoyaltyLevels.afterBalanceChange(program.getLevels(), LoyaltyLevels.validityMonths(program),
				heldByHeadOffice, member.getLevelName(), balanceBefore, member.getLoyaltyPoints()));
		if (purchase) {
			member.setLastPurchaseAt(LocalDateTime.now());
		}
	}

	/**
	 * 3.8.0, levels (B2): the programme whose levels a return's movement follows. The programme the ticket's points were
	 * moved with ({@code own}, else the ticket's other one) while it is not closed: it is the active one (one programme
	 * is active at a time), so no query (a return reads no programme otherwise). A ticket of a programme closed since
	 * (or without one): the active programme.
	 */
	private LoyaltyProgram levelsProgramOfReturn(LoyaltyProgram own, LoyaltyProgram other) {
		LoyaltyProgram ticketProgram = own != null ? own : other;
		if (ticketProgram != null && !Boolean.FALSE.equals(ticketProgram.getActive())) {
			return ticketProgram;
		}
		return getActiveProgram().orElse(null);
	}

	/** 3.8.0: the programme's levels replaced as a whole, as the tiers are. */
	private static void replaceLevels(LoyaltyProgram program, List<LoyaltyProgramLevel> levels) {
		if (program.getLevels() == null) {
			program.setLevels(new ArrayList<>(levels));
		} else {
			program.getLevels().clear();
			program.getLevels().addAll(levels);
		}
	}

	private static double roundToMillimes(double amount) {
		return Math.round(amount * 1000.0) / 1000.0;
	}

	private static String formatRate(double rate) {
		return BigDecimal.valueOf(rate).stripTrailingZeros().toPlainString();
	}

	private LoyaltyProgramDTO toProgramDTO(LoyaltyProgram p, LocalDate today) {
		long txCount = loyaltyTransactionRepository.countByLoyaltyProgram(p);
		boolean started = p.getStartDate() != null && !p.getStartDate().isAfter(today);
		boolean notEnded = p.getEndDate() == null || !p.getEndDate().isBefore(today);
		boolean current = Boolean.TRUE.equals(p.getActive()) && started && notEnded;
		boolean ended = p.getEndDate() != null && p.getEndDate().isBefore(today);

		LoyaltyProgramDTO dto = new LoyaltyProgramDTO();
		dto.setId(p.getId());
		dto.setProgramCode(p.getProgramCode());
		dto.setName(p.getName());
		dto.setDescription(p.getDescription());
		dto.setStartDate(p.getStartDate() != null ? p.getStartDate().toString() : null);
		dto.setEndDate(p.getEndDate() != null ? p.getEndDate().toString() : null);
		dto.setPointsPerDinar(p.getPointsPerDinar());
		dto.setPointValueMillimes(p.getPointValueMillimes());
		dto.setMinimumRedemptionPoints(p.getMinimumRedemptionPoints());
		dto.setFirstConversionMinBalance(p.getFirstConversionMinBalance());
		dto.setRedemptionSuspendedFrom(text(p.getRedemptionSuspendedFrom())); // 3.10.0
		dto.setRedemptionSuspendedTo(text(p.getRedemptionSuspendedTo()));
		dto.setCardNumberAutomatic(p.getCardNumberAutomatic()); // 3.11.0
		dto.setPromotionLinesEarnPoints(p.getPromotionLinesEarnPoints());
		dto.setClearanceLinesEarnPoints(p.getClearanceLinesEarnPoints());
		dto.setMaximumRedemptionPercentage(p.getMaximumRedemptionPercentage());
		dto.setPointsExpiryDays(p.getPointsExpiryDays());
		dto.setEarningTiers(sortedTierCopies(p));
		dto.setLevelsEnabled(LoyaltyLevels.enabled(p)); // 3.8.0: off, 0 and none for a programme of before
		dto.setLevelValidityMonths(LoyaltyLevels.validityMonths(p));
		dto.setLevels(LoyaltyLevels.sorted(p));
		dto.setActive(p.getActive());
		dto.setTransactionCount(txCount);
		dto.setCurrent(current);
		dto.setCanEditAll(txCount == 0);
		dto.setCanEditSafe(!ended);
		dto.setCanDelete(txCount == 0);
		dto.setCanDeactivate(current);
		return dto;
	}

	// ───────────────────────────────────────────────────────────────
	// Transaction History
	// ───────────────────────────────────────────────────────────────

	public Page<LoyaltyTransactionDTO> getTransactionHistory(Long memberId, Pageable pageable) {
		LoyaltyMember member = loyaltyMemberRepository.findById(memberId)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty member not found: " + memberId));

		Page<LoyaltyTransaction> txPage = loyaltyTransactionRepository
				.findByLoyaltyMemberOrderByCreatedAtDesc(member, pageable);

		List<LoyaltyTransactionDTO> dtos = txPage.getContent().stream()
				.map(this::toTransactionDTO)
				.collect(Collectors.toList());

		return new PageImpl<>(dtos, pageable, txPage.getTotalElements());
	}

	public List<LoyaltyTransactionDTO> getAllTransactions(Long memberId) {
		LoyaltyMember member = loyaltyMemberRepository.findById(memberId)
				.orElseThrow(() -> new IllegalArgumentException("Loyalty member not found: " + memberId));
		return loyaltyTransactionRepository.findByLoyaltyMemberOrderByCreatedAtDesc(member)
				.stream().map(this::toTransactionDTO).collect(Collectors.toList());
	}

	// ───────────────────────────────────────────────────────────────
	// Helpers
	// ───────────────────────────────────────────────────────────────

	public double getPointsValueInDinars(int points) {
		return getActiveProgram()
				.map(p -> (points * p.getPointValueMillimes()) / 1000.0)
				.orElse(0.0);
	}

	/**
	 * Removes spaces, dots, dashes, slashes, brackets and a +216 / 00216 prefix, so
	 * "29 954 290" and "+216 29954290" are the same number. Null becomes "".
	 */
	public static String normalizePhone(String raw) {
		if (raw == null) {
			return "";
		}
		String phone = raw.replaceAll("[\\s.\\-/()]", "");
		if (phone.startsWith("+216")) {
			return phone.substring(4);
		}
		if (phone.startsWith("00216")) {
			return phone.substring(5);
		}
		return phone;
	}

	/**
	 * Member phone rules: required, 8 digits, and not used by another member, active or not.
	 * Returns the normalized number. excludeId is the member being edited (null on create).
	 */
	private String validatePhone(String raw, Long excludeId) {
		String phone = normalizePhone(raw);
		if (phone.isEmpty()) {
			throw new IllegalArgumentException("Le numéro de téléphone est obligatoire");
		}
		if (!phone.matches("\\d{8}")) {
			throw new IllegalArgumentException("Le numéro de téléphone doit contenir 8 chiffres");
		}
		Optional<LoyaltyMember> holder = loyaltyMemberRepository.findByPhone(phone).stream()
				.filter(m -> !m.getId().equals(excludeId))
				.filter(m -> networkHooks == null || networkHooks.holdsPhone(m))
				.min(PHONE_HOLDER_ORDER);
		if (holder.isPresent()) {
			LoyaltyMember m = holder.get();
			throw new IllegalStateException(phoneTakenMessage(m.getCardNumber(), m.getFirstName(), m.getLastName(),
					m.getActive()));
		}
		return phone;
	}

	/** Among the members holding a phone number, the one named in the duplicate message: the active one first. */
	public static final Comparator<LoyaltyMember> PHONE_HOLDER_ORDER = Comparator
			.comparing((LoyaltyMember m) -> !Boolean.TRUE.equals(m.getActive())).thenComparing(LoyaltyMember::getId);

	/** The duplicate phone message naming the card that holds the number (409). */
	public static String phoneTakenMessage(String cardNumber, String firstName, String lastName, Boolean active) {
		return "Ce numéro est déjà utilisé par la carte " + cardNumber + " (" + firstName + " " + lastName + ")"
				+ (Boolean.TRUE.equals(active) ? "" : ", carte désactivée");
	}

	/**
	 * 3.7.0, loyalty members step 2a: an update carrying a card other than the member's own (any case) is refused, never
	 * ignored; none (blank) or the same passes.
	 */
	public static void requireSameCard(LoyaltyMember member, String requested) {
		String card = LoyaltyCardCheck.normalise(requested);
		if (card != null && !card.equalsIgnoreCase(member.getCardNumber())) {
			throw new LoyaltyCardException(LoyaltyCardRefusal.immutable(card));
		}
	}

	/** 3.7.0: the shared card check of this installation (the head office applies it to a typed card a store sends). */
	public LoyaltyCardRefusal cardRefusal(String card) {
		return cardCheck().refusalOf(card);
	}

	private LoyaltyCardCheck cardCheck() {
		if (cardCheck == null) {
			throw new IllegalStateException("The loyalty card check is not available.");
		}
		return cardCheck;
	}

	private String generateCardNumber() {
		if (networkHooks != null) {
			return networkHooks.nextCardNumber();
		}
		// Loyalty LOCAL: LYL-000001 (3.7.0: the same query as the network numbering, the sequence read as a BIGINT)
		return LoyaltyCardNumbers.next(LoyaltyCardNumbers.LOCAL_PREFIX, loyaltyMemberRepository);
	}

	public LoyaltyMemberDTO toMemberDTO(LoyaltyMember m) {
		LoyaltyMemberDTO dto = new LoyaltyMemberDTO();
		dto.setId(m.getId());
		dto.setCardNumber(m.getCardNumber());
		dto.setFirstName(m.getFirstName());
		dto.setLastName(m.getLastName());
		dto.setFullName(m.getFirstName() + " " + m.getLastName());
		dto.setPhone(m.getPhone());
		dto.setEmail(m.getEmail());
		dto.setBirthDate(m.getBirthDate() != null ? m.getBirthDate().toString() : null);
		dto.setLoyaltyPoints(m.getLoyaltyPoints());
		dto.setTotalPointsEarned(m.getTotalPointsEarned());
		dto.setTotalPointsRedeemed(m.getTotalPointsRedeemed());
		dto.setPointsValueDinars(getPointsValueInDinars(m.getLoyaltyPoints() != null ? m.getLoyaltyPoints() : 0));
		dto.setActive(m.getActive());
		dto.setEnrolledAt(m.getCreatedAt() != null ? m.getCreatedAt().toString() : null);

		if (m.getCustomer() != null) {
			dto.setCustomerId(m.getCustomer().getId());
			dto.setCustomerCode(m.getCustomer().getCustomerCode());
			dto.setCustomerName(m.getCustomer().getName());
		}
		if (m.getMemberFunction() != null) {
			dto.setMemberFunctionId(m.getMemberFunction().getId());
			dto.setMemberFunctionName(m.getMemberFunction().getName());
		}
		// 3.3.0, communication step 5
		dto.setMessageConsent(MessageConsent.given(m));
		dto.setMessageConsentAt(m.getMessageConsentAt() != null ? m.getMessageConsentAt().toString() : null);
		dto.setMessageConsentBy(m.getMessageConsentBy());
		dto.setFirstConversionAt(m.getFirstConversionAt() != null ? m.getFirstConversionAt().toString() : null); // 3.6.0, rule D
		dto.setLevelName(m.getLevelName()); // 3.8.0, levels
		dto.setLastPurchaseAt(m.getLastPurchaseAt() != null ? m.getLastPurchaseAt().toString() : null);
		return dto;
	}

	private LoyaltyTransactionDTO toTransactionDTO(LoyaltyTransaction tx) {
		LoyaltyTransactionDTO dto = new LoyaltyTransactionDTO();
		dto.setId(tx.getId());
		dto.setType(tx.getType() != null ? tx.getType().name() : null);
		dto.setPoints(tx.getPoints());
		dto.setBalanceBefore(tx.getBalanceBefore());
		dto.setBalanceAfter(tx.getBalanceAfter());
		dto.setDescription(tx.getDescription());
		dto.setExpiryDate(tx.getExpiryDate() != null ? tx.getExpiryDate().toString() : null);
		dto.setCreatedAt(tx.getCreatedAt() != null ? tx.getCreatedAt().toString() : null);
		dto.setCreatedBy(tx.getCreatedBy());

		if (tx.getSalesHeader() != null) {
			dto.setSalesHeaderId(tx.getSalesHeader().getId());
			dto.setSalesNumber(tx.getSalesHeader().getSalesNumber());
		}
		if (tx.getReturnHeader() != null) {
			dto.setReturnHeaderId(tx.getReturnHeader().getId());
			dto.setReturnNumber(tx.getReturnHeader().getReturnNumber());
		}
		if (tx.getLoyaltyProgram() != null) {
			dto.setProgramName(tx.getLoyaltyProgram().getName());
		}
		if (tx.getLoyaltyMember() != null) {
			dto.setMemberId(tx.getLoyaltyMember().getId());
			dto.setMemberCardNumber(tx.getLoyaltyMember().getCardNumber());
			dto.setMemberFullName(tx.getLoyaltyMember().getFirstName() + " " + tx.getLoyaltyMember().getLastName());
		}
		return dto;
	}

	// ───────────────────────────────────────────────────────────────
	// Cross-member transactions (admin transactions page)
	// ───────────────────────────────────────────────────────────────

	public Page<LoyaltyTransactionDTO> getAllTransactionsFiltered(
			String type, String dateFrom, String dateTo, Long memberId, String search, Pageable pageable) {

		LoyaltyTransactionType typeEnum = null;
		if (type != null && !type.isBlank()) {
			try { typeEnum = LoyaltyTransactionType.valueOf(type); } catch (IllegalArgumentException ignored) {}
		}

		LocalDateTime from = null;
		if (dateFrom != null && !dateFrom.isBlank()) {
			try { from = LocalDate.parse(dateFrom).atStartOfDay(); } catch (Exception ignored) {}
		}

		LocalDateTime to = null;
		if (dateTo != null && !dateTo.isBlank()) {
			try { to = LocalDate.parse(dateTo).atTime(23, 59, 59); } catch (Exception ignored) {}
		}

		String searchParam = (search == null || search.isBlank()) ? null : search.trim();

		Page<LoyaltyTransaction> page = loyaltyTransactionRepository
				.findAllFiltered(typeEnum, from, to, memberId, searchParam, pageable);

		List<LoyaltyTransactionDTO> dtos = page.getContent().stream()
				.map(this::toTransactionDTO)
				.collect(Collectors.toList());

		return new PageImpl<>(dtos, pageable, page.getTotalElements());
	}
}
