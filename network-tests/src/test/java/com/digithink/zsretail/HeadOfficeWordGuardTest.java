package com.digithink.zsretail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.support.Repo;
import com.digithink.zsretail.core.tickettemplate.service.TicketTemplateService;

/**
 * 3.12.0: a French text the user reads says "headoffice", never the word it replaced (Zein, 2026-12-25). Read: the code of
 * every project (comments excepted) and the script db/3.12.0; the scripts of the versions before are not touched. The legal
 * address of a company ("... social") is allowed. The screens have the same check (tools/headoffice-word-check.mjs).
 */
class HeadOfficeWordGuardTest {

	private static final Pattern WORD = Pattern.compile("(?i)\\bsieges?\\b(?!\\s+socia)");

	static boolean found(String text) {
		return WORD.matcher(Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")).find();
	}

	private static String read(Path file) throws IOException {
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
	}

	@Test
	@DisplayName("3.12.0: no French text of the back end says the old word for the head office")
	void headofficeInEveryText() throws IOException {
		assertTrue(found("Refus\u00e9 par le si\u00e8ge") && found("SI\u00c8GE") && found("les sieges"));
		assertTrue(!found("Si\u00e8ge social") && !found("Refus\u00e9 par le headoffice"));
		List<String> problems = new ArrayList<>();
		int files = 0;
		for (String project : Repo.projects()) {
			Path start = Repo.ROOT.resolve(project + "/src/main/java");
			if (!Files.isDirectory(start)) {
				continue;
			}
			List<Path> sources;
			try (Stream<Path> walk = Files.walk(start)) {
				sources = walk.filter(file -> file.toString().endsWith(".java")).collect(Collectors.toList());
			}
			for (Path file : sources) {
				files++;
				for (String line : read(file).split("\n")) {
					String code = line.trim();
					if (!code.startsWith("*") && !code.startsWith("/*") && !code.startsWith("//") && found(code)) {
						problems.add(file.getFileName() + ": " + code);
					}
				}
			}
		}
		for (String line : script().split("\n")) {
			if (found(line)) {
				problems.add("db/3.12.0/update.sql: " + line.trim());
			}
		}
		assertEquals(Collections.emptyList(), problems, "write \"headoffice\"");
		assertTrue(files > 500, files + " files read");
	}

	@Test
	@DisplayName("3.12.0: the name saved with the ticket templates is corrected, only where it is the old one")
	void savedNameCorrected() throws IOException {
		assertEquals("headoffice", TicketTemplateService.HEAD_OFFICE_BY);
		String whole = script();
		int start = whole.indexOf("-- >>> section headoffice-word");
		int end = whole.indexOf("-- <<< section headoffice-word");
		assertTrue(start >= 0 && end > start, "the section headoffice-word");
		String code = whole.substring(start, end).replaceAll("(?m)--.*$", "").replaceAll("\\s+", " ");
		assertTrue(code.contains("IF OBJECT_ID(N'ticket_template', N'U') IS NOT NULL"));
		assertTrue(code.contains("IF OBJECT_ID(N'ticket_template_saved', N'U') IS NOT NULL"));
		String old = " = N'si' + NCHAR(232) + N'ge';";
		for (String update : new String[] { "ticket_template SET created_by = 'headoffice' WHERE created_by",
				"ticket_template SET updated_by = 'headoffice' WHERE updated_by",
				"ticket_template_saved SET template_updated_by = 'headoffice' WHERE template_updated_by" }) {
			assertTrue(code.contains("UPDATE " + update + old), update);
		}
		assertEquals(3, code.split("UPDATE ", -1).length - 1, "nothing else is changed");
	}

	private static String script() throws IOException {
		return read(Repo.ROOT.resolve("core/src/main/resources/db/3.12.0/update.sql"));
	}
}
