package com.digithink.zsretail.headoffice.seller.repository;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import com.digithink.zsretail.headoffice.seller.model.HoSellerChange;

public interface HoSellerChangeRepository extends JpaRepository<HoSellerChange, Long>, JpaSpecificationExecutor<HoSellerChange> {

	/** The last change first. */
	Page<HoSellerChange> findAllByOrderByIdDesc(Pageable page);

	/** Who appears in the history, for its filter (ChangeFilter). */
	@Query("select distinct c.changedBy from HoSellerChange c order by c.changedBy")
	List<String> people();
}
