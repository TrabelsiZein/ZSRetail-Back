package com.digithink.zsretail.store.holink.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.dto.CreateLoyaltyMemberRequestDTO;
import com.digithink.zsretail.core.dto.LoyaltyMemberDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberEditDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyPhoneCheckDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyPointsAdjustDTO;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.MemberFunction;
import com.digithink.zsretail.core.model.MessageConsent;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.MemberFunctionRepository;
import com.digithink.zsretail.core.service.LoyaltyMemberNetwork;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;

import lombok.extern.log4j.Log4j2;

/**
 * Head office plan, step 4: the loyalty member writes of a store whose loyalty is owned by its head office. Called by
 * LoyaltyAPI instead of LoyaltyService for these writes; reads, and earning in the sale, are LoyaltyService as before.
 * <ul>
 * <li><b>Enrol</b> (till and admin page): when the head office answers within the short timeout, the phone is checked
 * across the network first; a phone that already has a card is refused with today's duplicate message naming that
 * card, and that member is saved here so the cashier finds it. Otherwise, or when the head office does not answer,
 * LoyaltyService creates the member here as today (phone unique among the network members held here, card
 * LYL-&lt;store code&gt;-000001), and the LOYALTY_PUSH job sends it up. Enrolling never fails because of the head
 * office.</li>
 * <li><b>Edit, deactivate, link a customer</b>: through the head office (PUT /ho/loyalty/members/{card}), which refuses
 * a store without the right; the answer is saved here. Refused with a clear message when the head office is
 * unreachable.</li>
 * </ul>
 * The program is refused at the store (LoyaltyAPI). Step 5: the fresh balance at the till ({@link #refresh}) and the
 * manual point adjustments ({@link #adjust}), through the head office.
 */
@Service
@ConditionalOnInstallation(Installation.LOYALTY_FROM_HEAD_OFFICE)
@Log4j2
public class StoreLoyaltyNetwork implements LoyaltyMemberNetwork {

	static final String UNREACHABLE = "The head office cannot be reached: changing a loyalty member needs it."
			+ " Try again later.";
	static final String NOT_IN_REGISTER = "This card is not in the network register (a local card switched off when"
			+ " loyalty moved to the head office).";
	static final String NOT_KNOWN_YET = "The head office does not know this card yet: it is sent within a minute."
			+ " Try again later.";
	static final String ADJUST_UNREACHABLE = "The head office cannot be reached: adjusting points needs it. Try again"
			+ " later.";
	public static final String ENROL_NEEDS_HEAD_OFFICE = "The head office cannot be reached: this store enrols a"
			+ " member only after the head office has checked the phone number. Try again later; the sale can go on"
			+ " without the card.";
	/**
	 * 3.6.0: the codes of these messages, sent beside them (the till says them in its own language: the front's
	 * serverErrors.<code>; the English text stays for an older till and the logs).
	 */
	public static final String ENROL_NEEDS_HEAD_OFFICE_CODE = "LOYALTY_ENROL_NEEDS_HEAD_OFFICE";
	public static final String NOT_FRESH_UNREACHABLE_CODE = "LOYALTY_NOT_FRESH_UNREACHABLE";
	public static final String NOT_FRESH_UNKNOWN_CODE = "LOYALTY_NOT_FRESH_UNKNOWN";
	public static final String NOT_FRESH_UNEXPECTED_CODE = "LOYALTY_NOT_FRESH_UNEXPECTED";
	public static final String NOT_FRESH_NOT_SAVED_CODE = "LOYALTY_NOT_FRESH_NOT_SAVED";
	public static final String NOT_IN_REGISTER_CODE = "LOYALTY_NOT_IN_REGISTER";
	static final String NOT_FRESH_UNREACHABLE = "The head office does not answer: the balance shown is this store's.";
	static final String NOT_FRESH_UNKNOWN = "The head office does not know this card yet: the balance shown is this"
			+ " store's.";
	static final int TIMEOUT_SECONDS = 15;

