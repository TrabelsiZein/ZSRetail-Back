package com.digithink.zsretail.core.model;

import java.time.LocalDate;
import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model.enumeration.RecordOrigin;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Loyalty member entity - represents loyalty cardholders.
 * Completely independent from Customer; any walk-in person can have a loyalty card.
 * Optionally linked to a formal Customer for reporting purposes.
 * 3.7.0 (loyalty members step 1): the index ix_loyalty_member_phone (the phone uniqueness check reads the members by
 * phone at each enrolment; before, it scanned the table), and the names in nvarchar (an Arabic name was stored as "?").
 */
@Entity
@Table(name = "loyalty_member", indexes = { @Index(name = "ix_loyalty_member_phone", columnList = "phone"),
		// 3.8.0, loyalty member levels F2: the Members page's count per level and its level filter
		@Index(name = "ix_loyalty_member_level_name", columnList = "level_name") })
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class LoyaltyMember extends _BaseEntity {

	@Column(name = "card_number", nullable = false, unique = true, length = 50)
	private String cardNumber;

	@Nationalized
	@Column(name = "first_name", nullable = false, length = 100)
	private String firstName;

	@Nationalized
	@Column(name = "last_name", nullable = false, length = 100)
	private String lastName;

	@Column(length = 30)
	private String phone;

	@Column(length = 150)
	private String email;

	@Column(name = "birth_date")
	private LocalDate birthDate;

	/** Optional link to a formal Customer (e.g. company employee with loyalty card) */
	@ManyToOne
	@JoinColumn(name = "customer_id")
	private Customer customer;

	@ManyToOne
	@JoinColumn(name = "member_function_id")
	private MemberFunction memberFunction;

	@Column(name = "loyalty_points", nullable = false)
	private Integer loyaltyPoints = 0;

	@Column(name = "total_points_earned", nullable = false)
	private Integer totalPointsEarned = 0;

	@Column(name = "total_points_redeemed", nullable = false)
	private Integer totalPointsRedeemed = 0;

	/**
	 * 3.6.0, loyalty rule D: when the member first converted points (the first REDEEMED movement); null: never. Set by
	 * LoyaltyService.redeemPoints, at a head office by the REDEEMED movements the stores send, at a store whose loyalty
	 * the head office owns by the copies down too (the earliest wins). Never cleared, a return included.
	 */
	@Column(name = "first_conversion_at")
	private LocalDateTime firstConversionAt;

	/**
	 * 3.8.0, loyalty member levels (B2): the name of the member's level in the active programme's list; null: none yet
	 * (levels off, or a member of before not moved since). Set by LoyaltyService after each balance change while the
	 * programme's levels are on (LoyaltyLevels.afterBalanceChange), and at the enrolment (the level at 0).
	 */
	@Nationalized
	@Column(name = "level_name", length = LoyaltyProgramLevel.NAME_MAX)
	private String levelName;

	/**
	 * 3.8.0, loyalty member levels (B2): the last sale that moved the member's points (earned or spent), levels on only;
	 * null: none since. Read by the levels' validity (a later step); a return or an adjustment never sets it.
	 */
	@Column(name = "last_purchase_at")
	private LocalDateTime lastPurchaseAt;

	/** Reserved for future ERP synchronization */
	@Column(name = "erp_external_id")
	private String erpExternalId;

	/**
	 * Head office plan, step 4: on a store whose loyalty is owned by the head office, HEAD_OFFICE for a member of the
	 * network register (received from the head office, or enrolled here and sent up); null or LOCAL for a member made
	 * before the switch, set inactive at the first pull. Null everywhere else.
	 */
	@Enumerated(EnumType.STRING)
	@Column(length = 20)
	private RecordOrigin origin;

	/**
	 * 3.3.0, communication step 5: the member accepts to receive messages (SMS, WhatsApp, e-mail). A member field like
	 * the phone, with the module on or off; no by default. Changed only through {@link MessageConsent#apply}, which
	 * keeps the date and the user of the last change.
	 */
	@Column(name = "message_consent", nullable = false, columnDefinition = "bit default 0")
	private Boolean messageConsent = Boolean.FALSE;

	/** Step 5: when the consent last changed (null: never given nor withdrawn). */
	@Column(name = "message_consent_at")
	private LocalDateTime messageConsentAt;

	/** Step 5: who changed it last (a user, or a store through the head office). */
	@Nationalized
	@Column(name = "message_consent_by", length = 100)
	private String messageConsentBy;
}
