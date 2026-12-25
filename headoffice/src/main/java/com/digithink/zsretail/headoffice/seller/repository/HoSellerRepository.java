package com.digithink.zsretail.headoffice.seller.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.digithink.zsretail.headoffice.seller.model.HoSeller;

public interface HoSellerRepository extends JpaRepository<HoSeller, Long> {

	Optional<HoSeller> findByCode(String code);

	List<HoSeller> findByActiveTrue();

	@Query("select s.cardNumber from HoSeller s")
	List<String> cardNumbers();
}
