package com.digithink.zsretail.headoffice.paymentmethod.repository;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import com.digithink.zsretail.headoffice.paymentmethod.model.HoPaymentMethodChange;

public interface HoPaymentMethodChangeRepository extends JpaRepository<HoPaymentMethodChange, Long>, JpaSpecificationExecutor<HoPaymentMethodChange> {

	/** The last change first. */
	Page<HoPaymentMethodChange> findAllByOrderByIdDesc(Pageable page);

	/** Who appears in the history, for its filter (ChangeFilter). */
	@Query("select distinct c.changedBy from HoPaymentMethodChange c order by c.changedBy")
	List<String> people();
}
