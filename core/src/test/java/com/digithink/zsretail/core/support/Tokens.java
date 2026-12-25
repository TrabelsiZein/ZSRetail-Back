package com.digithink.zsretail.core.support;

import java.util.Arrays;
import java.util.Optional;
import java.util.function.Function;

import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.JwtTokens;
import com.digithink.zsretail.core.security.SignInKey;
import com.digithink.zsretail.core.security.SignInState;

/** 3.12.0: the tokens of an installation in memory: a key of its own, the users given, read at each check as the database's. */
public final class Tokens {

	private Tokens() {
	}

	public static JwtTokens of(UserAccount... users) {
		return of(login -> Arrays.stream(users).filter(user -> login.equals(user.getUsername())).findFirst());
	}

	public static JwtTokens of(Function<String, Optional<UserAccount>> users) {
		return new JwtTokens(SignInKey.inMemory(), login -> users.apply(login).map(Tokens::state), JwtTokens.DEFAULT_HOURS);
	}

	public static SignInState state(UserAccount user) {
		return new SignInState() {
			@Override
			public Boolean getActive() {
				return user.getActive();
			}

			@Override
			public String getPassword() {
				return user.getPassword();
			}

			@Override
			public Long getRoleId() {
				return user.getAppRole() == null ? null : user.getAppRole().getId();
			}
		};
	}
}
