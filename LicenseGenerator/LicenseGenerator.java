/**
 * ZS Retail POS — License Generator Tool
 * =======================================
 * Standalone Java file (no Maven/build tool needed).
 * Requires: Java 11+, private_key.pem in the same folder.
 *
 * Usage:
 *   java LicenseGenerator.java <company> <installationId> <expiresAt>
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
 * IMPORTANT: Keep private_key.pem SECRET. Never share it or commit it to git.
 */

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Base64;

public class LicenseGenerator {

    /** The version of the licence file: LicenseFile.VERSION of the application. */
    private static final int VERSION = 2;

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("Usage: java LicenseGenerator.java <company> <installationId> <expiresAt>");
            System.err.println("  expiresAt format: YYYY-MM-DD");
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
            + "\"version\":" + VERSION + ","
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

        // Write output
        Path outputPath = freePath("license-" + fileName(company) + "-" + installationId.substring(0, 8));
        Files.writeString(outputPath, licenseJson, StandardOpenOption.CREATE_NEW);

        System.out.println("✅ License generated successfully!");
        System.out.println("   Company  : " + company);
        System.out.println("   Installation ID : " + installationId);
        System.out.println("   Issued   : " + issuedAt);
        System.out.println("   Expires  : " + expiresAt);
        System.out.println("   Output   : " + outputPath.toAbsolutePath());
        System.out.println("");
        System.out.println("📧 Send this file to the customer: it works on that machine only.");
        System.out.println("   Customer uploads it on the Licence page (user menu > Licence).");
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