	private final HeadOfficeClient client;
	private final LoyaltyService loyaltyService;
	private final LoyaltyMemberRepository members;
	private final MemberFunctionRepository functions;
	private final CustomerRepository customers;
	private final LoyaltyCopyWriter writer;
	private final HeadOfficeLinkStatus linkStatus;
	private final TransactionOperations transactions;

	/** Step 5: when each card was last refreshed from the head office. */
	private final LoyaltyFreshness freshness;

	@Autowired
	public StoreLoyaltyNetwork(HeadOfficeClient client, LoyaltyService loyaltyService, LoyaltyMemberRepository members,
			MemberFunctionRepository functions, CustomerRepository customers, LoyaltyCopyWriter writer,
			HeadOfficeLinkStatus linkStatus, LoyaltyFreshness freshness,
			PlatformTransactionManager transactionManager) {
		this(client, loyaltyService, members, functions, customers, writer, linkStatus, freshness,
				timed(transactionManager));
	}

	/** With given transactions: used by the tests. */
	public StoreLoyaltyNetwork(HeadOfficeClient client, LoyaltyService loyaltyService, LoyaltyMemberRepository members,
			MemberFunctionRepository functions, CustomerRepository customers, LoyaltyCopyWriter writer,
			HeadOfficeLinkStatus linkStatus, LoyaltyFreshness freshness, TransactionOperations transactions) {
		this.freshness = freshness;
		this.client = client;
		this.loyaltyService = loyaltyService;
		this.members = members;
		this.functions = functions;
		this.customers = customers;
		this.writer = writer;
		this.linkStatus = linkStatus;
		this.transactions = transactions;
	}

	private static TransactionTemplate timed(PlatformTransactionManager transactionManager) {
		TransactionTemplate template = new TransactionTemplate(transactionManager);
		template.setTimeout(TIMEOUT_SECONDS);
		return template;
	}

	// ─── Enrol ───────────────────────────────────────────────────

	/**
	 * POST /loyalty/member. IllegalStateException (409) with today's duplicate message when the phone has a card in the
	 * network (head office answer) or here; LoyaltyService's other refusals as today.
	 */
	public LoyaltyMemberDTO enrol(CreateLoyaltyMemberRequestDTO request) {
		String phone = LoyaltyService.normalizePhone(request.getPhone());
		if (phone.matches("\\d{8}")) {
			LiveAnswer<LoyaltyPhoneCheckDTO> answer = client.findLoyaltyMemberByPhone(phone);
			if (answer.isOk() && answer.getBody().isFound() && answer.getBody().getMember() != null) {
				LoyaltyMemberCopyDTO holder = answer.getBody().getMember();
				try {
					transactions.executeWithoutResult(status -> writer.saveMember(holder));
				} catch (RuntimeException e) {
					log.warn("Loyalty: member {} of the network could not be saved here ({})", holder.getCardNumber(),
							SalesCopyFinder.cause(e));
				}
				throw new PhoneTakenException(holder.getCardNumber(), holder.getFirstName(), holder.getLastName(),
						holder.getActive());
			}
			if (!answer.isOk()) {
				String why = answer.isAnswered() ? "HTTP " + answer.getStatus() : answer.getState() + ": " + answer.getMessage();
				// Enrol switch (2026-10-04): this store enrols only with the head office's answer to the phone check
				if (Boolean.TRUE.equals(linkStatus.enrolRequiresOnline())) { // L1: saved
					log.info("Loyalty: enrol refused, the head office did not answer the phone check ({})", why);
					throw new NetworkException(503, ENROL_NEEDS_HEAD_OFFICE, ENROL_NEEDS_HEAD_OFFICE_CODE);
				}
				log.info("Loyalty: phone not checked at the head office, checked here only ({})", why);
			}
			// The check of LoyaltyService, here first so the 409 names the card in its fields too
			members.findByPhone(phone).stream().filter(m -> m.getOrigin() == RecordOrigin.HEAD_OFFICE)
					.min(LoyaltyService.PHONE_HOLDER_ORDER).ifPresent(m -> {
						throw new PhoneTakenException(m.getCardNumber(), m.getFirstName(), m.getLastName(),
								m.getActive());
					});
		}
		return loyaltyService.createMember(request);
	}

