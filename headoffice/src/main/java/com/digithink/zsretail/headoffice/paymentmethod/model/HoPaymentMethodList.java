package com.digithink.zsretail.headoffice.paymentmethod.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): the list of payment methods a head office sends to its stores: one row, created when a user validates the
 * list. No row: nothing is sent.
 */
@Entity
@Table(name = "ho_payment_method_list")
@Data
@NoArgsConstructor
public class HoPaymentMethodList {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private LocalDateTime validatedAt;

	@Nationalized
	@Column(nullable = false)
	private String validatedBy;

	/** The version announced to the stores (PaymentMethodListDTO). */
	@Column(nullable = false, length = 16)
	private String version;

	/** When this version was made: the last change of the list. */
	@Column(nullable = false)
	private LocalDateTime changedAt;
}
