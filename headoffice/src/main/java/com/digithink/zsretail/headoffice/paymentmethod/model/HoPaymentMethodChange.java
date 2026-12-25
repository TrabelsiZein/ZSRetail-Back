package com.digithink.zsretail.headoffice.paymentmethod.model;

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

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): one change of the head office's payment methods: who, when, what. Only added, never changed: the codes and names
 * are the ones of that day.
 */
@Entity
@Table(name = "ho_payment_method_change")
@Data
@NoArgsConstructor
public class HoPaymentMethodChange {

	public enum Action {
		/** The list was declared ready for the stores. */
		VALIDATED,
		METHOD_CREATED, METHOD_CHANGED, METHOD_DELETED,
		/** An accepted ticket of the method; subject: its code. */
		TICKET_CREATED, TICKET_CHANGED, TICKET_DELETED,
		/** A setting of the cards; subject: its code in General setup. */
		SETTING_CHANGED
	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private LocalDateTime changedAt;

	@Nationalized
	@Column(nullable = false)
	private String changedBy;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private Action action;

	/** The method's code after the change; null: not about one method. */
	@Nationalized
	private String methodCode;

	@Nationalized
	private String methodName;

	@Nationalized
	private String subject;

	/** JSON [{field, old, new}]: the fields that changed, by their name in the API; a null is absent. */
	@Nationalized
	@Column(name = "changes", length = Integer.MAX_VALUE)
	private String changes;
}
