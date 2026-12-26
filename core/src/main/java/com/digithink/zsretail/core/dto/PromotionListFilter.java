package com.digithink.zsretail.core.dto;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;

import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionKind;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;

import lombok.Data;

/** 3.11.0: the filters of the promotions list (GET /promotion/paginated), each optional (null: no filter), all together. */
@Data
public class PromotionListFilter {

	/** The free search: code, name, description, amounts. */
	private String search;
	/** true: active, false: inactive. */
	private Boolean active;
	/** "Réservée à": public, members, reserved or a convention's id. */
	private String convention;
	/** The period: the promotions valid at least one day from the one to the other, both included; one alone is a limit alone. */
	@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
	private LocalDate from;
	@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
	private LocalDate to;
	private PromotionType type;
	/** 3.12.0: PROGRESSIVE or LINKED ("Avantage sur d'autres articles"), the kinds the type does not tell apart. */
	private PromotionKind kind;
	/** The target level. */
	private PromotionScope scope;
	/** The soldé condition; ALL: the promotions without one. */
	private PromotionClearance clearance;
	/** true: asked at the till by their code; false: automatic. */
	private Boolean requiresCode;
	/** A head office: the promotions this store receives, those for every store included. Ignored on a store. */
	private Long storeId;
	/** The promotions that reach this item, by any level (PromotionsOfItem). */
	private Long itemId;
	/** The same for every variant of an ERP item number; with itemId, itemId alone counts. */
	private String navItemNo;
	/** The state today (the server's date): in force, to come, ended, switched off. */
	private State state;

	/**
	 * CURRENT: active and valid today (no start or started, no end or not ended); UPCOMING: active, starts after today;
	 * ENDED: its end date passed, active or not; DISABLED: switched off. ENDED and DISABLED may meet.
	 */
	public enum State {
		CURRENT, UPCOMING, ENDED, DISABLED
	}
}
