package com.digithink.zsretail.headoffice.paymentmethod.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.paymentmethod.model.HoPaymentMethodChange;

public interface HoPaymentMethodChangeRepository extends JpaRepository<HoPaymentMethodChange, Long> {

	/** The last change first. */
	Page<HoPaymentMethodChange> findAllByOrderByIdDesc(Pageable page);
}
