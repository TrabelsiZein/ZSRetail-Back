package com.digithink.zsretail.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.service.MachineFingerprintService;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.core.support.Tokens;

/** 3.12.0: the key of an installation: made at its first start, kept in its database, its own even in a copied one, never said. */
class SignInKeyTest {

	private static final AnnotationConfigApplicationContext context = JpaContext.start("signin" + UUID.randomUUID().toString().replace("-", ""),
			"store", Collections.emptyMap());
	private static final JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);

	@AfterAll
	static void close() {
		context.close();
	}

	@BeforeEach
	void aNewDatabase() {
		jdbc.update("delete from sign_in_key");
	}

	private SignInKey start(String machine) {
		MachineFingerprintService fingerprint = mock(MachineFingerprintService.class);
		when(fingerprint.getInstallationId()).thenReturn(machine);
		SignInKey key = new SignInKey(context.getBean(SignInKeyRepository.class), null, fingerprint, context.getBean(DataSource.class));
		key.load();
		return key;
	}

	private String kept() {
		return jdbc.queryForObject("select secret from sign_in_key", String.class);
	}

	@Test
	@DisplayName("The first start makes the key (32 bytes, one row); the next ones keep it: a restart signs nobody out")
	void madeOnce() {
		assertEquals(0, jdbc.queryForObject("select count(*) from sign_in_key", Integer.class));
		UserAccount user = new UserAccount();
		user.setUsername("amal");
		user.setPassword("hash");
		user.setActive(true);
		String token = tokens(start("PC-1"), user).login("/login", user).getToken();
		String first = kept();
		assertEquals(32, Base64.getDecoder().decode(first).length);

		SignInKey again = start("PC-1");
		assertEquals(first, kept());
		assertNull(tokens(again, user).check(token).getRefusal());
		assertEquals(1, jdbc.queryForObject("select count(*) from sign_in_key", Integer.class));
	}

	private static JwtTokens tokens(SignInKey key, UserAccount user) {
		return new JwtTokens(key, login -> java.util.Optional.of(Tokens.state(user)), 10);
	}

	@Test
	@DisplayName("A store installed from a copy of another one's database makes its own key; the first keeps its own")
	void copiedDatabase() {
		start("PC-1");
		String first = kept();
		start("PC-2");
		String second = kept();
		assertNotEquals(first, second);
		start("PC-2");
		assertEquals(second, kept());
		assertEquals(1, jdbc.queryForObject("select count(*) from sign_in_key", Integer.class));
	}

	@Test
	@DisplayName("3.13.0: the machine could not be read at this start: the key stays, nobody signs in again; without a key, one is made and the first"
			+ " start that knows the machine makes the installation's")
	void machineNotRead() {
		start("PC-1");
		String first = kept();
		start(null);
		assertEquals(first, kept());
		start("PC-1");
		assertEquals(first, kept());

		jdbc.update("delete from sign_in_key");
		start(null);
		String meanwhile = kept();
		start(null);
		assertEquals(meanwhile, kept());
		start("PC-1");
		assertNotEquals(meanwhile, kept());
	}

	@Test
	@DisplayName("Several starts at the same moment, a new database or a copied one: one key, the same for all")
	void startsTogether() throws Exception {
		startTogether("PC-1");
		String first = kept();
		startTogether("PC-2");
		assertNotEquals(first, kept());
	}

	private void startTogether(String machine) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(6);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<SignInKey>> starts = new ArrayList<>();
			for (int i = 0; i < 6; i++) {
				starts.add(pool.submit(() -> {
					go.await();
					return start(machine);
				}));
			}
			go.countDown();
			List<String> stamps = new ArrayList<>();
			for (Future<SignInKey> one : starts) {
				stamps.add(one.get().stamp("x"));
			}
			assertEquals(1, stamps.stream().distinct().count(), stamps.toString());
			assertEquals(1, jdbc.queryForObject("select count(*) from sign_in_key", Integer.class));
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	@DisplayName("The key is never said: no log line, no public method or field, nothing in a toString")
	void neverSaid() {
		ch.qos.logback.classic.Logger root = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger("com.digithink");
		ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> capture = new ch.qos.logback.core.read.ListAppender<>();
		capture.start();
		root.addAppender(capture);
		SignInKey key;
		try {
			key = start("PC-1");
		} finally {
			root.detachAppender(capture);
		}
		String secret = kept();
		assertFalse(capture.list.isEmpty(), "the start says a key was made");
		for (ch.qos.logback.classic.spi.ILoggingEvent event : capture.list) {
			assertFalse(event.getFormattedMessage().contains(secret));
		}
		SignInKeyRow row = context.getBean(SignInKeyRepository.class).findAll().get(0);
		assertFalse((key + " " + row).contains(secret));
		for (Class<?> type : Arrays.asList(SignInKey.class, SignInKeyRow.class)) {
			for (Method method : type.getDeclaredMethods()) {
				assertTrue(!Modifier.isPublic(method.getModifiers()) || "inMemory".equals(method.getName()), type.getSimpleName() + "." + method.getName());
			}
		}
	}

	@Test
	@DisplayName("The script's table is the entity's")
	void script() throws Exception {
		Path script = Paths.get("src/main/resources/db/3.12.0/update.sql");
		String sql = new String(Files.readAllBytes(script), StandardCharsets.UTF_8);
		String section = sql.substring(sql.indexOf("-- >>> section sign-in-key"), sql.indexOf("-- <<< section sign-in-key"));
		List<Map<String, Object>> columns = jdbc.queryForList("select lower(column_name) as name, is_nullable as nullable,"
				+ " character_maximum_length as size from information_schema.columns where lower(table_name) = 'sign_in_key'");
		assertEquals(4, columns.size());
		for (Map<String, Object> column : columns) {
			assertEquals("NO", column.get("nullable"));
			assertTrue(section.matches("(?s).*\\b" + column.get("name") + " [a-z0-9]+(\\([0-9]+\\))? not null.*"), column + " in " + section);
		}
		assertTrue(section.contains("secret varchar(64)") && section.contains("made_for varchar(64)"));
	}
}
