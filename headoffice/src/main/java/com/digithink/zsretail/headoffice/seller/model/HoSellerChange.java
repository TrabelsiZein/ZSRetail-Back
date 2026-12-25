package com.digithink.zsretail.headoffice.seller.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.seller.SellerRules;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): one change of the head office's sellers: who, when, what, as HoPaymentMethodChange (the event log is a store's). Only
 * added, never changed: the code and the name are the ones of that day.
 */
@Entity
@Table(name = "ho_seller_change")
@Data
@NoArgsConstructor
public class HoSellerChange {

	public enum Action {
		/** The list was declared ready for the stores. */
		VALIDATED, CREATED, CHANGED, SWITCHED_ON, SWITCHED_OFF, CARD_REPLACED, DELETED
	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "changed_at", nullable = false)
	private LocalDateTime changedAt;

	@Nationalized
	@Column(name = "changed_by", nullable = false)
	private String changedBy;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private Action action;

	/** The seller after the change; null: the validation. */
	@Nationalized
	@Column(name = "seller_code", length = SellerRules.CODE_LENGTH)
	private String sellerCode;

	@Nationalized
	@Column(name = "seller_name", length = SellerRules.NAME_LENGTH)
	private String sellerName;

	/** JSON [{field, old, new}]: code, name, cardNumber, stores (their codes, or ALL); a null is absent. */
	@Nationalized
	@Column(name = "changes", length = Integer.MAX_VALUE)
	private String changes;
}
