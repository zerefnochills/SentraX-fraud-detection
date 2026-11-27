package com.synapsecalyx.sentrax.testsupport;

import com.synapsecalyx.sentrax.db.DBConnection;
import com.zaxxer.hikari.HikariConfig;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Configures an isolated H2 in-memory database (MySQL compatibility mode)
 * backed by HikariCP for integration tests.
 */
public final class TestDatabaseSupport {

    public static final String TEST_JDBC_URL =
            "jdbc:h2:mem:sentrax_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=TRANSACTION;DB_CLOSE_DELAY=-1";

    private TestDatabaseSupport() {
    }

    public static void initPoolAndSchema() {
        initPoolAndSchema(8);
    }

    public static void initPoolAndSchema(int maxPoolSize) {
        HikariConfig config = new HikariConfig();
        config.setPoolName("SentraX-Test-HikariPool");
        config.setJdbcUrl(TEST_JDBC_URL);
        config.setUsername("sa");
        config.setPassword("");
        config.setDriverClassName("org.h2.Driver");
        config.setMaximumPoolSize(maxPoolSize);
        config.setMinimumIdle(2);
        config.setConnectionTimeout(5_000L);
        DBConnection.configure(config);
        resetSchema();
    }

    public static void resetSchema() {
        try (Connection conn = DBConnection.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("DROP TABLE IF EXISTS audit_log");
            st.execute("DROP TABLE IF EXISTS fraud_rule_config");
            st.execute("DROP TABLE IF EXISTS alert");
            st.execute("DROP TABLE IF EXISTS transaction");
            st.execute("DROP TABLE IF EXISTS customer");
            st.execute("DROP TABLE IF EXISTS app_user");

            st.execute("CREATE TABLE app_user ("
                    + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                    + "username VARCHAR(50) NOT NULL UNIQUE, "
                    + "password_hash VARCHAR(255) NOT NULL, "
                    + "full_name VARCHAR(100) NOT NULL, "
                    + "role VARCHAR(20) NOT NULL DEFAULT 'ANALYST'"
                    + ")");

            st.execute("CREATE TABLE customer ("
                    + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                    + "full_name VARCHAR(100) NOT NULL, "
                    + "email VARCHAR(100), "
                    + "home_location VARCHAR(100), "
                    + "registered_device_id VARCHAR(100), "
                    + "risk_tier VARCHAR(20) NOT NULL DEFAULT 'STANDARD'"
                    + ")");

            st.execute("CREATE TABLE transaction ("
                    + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                    + "customer_id BIGINT NOT NULL, "
                    + "amount DECIMAL(12,2) NOT NULL, "
                    + "currency VARCHAR(10) NOT NULL, "
                    + "merchant VARCHAR(100), "
                    + "location VARCHAR(100), "
                    + "device_id VARCHAR(100), "
                    + "txn_time DATETIME NOT NULL, "
                    + "status VARCHAR(20) NOT NULL DEFAULT 'PENDING', "
                    + "risk_score DOUBLE NOT NULL DEFAULT 0, "
                    + "risk_level VARCHAR(20) NOT NULL DEFAULT 'SAFE', "
                    + "reviewed_by VARCHAR(50), "
                    + "reviewed_at DATETIME, "
                    + "resolution_note VARCHAR(255), "
                    + "CONSTRAINT fk_transaction_customer FOREIGN KEY (customer_id) REFERENCES customer(id)"
                    + ")");

            st.execute("CREATE TABLE alert ("
                    + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                    + "transaction_id BIGINT NOT NULL, "
                    + "rule_name VARCHAR(100) NOT NULL, "
                    + "message VARCHAR(255) NOT NULL, "
                    + "created_at DATETIME NOT NULL, "
                    + "resolved BOOLEAN NOT NULL DEFAULT FALSE, "
                    + "resolved_by VARCHAR(50), "
                    + "resolved_at DATETIME, "
                    + "CONSTRAINT fk_alert_transaction FOREIGN KEY (transaction_id) REFERENCES transaction(id)"
                    + ")");

            st.execute("CREATE TABLE fraud_rule_config ("
                    + "rule_name VARCHAR(100) PRIMARY KEY, "
                    + "weight DOUBLE NOT NULL, "
                    + "enabled BOOLEAN NOT NULL DEFAULT TRUE, "
                    + "threshold_value DOUBLE, "
                    + "window_minutes INT, "
                    + "updated_by VARCHAR(50), "
                    + "updated_at DATETIME"
                    + ")");

            st.execute("CREATE TABLE audit_log ("
                    + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                    + "actor VARCHAR(50) NOT NULL, "
                    + "action VARCHAR(50) NOT NULL, "
                    + "target VARCHAR(100), "
                    + "details VARCHAR(255), "
                    + "created_at DATETIME NOT NULL"
                    + ")");
        } catch (SQLException e) {
            throw new RuntimeException("Failed to initialize test schema.", e);
        }
    }

    public static int countRows(String tableName) {
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM " + tableName);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to count rows in " + tableName, e);
        }
    }
}
