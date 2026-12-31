package com.digithink.zsretail.headoffice.storeuser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;

import com.digithink.zsretail.core.security.FactoryPasswords;
import com.digithink.zsretail.core.service.BadgeService;
import com.digithink.zsretail.core.storeuser.StoreUserRefusal;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.storeuser.model.HoRole;
import com.digithink.zsretail.headoffice.storeuser.model.HoUser;
import com.digithink.zsretail.headoffice.storeuser.repository.HoRoleRepository;
import com.digithink.zsretail.headoffice.storeuser.repository.HoUserRepository;
import com.digithink.zsretail.headoffice.storeuser.repository.HoUserStoreRepository;

/**
 * 3.13.1: the badge given to a user of the stores. The database is played here as SQL Server compares two codes (French_CI_AS: any
 * case, "²" is "2", "œ" is "oe"), which H2 does not: a store's unique index refuses the whole list for two such badges.
 */
class HoStoreUserBadgeTest {

	private final HoUserRepository users = mock(HoUserRepository.class);
	private final HoRoleRepository roles = mock(HoRoleRepository.class);
	private final List<HoUser> all = new ArrayList<>();
	private HoStoreUsers page;

	@BeforeEach
	void setUp() {
		HoRole role = new HoRole();
		role.setId(3L);
		when(roles.findById(3L)).thenReturn(Optional.of(role));
		when(users.findAll()).thenReturn(all);
		when(users.findFirstByBadgeCode(anyString())).thenAnswer(call -> all.stream()
				.filter(user -> user.getBadgeCode() != null && compared(user.getBadgeCode()).equals(compared(call.getArgument(0))))
				.findFirst());
		page = new HoStoreUsers(users, roles, mock(HoUserStoreRepository.class), mock(HoStoreUserLists.class),
				mock(HoStoreUserHistory.class), mock(StoreRepository.class), mock(PasswordEncoder.class), mock(FactoryPasswords.class),
				new BadgeService(), mock(PlatformTransactionManager.class));
	}

	private static String compared(String code) {
		return code.toLowerCase().replace('\u00B2', '2').replace("\u0153", "oe");
	}

	private HoUser user(long id, String login, String badge) {
		HoUser user = new HoUser();
		user.setId(id);
		user.setLogin(login);
		user.setName(login);
		user.setRoleId(3L);
		user.setActive(true);
		user.setBadgeCode(badge);
		when(users.findById(id)).thenReturn(Optional.of(user));
		all.add(user);
		return user;
	}

	private void give(HoUser user, String badge) {
		HoStoreUsers.Form form = new HoStoreUsers.Form();
		form.login = user.getLogin();
		form.name = user.getName();
		form.roleId = 3L;
		form.badgeCode = badge;
		page.update(user.getId(), form, "zen");
	}

	@Test
	@DisplayName("A badge the stores' database takes for somebody else's is refused: any case, the superscript 2, the ligature")
	void sameForTheDatabase() {
		user(1, "amel", "AB2");
		user(2, "sami", "Soeur 1");
		HoUser bilel = user(3, "bilel", "OLD");
		for (String[] same : new String[][] { { "AB2", "amel" }, { "ab2", "amel" }, { "AB\u00B2", "amel" }, { "s\u0153ur 1", "sami" } }) {
			StoreUserRefusal refusal = assertThrows(StoreUserRefusal.class, () -> give(bilel, same[0]), same[0]);
			assertEquals(StoreUserRefusal.BADGE_TAKEN, refusal.getCode());
			assertEquals(same[1], refusal.getParams().get("username"));
			assertEquals("OLD 0", bilel.getBadgeCode() + " " + bilel.getBadgeNumber());
		}
	}

	@Test
	@DisplayName("Their own badge written otherwise, a short one, accents and spaces: given, the spaces around it removed")
	void given() {
		HoUser amel = user(1, "amel", "AB2");
		int number = 0;
		for (String badge : Arrays.asList("AB\u00B2", "7", "\u00E9\u00E0'(", "Amira B\u00E9ji 12")) {
			give(amel, "\u00A0" + badge + " ");
			assertEquals(badge + " " + ++number, amel.getBadgeCode() + " " + amel.getBadgeNumber());
		}
	}

	@Test
	@DisplayName("Arabic letters, 51 characters: refused with the rule, the badge kept")
	void refused() {
		HoUser amel = user(1, "amel", "AB2");
		for (String badge : new String[] { "\u0634\u0627\u0631\u0629", new String(new char[51]).replace('\0', 'A') }) {
			StoreUserRefusal refusal = assertThrows(StoreUserRefusal.class, () -> give(amel, badge));
			assertEquals(StoreUserRefusal.BADGE_FORMAT, refusal.getCode());
			assertEquals("1 50", refusal.getParams().get("min") + " " + refusal.getParams().get("max"));
			assertEquals("AB2", amel.getBadgeCode());
		}
	}
}
