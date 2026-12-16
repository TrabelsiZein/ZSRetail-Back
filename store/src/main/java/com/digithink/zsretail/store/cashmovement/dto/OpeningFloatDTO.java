package com.digithink.zsretail.store.cashmovement.dto;

import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.2.0, the opening amount: the float proposed to a session (GET /cashier-session/opening-proposal before the opening;
 * then the session's details, tickets and the Journal's day with openingCash and openingGap).
 */
@Data
@NoArgsConstructor
public class OpeningFloatDTO {
	private Double proposedFloat;
	private Long sourceSessionId;
	private String sourceSessionNumber;

	/** 3.9.0: true when the float proposed is the fixed opening amount of General setup (no source session); else absent. */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Boolean fixedAmount;

	/** When the source session was verified (the float left then). */
	@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
	private LocalDateTime sourceVerifiedAt;

	/** The session that received it; null on a proposal. */
	private Long sessionId;
	private String sessionNumber;
	/** Whose écart it is: the session's cashier, or (3.9.0) the user who opened it for a POS machine. */
	private String cashierName;
	private String posMachineName;

	@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
	private LocalDateTime openedAt;

	/** The opening cash typed; null on a proposal. */
	private Double openingCash;
	/** openingCash - proposedFloat; null on a proposal. */
	private Double openingGap;

	/**
	 * 3.2.0, the differences, step A, on a proposal: the previous session of the drawer when it is closed and not verified
	 * (then nothing is proposed: proposedFloat null; 3.9.0: or the fixed opening amount). Absent otherwise.
	 */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private OpeningUnverifiedDTO unverifiedPrevious;

	/** Step A, with unverifiedPrevious: true when the store refuses the opening (VERIFY_PREVIOUS_SESSION_BEFORE_OPENING). */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Boolean verifyPreviousRequired;
}
