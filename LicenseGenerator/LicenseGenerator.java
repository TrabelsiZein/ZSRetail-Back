/**
 * ZS Retail POS — License Generator Tool
 * =======================================
 * Standalone Java file (no Maven/build tool needed).
 * Requires: Java 11+, private_key.pem in the same folder.
 *
 * Usage:
 *   java LicenseGenerator.java <company> <installationId> <expiresAt> [--old]
 *
 * Examples:
 *   java LicenseGenerator.java "ABC Store" "A1B2C3...F9" "2027-03-25"
 *   java LicenseGenerator.java "My Dev Machine" "A1B2C3...F9" "2099-12-31"
 *
 * Output:
 *   license-<company>-<first 8 characters of the installationId>.json — to upload on the Licence page of that machine.
 *   A file that exists is never written over: the next one ends with -2, -3...
 *
 * 3.13.0: the licence has a version (2), and the installationId is the one the Licence page of 3.13.0 or later shows.
 * An ID copied from an older version is not the ID of the machine any more.
 *
 * 3.13.1, --old: the old format, for a machine whose Licence page shows no ID. Its installationId is the OLD one: the Licence page of 3.12.0
 * or before, or the log of 3.13.1 ("Old machine ID"). Taken by the application until 2027-02-28: a later end is cut to that day.
 *
 * The register: licences-given.tsv, in this folder, one line per licence made (date, ID, end, company, file). Never committed
 * (.gitignore): it names the customers and their machines. An ID already given to ANOTHER company is said in a WARNING and the
 * licence is made all the same: one machine has one ID, so the same ID for two companies is an ID copied from the wrong page, or
 * two PCs whose hardware says the same.
 *
 * IMPORTANT: Keep private_key.pem SECRET. Never share it or commit it to git.
 */

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

public class LicenseGenerator {

    /** The version of the licence file: LicenseFile.VERSION of the application. */
    private static final int VERSION = 2;

    /** The last day of the old format: LicenseFile.OLD_FORMAT_END of the application. */
    private static final LocalDate OLD_FORMAT_END = LocalDate.of(2027, 2, 28);