	// ─── Changes through the head office ─────────────────────────

	/** PUT /loyalty/member/{id}: the edit form, through the head office. */
	public LoyaltyMemberDTO edit(Long id, CreateLoyaltyMemberRequestDTO request) {
		LoyaltyMember member = networkMember(id);
		LoyaltyService.requireSameCard(member, request.getCardNumber()); // 3.7.0: the card never changes
		// 2.2.2: the store's own rule (LoyaltyService.memberFunctionFor): required only when an active function exists
		MemberFunction function;
		if (request.getMemberFunctionId() == null) {
			if (functions.countActive() > 0) {
				throw new NetworkException(400, "La fonction du membre est obligatoire");
			}
			function = null; // none here: the head office keeps the member's own (if any)
		} else {
			function = functions.findById(request.getMemberFunctionId()).orElseThrow(
					() -> new NetworkException(400, "Fonction du membre introuvable: " + request.getMemberFunctionId()));
		}
		LoyaltyMemberEditDTO edit = new LoyaltyMemberEditDTO();
		edit.setFirstName(request.getFirstName());
		edit.setLastName(request.getLastName());
		edit.setPhone(request.getPhone());
		edit.setEmail(request.getEmail());
		edit.setBirthDate(parseDate(request.getBirthDate()));
		edit.setMemberFunctionCode(function == null ? null : function.getCode());
		edit.setMemberFunctionName(function == null ? null : function.getName());
		edit.setCustomerCode(request.getCustomerId() == null ? null
				: customers.findById(request.getCustomerId()).map(Customer::getCustomerCode).orElse(null));
		// 3.3.0, communication step 5: the tick of the form, with who changed it; null (not shown) leaves the head
		// office's value
		edit.setMessageConsent(request.getMessageConsent());
		edit.setMessageConsentBy(request.getMessageConsent() == null ? null : MessageConsent.currentUser());
		return send(member, edit);
	}

	/** PUT /loyalty/member/{id}/toggle-active, through the head office. */
	public LoyaltyMemberDTO toggleActive(Long id) {
		LoyaltyMember member = networkMember(id);
		LoyaltyMemberEditDTO edit = asItIs(member);
		edit.setActive(!Boolean.TRUE.equals(member.getActive()));
		return send(member, edit);
	}

	/** PUT /loyalty/member/{id}/link-customer, through the head office. */
	public LoyaltyMemberDTO linkCustomer(Long id, Long customerId) {
		LoyaltyMember member = networkMember(id);
		LoyaltyMemberEditDTO edit = asItIs(member);
		if (customerId == null) {
			edit.setCustomerCode(null);
		} else {
			edit.setCustomerCode(customers.findById(customerId).map(Customer::getCustomerCode)
					.orElseThrow(() -> new NetworkException(400, "Customer not found: " + customerId)));
		}
		return send(member, edit);
	}

	/** GET /loyalty/network: what the pages need to know. */
	public Map<String, Object> status() {
		HeadOfficeLinkStatus.Snapshot snapshot = linkStatus.get();
		Map<String, Object> status = new LinkedHashMap<>();
		status.put("ownedByHeadOffice", true);
		status.put("linkState", snapshot.getState());
		status.put("canEditMembers", snapshot.getCanEditMembers());
		status.put("canAdjustPoints", snapshot.getCanAdjustPoints());
		status.put("programEditable", false);
		status.put("pointsAdjustable", Boolean.TRUE.equals(snapshot.getCanAdjustPoints()));
		status.put("redeemRequiresOnline", linkStatus.redeemRequiresOnline()); // L1: the saved values
		status.put("enrolRequiresOnline", linkStatus.enrolRequiresOnline());
		status.put("freshWindowSeconds", LoyaltyFreshness.WINDOW.getSeconds());
		return status;
	}

