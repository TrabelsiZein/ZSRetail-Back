package com.digithink.zsretail.store.seller.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.store.seller.model.Seller;

/** 3.7.0, sellers: the store's sellers (docs/modules/sellers.md). */
public interface SellerRepository extends JpaRepository<Seller, Long> {

	Optional<Seller> findByCode(String code);

	Optional<Seller> findByCardNumber(String cardNumber);

	/** The list of the page: active first, then by name. */
	@Query("select s from Seller s order by case when s.active = false then 1 else 0 end, s.name, s.code")
	List<Seller> findAllForList();

	/** The till's list: the active sellers, by name. */
	@Query("select s from Seller s where s.active is null or s.active = true order by s.name, s.code")
	List<Seller> findActive();

	/** How many active sellers, as {@link #findActive}. */
	@Query("select count(s) from Seller s where s.active is null or s.active = true")
	long countActive();

	/** The card numbers of the range (VND-...), for the next number. */
	@Query("select s.cardNumber from Seller s where s.cardNumber like :pattern")
	List<String> cardNumbersLike(@Param("pattern") String pattern);

	/** The sellers of these ids (a ticket's lines, read back), any state. */
	List<Seller> findByIdIn(Collection<Long> ids);
}
