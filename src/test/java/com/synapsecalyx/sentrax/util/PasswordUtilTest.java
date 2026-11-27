package com.synapsecalyx.sentrax.util;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class PasswordUtilTest {

    @Test
    public void hashUsesBCryptWithPerUserRandomSalt() {
        String first = PasswordUtil.hash("analyst123", 10);
        String second = PasswordUtil.hash("analyst123", 10);

        assertTrue("Expected BCrypt prefix", first.startsWith("$2a$10$"));
        assertNotEquals("Salted hashes of the same password must differ", first, second);
        assertTrue(PasswordUtil.matches("analyst123", first));
        assertTrue(PasswordUtil.matches("analyst123", second));
    }

    @Test
    public void matchesRejectsWrongNullAndLegacySha256Hashes() {
        String bcryptHash = PasswordUtil.hash("SecretPass!9", 10);

        assertFalse(PasswordUtil.matches("wrong-pass", bcryptHash));
        assertFalse(PasswordUtil.matches("", bcryptHash));
        assertFalse(PasswordUtil.matches(null, bcryptHash));
        assertFalse(PasswordUtil.matches("SecretPass!9", null));
        assertFalse(PasswordUtil.matches("SecretPass!9", ""));
        assertFalse(PasswordUtil.matches("SecretPass!9", "not-a-bcrypt-hash"));

        // Legacy unsalted SHA-256 Base64 hash for "analyst123" must no longer be accepted.
        assertFalse(PasswordUtil.matches("analyst123", "ICSXSUEtc6P1eZ9vHc+RDntKo85N4TOx+KY8BEeSpOk="));
    }

    @Test(expected = IllegalArgumentException.class)
    public void hashRejectsEmptyPassword() {
        PasswordUtil.hash("");
    }

    @Test
    public void schemaDemoAnalystAndAdminHashesMatchDemoPasswords() throws Exception {
        String schemaSql = Files.readString(Path.of("schema.sql"));
        int first = schemaSql.indexOf("$2a$");
        assertTrue("schema.sql should contain BCrypt hash for demo analyst", first > 0);
        String analystHash = schemaSql.substring(first, first + 60);
        assertTrue("schema.sql analyst hash must verify against 'analyst123'",
                PasswordUtil.matches("analyst123", analystHash));

        int second = schemaSql.indexOf("$2a$", first + 60);
        assertTrue("schema.sql should contain BCrypt hash for demo admin", second > first);
        String adminHash = schemaSql.substring(second, second + 60);
        assertTrue("schema.sql admin hash must verify against 'admin123'",
                PasswordUtil.matches("admin123", adminHash));
    }
}