	// ─── Step 5: fresh balance and adjustments ───────────────────

	/**
	 * GET /loyalty/member/{id}/fresh, called by the POS when a member is selected: the member asked from the head
	 * office with the live timeouts, saved here with the balance rule of the pull, and answered with fresh true; when the
	 * head office does not answer (or does not know the card yet), this store's copy with fresh false and the reason.
	 * Never fails the till: {member, fresh, refreshedAt, message, redeemRequiresOnline, canRedeem}. 400 for an unknown id.
	 */
	public Map<String, Object> refresh(Long id) {
		LoyaltyMember member = members.findById(id)
				.orElseThrow(() -> new NetworkException(400, "Loyalty member not found: " + id));
		LoyaltyMember shown = member;
		LocalDateTime refreshedAt = null;
		String message;
		String messageCode = null; // 3.6.0: the till's sentence of the message (serverErrors.<code>)
		Integer httpStatus = null;
		if (member.getOrigin() != RecordOrigin.HEAD_OFFICE) {
			message = NOT_IN_REGISTER;
			messageCode = NOT_IN_REGISTER_CODE;
		} else {
			LiveAnswer<LoyaltyMemberCopyDTO> answer = client.fetchLoyaltyMember(member.getCardNumber());
			if (answer.isOk()) {
				LoyaltyMemberCopyDTO copy = answer.getBody();
				LoyaltyCopyWriter.Outcome outcome = transactions.execute(status -> writer.saveMember(copy));
				if (outcome != null && outcome.isApplied()) {
					shown = members.findByCardNumber(copy.getCardNumber()).orElse(member);
					refreshedAt = freshness.markFresh(copy.getCardNumber());
					message = null;
				} else {
					message = outcome == null ? "not saved" : outcome.getError();
					messageCode = NOT_FRESH_NOT_SAVED_CODE;
				}
			} else if (!answer.isAnswered()) {
				message = NOT_FRESH_UNREACHABLE;
				messageCode = NOT_FRESH_UNREACHABLE_CODE;
			} else if (answer.getStatus() == 404) {
				message = NOT_FRESH_UNKNOWN;
				messageCode = NOT_FRESH_UNKNOWN_CODE;
			} else {
				message = "Unexpected answer from the head office: HTTP " + answer.getStatus()
						+ "; the balance shown is this store's.";
				messageCode = NOT_FRESH_UNEXPECTED_CODE;
				httpStatus = answer.getStatus();
			}
		}
		boolean strict = Boolean.TRUE.equals(linkStatus.redeemRequiresOnline()); // L1: saved
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("member", loyaltyService.toMemberDTO(shown));
		answer.put("fresh", refreshedAt != null);
		answer.put("refreshedAt", refreshedAt);
		answer.put("message", message);
		if (messageCode != null) { // 3.6.0: the till translates it (the English message kept for an older till)
			answer.put("messageCode", messageCode);
			answer.put("messageParams", httpStatus == null ? Collections.emptyMap()
					: Collections.singletonMap("status", httpStatus));
		}
		answer.put("redeemRequiresOnline", strict);
		answer.put("canRedeem", !strict || freshness.isFresh(shown.getCardNumber()));
		return answer;
	}

	/**
	 * POST /loyalty/member/{id}/adjust, through the head office (needs canAdjustPoints there): applied there, the new
	 * balance saved here. Nothing is written here as a movement, so nothing is sent twice.
	 */
	/** 3.4.0, event log step 9: points adjusted by hand through the head office (absent in hand-built tests). */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.core.eventlog.service.AdminEvents adminEvents;

