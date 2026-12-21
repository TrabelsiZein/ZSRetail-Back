package com.digithink.zsretail.store.cashcount.dto;

import java.math.BigDecimal;

import com.digithink.zsretail.store.cashcount.model.CashCountDetail;
import com.digithink.zsretail.store.cashcount.model.DenominationType;

import lombok.Getter;

/** 3.11.0: how many of one note or coin a count found, in the session's details (CashCountDetails.show). */
@Getter
public class CountedDenominationDTO {

	private final DenominationType type;
	private final BigDecimal value;
	private final int quantity;

	public CountedDenominationDTO(CashCountDetail line) {
		this.type = line.getType();
		this.value = line.getFaceValue();
		this.quantity = line.getQuantity();
	}
}