    /** The licences made here: date, ID, end, company and file, separated by a tab. Local, never committed. */
    private static final Path REGISTER = Path.of("licences-given.tsv");

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("Usage: java LicenseGenerator.java <company> <installationId> <expiresAt> [--old]");
            System.err.println("  expiresAt format: YYYY-MM-DD");
            System.err.println("  --old: the old format, with the OLD ID of the machine, until " + OLD_FORMAT_END + " at the latest");
            System.err.println("");
            System.err.println("Examples:");
            System.err.println("  java LicenseGenerator.java \"ABC Store\" \"A1B2C3...F9\" \"2027-03-25\"");
            System.err.println("  java LicenseGenerator.java \"Dev Machine\" \"A1B2C3...F9\" \"2099-12-31\"");
            System.exit(1);
        }

        String company   = args[0];
        String installationId = args[1].trim().toUpperCase();
        String expiresAt = args[2];
        String issuedAt  = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE);
        boolean old      = args.length > 3 && args[3].equals("--old");

        if (company.isBlank()) {
            refuse("the company is empty.");
        }
        if (!installationId.matches("[0-9A-F]{64}")) {
            refuse("the installationId has 64 characters, 0 to 9 and A to F; this one has " + installationId.length()
                    + ". Copy it with the button of the Licence page.");
        }
        // Validate date format
        if (LocalDate.parse(expiresAt).isBefore(LocalDate.now())) { // parse throws if invalid
            refuse(expiresAt + " is already passed, the application would refuse this licence.");
        }
        if (old && LocalDate.now().isAfter(OLD_FORMAT_END)) {
            refuse("the old format is not taken any more since " + OLD_FORMAT_END + ".");
        }
        if (old && LocalDate.parse(expiresAt).isAfter(OLD_FORMAT_END)) {
            System.out.println("The old format ends on " + OLD_FORMAT_END + ": " + expiresAt + " is cut to that day.");
            expiresAt = OLD_FORMAT_END.toString();
        }

        // Load private key
        Path keyPath = Path.of("private_key.pem");
        if (!Files.exists(keyPath)) {
            System.err.println("ERROR: private_key.pem not found in current directory.");
            System.err.println("Make sure you run this tool from the LicenseGenerator folder.");
            System.exit(1);
        }

        String pem = Files.readString(keyPath)
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");

        byte[] keyBytes = Base64.getDecoder().decode(pem);
        PrivateKey privateKey = KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(keyBytes));

        // Build data JSON (compact, deterministic key order for reliable signing)
        String dataJson = "{"
            + (old ? "" : "\"version\":" + VERSION + ",")
            + "\"company\":\"" + escape(company) + "\","
            + "\"installationId\":\"" + escape(installationId) + "\","
            + "\"issuedAt\":\"" + issuedAt + "\","
            + "\"expiresAt\":\"" + expiresAt + "\""
            + "}";

        // Sign
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(privateKey);
        sig.update(dataJson.getBytes(StandardCharsets.UTF_8));
        String signature = Base64.getEncoder().encodeToString(sig.sign());

        // Build final license JSON
        String licenseJson = "{\n"
            + "  \"data\": " + dataJson + ",\n"
            + "  \"signature\": \"" + signature + "\"\n"
            + "}";

        // Read before the licence is written: what the register says of this ID is about the licences of before
        List<String[]> givenToOthers = givenToOthers(company, installationId);

        // Write output
        Path outputPath = freePath("license-" + fileName(company) + "-" + installationId.substring(0, 8));
        Files.writeString(outputPath, licenseJson, StandardOpenOption.CREATE_NEW);
        register(issuedAt, installationId, expiresAt, company, outputPath);

        System.out.println("✅ License generated successfully!");
        System.out.println("   Company  : " + company);
        System.out.println("   Installation ID : " + installationId);
        if (old) {
            System.out.println("   Format   : OLD, the ID must be the old one of the machine");
        }
        System.out.println("   Issued   : " + issuedAt);
        System.out.println("   Expires  : " + expiresAt);
        System.out.println("   Output   : " + outputPath.toAbsolutePath());
        System.out.println("");
        System.out.println("📧 Send this file to the customer: it works on that machine only.");
        System.out.println("   Customer uploads it on the Licence page (user menu > Licence).");

        if (!givenToOthers.isEmpty()) {
            System.err.println("");
            System.err.println("WARNING: this installationId already has a licence made for ANOTHER company:");
            for (String[] line : givenToOthers) {
                System.err.println("   " + line[0] + "  \"" + line[3] + "\", until " + line[2] + (line.length > 4 ? "  (" + line[4] + ")" : ""));
            }
            System.err.println("   One machine has one ID. Check that the ID was copied from the Licence page of the right machine;");
            System.err.println("   two PCs that show the same ID have hardware numbers that say the same: tell the support before sending.");
            System.err.println("   The licence was made all the same.");
        }
    }

    /** The lines of the register that have this ID and another company; a register that is not there or cannot be read: none. */
    private static List<String[]> givenToOthers(String company, String installationId) {
        List<String[]> others = new ArrayList<>();
        if (!Files.exists(REGISTER)) {
            return others;
        }
        try {
            for (String line : Files.readAllLines(REGISTER, StandardCharsets.UTF_8)) {
                String[] fields = line.split("\t");
                if (fields.length >= 4 && fields[1].equalsIgnoreCase(installationId) && !sameCompany(fields[3], company)) {
                    others.add(fields);
                }
            }
        } catch (IOException | UncheckedIOException e) {
            System.err.println("WARNING: the register " + REGISTER + " could not be read (" + e.getMessage() + "): this ID was not looked for in it.");
        }
        return others;
    }

    /** One more line; the licence is made, a register that cannot be written is said and stops nothing. */
    private static void register(String issuedAt, String installationId, String expiresAt, String company, Path file) {
        String line = String.join("\t", issuedAt, installationId, expiresAt, oneLine(company), file.getFileName().toString()) + System.lineSeparator();
        try {
            Files.writeString(REGISTER, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("WARNING: the register " + REGISTER + " could not be written (" + e.getMessage() + "): add this licence to it by hand.");
        }
    }

    /** "Para Fendri", "para  fendri " and "PARA FENDRI" are one company. */
    private static boolean sameCompany(String a, String b) {
        return oneLine(a).toLowerCase(Locale.ROOT).equals(oneLine(b).toLowerCase(Locale.ROOT));
    }

    private static String oneLine(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }

    private static void refuse(String why) {
        System.err.println("ERROR: " + why + " No licence was made.");
        System.exit(1);
    }

    /** The company as a file name: no accent, everything but letters and digits is a dash. */
    private static String fileName(String company) {
        String name = java.text.Normalizer.normalize(company, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .replaceAll("[^\\p{L}\\p{N}]+", "-").replaceAll("^-+|-+$", "");
        return name.isEmpty() ? "company" : name;
    }

    private static Path freePath(String name) {
        Path path = Path.of(name + ".json");
        for (int i = 2; Files.exists(path); i++) {
            path = Path.of(name + "-" + i + ".json");
        }
        return path;
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