	public LoyaltyMemberDTO adjust(Long id, int delta, String reason, String adjustedBy) {
		LoyaltyMember member = networkMember(id);
		Integer before = member.getLoyaltyPoints(); // 3.4.0, event log step 9
		String label = member.getCardNumber();
		LiveAnswer<LoyaltyMemberCopyDTO> answer = client.adjustLoyaltyPoints(member.getCardNumber(),
				new LoyaltyPointsAdjustDTO(delta, reason, adjustedBy));
		LoyaltyMemberDTO adjusted = save(member, answer, ADJUST_UNREACHABLE, "This store may not adjust points.", "points adjusted");
		if (adminEvents != null && adjusted != null) {
			adminEvents.loyaltyPointsAdjusted(id, label, before, adjusted.getLoyaltyPoints(), reason);
		}
		return adjusted;
	}

	private LoyaltyMember networkMember(Long id) {
		LoyaltyMember member = members.findById(id)
				.orElseThrow(() -> new NetworkException(400, "Loyalty member not found: " + id));
		if (member.getOrigin() != RecordOrigin.HEAD_OFFICE) {
			throw new NetworkException(409, NOT_IN_REGISTER);
		}
		return member;
	}

	/** The member as it is here; the function is sent blank (the head office keeps its own). */
	private static LoyaltyMemberEditDTO asItIs(LoyaltyMember member) {
		LoyaltyMemberEditDTO edit = new LoyaltyMemberEditDTO();
		edit.setFirstName(member.getFirstName());
		edit.setLastName(member.getLastName());
		edit.setPhone(member.getPhone());
		edit.setEmail(member.getEmail());
		edit.setBirthDate(member.getBirthDate());
		edit.setCustomerCode(member.getCustomer() == null ? null : member.getCustomer().getCustomerCode());
		return edit;
	}

	/** The change at the head office, then its answer saved here. */
	private LoyaltyMemberDTO send(LoyaltyMember member, LoyaltyMemberEditDTO edit) {
		return save(member, client.editLoyaltyMember(member.getCardNumber(), edit), UNREACHABLE,
				"This store may not change loyalty members.", "changed");
	}

	/** A head office answer to a change: refusals with their status, or the member saved here (and fresh). */
	private LoyaltyMemberDTO save(LoyaltyMember member, LiveAnswer<LoyaltyMemberCopyDTO> answer, String unreachable,
			String forbidden, String what) {
		if (!answer.isAnswered()) {
			throw new NetworkException(503, unreachable);
		}
		if (!answer.isOk()) {
			switch (answer.getStatus()) {
				case 403:
					throw new NetworkException(403, message(answer, forbidden));
				case 404:
					throw new NetworkException(409, NOT_KNOWN_YET);
				case 400:
				case 409:
					throw new NetworkException(answer.getStatus(), message(answer, "Refused by the head office."));
				default:
					throw new NetworkException(502, "Unexpected answer from the head office: HTTP " + answer.getStatus());
			}
		}
		LoyaltyMemberCopyDTO copy = answer.getBody();
		transactions.executeWithoutResult(status -> writer.saveMember(copy));
		freshness.markFresh(copy.getCardNumber());
		LoyaltyMember saved = members.findByCardNumber(copy.getCardNumber()).orElse(member);
		log.info("Loyalty: member {} {} through the head office", copy.getCardNumber(), what);
		return loyaltyService.toMemberDTO(saved);
	}

	private static String message(LiveAnswer<?> answer, String fallback) {
		return answer.getError() == null ? fallback : answer.getError();
	}

	private static LocalDate parseDate(String raw) {
		if (raw == null || raw.trim().isEmpty()) {
			return null;
		}
		try {
			return LocalDate.parse(raw.trim());
		} catch (DateTimeParseException e) {
			return null; // as LoyaltyService: an unreadable birth date is dropped
		}
	}
}
