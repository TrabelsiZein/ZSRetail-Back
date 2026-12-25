package com.digithink.zsretail.core.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.SignInState;

public interface UserAccountRepository extends _BaseRepository<UserAccount, Long> {

	Optional<UserAccount> findByUsername(String username);

	Optional<UserAccount> findByBadgeCode(String badgeCode);

	/** 3.12.0: read at each request with a token (JwtTokens.check): two columns, not the whole user with their role. */
	@Query("select u.active as active, u.password as password from UserAccount u where u.username = :username")
	Optional<SignInState> findSignInState(@Param("username") String username);

}
