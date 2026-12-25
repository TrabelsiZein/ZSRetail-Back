package com.digithink.zsretail.headoffice.seller.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.digithink.zsretail.headoffice.seller.model.HoSellerChange;

public interface HoSellerChangeRepository extends JpaRepository<HoSellerChange, Long> {

	/** The last change first. */
	Page<HoSellerChange> findAllByOrderByIdDesc(Pageable page);
}
