package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberResultDTO;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.service.LoyaltyCardCheck;
import com.digithink.zsretail.core.service.LoyaltyCardException;
import com.digithink.zsretail.core.service.LoyaltyCardNumbers;
import com.digithink.zsretail.core.service.LoyaltyCardRefusal;
import com.digithink.zsretail.core.service.LoyaltyMemberNetwork;
import com.digithink.zsretail.core.service.LoyaltyNetworkHooks;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.LoyaltyMemberPushAnswer;
import com.digithink.zsretail.store.holink.model.LoyaltyMemberCopy;
import com.digithink.zsretail.store.holink.repository.LoyaltyMemberCopyRepository;

/**
 * Head office plan, step 4: what LoyaltyService does differently on a store whose loyalty is owned by its head office.
 * A member created here (till or admin page, after the phone check of StoreLoyaltyNetwork) is a member of the network
 * register: origin HEAD_OFFICE, card LYL-&lt;store code&gt;-000001 (DEFAULT_LOCATION, its own sequence), and a
 * hol_loyalty_member_copy row in the same transaction, so the LOYALTY_PUSH job sends it up. The phone is unique among
 * the members of the register held here; the local members switched off at the switch do not count. Program writes
 * never reach LoyaltyService here (LoyaltyAPI refuses them).
 */
@Component
@ConditionalOnInstallation(Installation.LOYALTY_FROM_HEAD_OFFICE)
public class StoreLoyaltyHooks implements LoyaltyNetworkHooks {

	static final String NO_STORE_CODE = "DEFAULT_LOCATION is empty in the general setup: the card number of a network"
			+ " member carries the store code.";

	public static final String FRESH_BALANCE_REQUIRED = "Points cannot be spent: this store spends points only with a"
			+ " balance checked with the head office in the last 2 minutes, and it could not be checked. Select the card"
			+ " again when the head office answers, or complete the sale without spending points.";

	private final HeadOfficeClient client;
	private final LoyaltyMemberRepository members;
	private final LoyaltyMemberCopyRepository memberCopies;
	private final HeadOfficeLinkStatus linkStatus;
	private final LoyaltyFreshness freshness;

	public StoreLoyaltyHooks(HeadOfficeClient client, LoyaltyMemberRepository members,
			LoyaltyMemberCopyRepository memberCopies, HeadOfficeLinkStatus linkStatus, LoyaltyFreshness freshness) {
		this.client = client;
		this.members = members;
		this.memberCopies = memberCopies;
		this.linkStatus = linkStatus;
		this.freshness = freshness;
	}

	/**
	 * Step 5: with redeemRequiresOnline set for this store at the head office (last heartbeat answer), points are spent
	 * only when the member's balance was refreshed from the head office within the last 2 minutes; otherwise the
	 * spending is refused (409) with the reason. The sale without points, and earning, are not concerned. Unknown
	 * (before the first heartbeat answer) or false: never refused, as today.
	 */
	@Override
	public void beforeRedeem(LoyaltyMember member, int points) {
		if (points > 0 && Boolean.TRUE.equals(linkStatus.redeemRequiresOnline()) // L1: saved, holds across a restart
				&& !freshness.isFresh(member.getCardNumber())) {
			throw new IllegalStateException(FRESH_BALANCE_REQUIRED);
		}
	}

	/** 3.8.0, levels (B2): the member's level is the head office's (validity &gt; 0: never changed here). */
	@Override
	public boolean levelsHeldByHeadOffice() {
		return true;
	}

	/** LYL-&lt;store code&gt;-000001: this store's own sequence. 409 when DEFAULT_LOCATION is empty. */
	@Override
	public String nextCardNumber() {
		String code = client.readStoreCode();
		if (code == null) {
			throw new IllegalStateException(NO_STORE_CODE);
		}
		// 3.7.0 (loyalty members step 1): the prefix's highest number asked to the database, no card read here
		return LoyaltyCardNumbers.next(LoyaltyCardNumbers.prefixOf(code), members);
	}

	@Override
	public boolean holdsPhone(LoyaltyMember member) {
		return member.getOrigin() == RecordOrigin.HEAD_OFFICE;
	}

	@Override
	public void beforeMemberCreated(LoyaltyMember member) {
		member.setOrigin(RecordOrigin.HEAD_OFFICE);
		String card = member.getCardNumber();
		if (card != null && !card.toUpperCase(Locale.ROOT).startsWith(LoyaltyCardCheck.LOYALTY_START)) {
			enrolThroughHeadOffice(member, card);
		}
	}

	/**
	 * 3.7.0, loyalty members step 2a: a card typed here (never LYL-..., which only this store's numbering makes, and
	 * those cannot meet another store's) is created at the head office first, before it is saved here: the head office
	 * makes one member at a time and its card column is unique, so two stores never both get it. Its refusal (the card
	 * is already a member's, a convention card...) comes back at once with its code; the head office not answering, the
	 * enrolment is refused (an empty card still works offline). The member is then saved here as any member of the
	 * register, its hol_loyalty_member_copy row sent again by LOYALTY_PUSH and answered EXISTS (this store created it).
	 * A phone the head office already holds (MERGED: an enrolment elsewhere since the phone check): refused as the phone
	 * check refuses it.
	 */
	private void enrolThroughHeadOffice(LoyaltyMember member, String card) {
		LoyaltyMemberCopyDTO copy = LoyaltyMemberCopyDTO.of(member);
		copy.setLoyaltyPoints(0);
		copy.setTotalPointsEarned(0);
		copy.setTotalPointsRedeemed(0);
		if (copy.getEnrolledAt() == null) {
			copy.setEnrolledAt(LocalDateTime.now());
		}
		LoyaltyMemberPushAnswer answer = client.pushLoyaltyMembers(Collections.singletonList(copy));
		if (!answer.isDelivered()) {
			throw new LoyaltyCardException(LoyaltyCardRefusal.needsHeadOffice(card,
					answer.getState() + (answer.getMessage() == null ? "" : ": " + answer.getMessage())));
		}
		LoyaltyMemberResultDTO result = answer.getResults().stream()
				.filter(r -> r != null && card.equalsIgnoreCase(r.getCardNumber())).findFirst().orElse(null);
		if (result == null) {
			throw new LoyaltyCardException(LoyaltyCardRefusal.needsHeadOffice(card, "no answer for this card"));
		}
		if (!result.isAccepted()) {
			throw new LoyaltyCardException(LoyaltyCardRefusal.fromHeadOffice(result.getCode(), result.getMessage(), card));
		}
		if (LoyaltyMemberResultDTO.MERGED.equals(result.getOutcome()) && result.getMember() != null) {
			LoyaltyMemberCopyDTO holder = result.getMember();
			throw new LoyaltyMemberNetwork.PhoneTakenException(holder.getCardNumber(), holder.getFirstName(),
					holder.getLastName(), holder.getActive());
		}
	}

	/** A member created here is queued for the head office; a change goes through the head office (StoreLoyaltyNetwork). */
	@Override
	public void afterMemberSaved(LoyaltyMember member, boolean created) {
		if (!created) {
			return;
		}
		LoyaltyMemberCopy copy = new LoyaltyMemberCopy();
		copy.setMemberId(member.getId());
		copy.setCardNumber(member.getCardNumber());
		memberCopies.save(copy);
	}

	@Override
	public void afterProgramSaved(LoyaltyProgram program) {
		// refused before LoyaltyService: the program is the head office's
	}

	@Override
	public void beforeProgramDeleted(LoyaltyProgram program) {
		// refused before LoyaltyService: the program is the head office's
	}
}
