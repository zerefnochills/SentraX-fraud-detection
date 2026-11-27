package com.synapsecalyx.sentrax.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Pooled JDBC connection and transaction manager backed by HikariCP.
 *
 * <p>Configuration is loaded from {@code /db.properties} on the classpath
 * with sensible defaults, or supplied explicitly via {@link #configure(HikariConfig)}
 * (e.g. for integration tests). {@link #executeInTransaction(TransactionWork)} binds
 * a single connection with {@code autoCommit=false} to the current thread so DAOs
 * automatically participate in the same atomic transaction.</p>
 */
public final class DBConnection {

    private static final Logger LOGGER = Logger.getLogger(DBConnection.class.getName());
    private static final String CONFIG_FILE = "/db.properties";
    private static final ThreadLocal<Connection> TX_CONNECTION = new ThreadLocal<>();

    private static volatile HikariDataSource dataSource;

    @FunctionalInterface
    public interface TransactionWork<T> {
        T execute() throws Exception;
    }

    @FunctionalInterface
    public interface VoidTransactionWork {
        void execute() throws Exception;
    }

    private DBConnection() {
    }

    /**
     * Replaces the active pool with a new {@link HikariDataSource} built from {@code config}.
     * Any existing pool is closed first.
     */
    public static synchronized void configure(HikariConfig config) {
        if (config == null) {
            throw new IllegalArgumentException("HikariConfig must not be null.");
        }
        shutdown();
        dataSource = new HikariDataSource(config);
    }

    /**
     * Convenience configuration method primarily useful for tests and embedded setups.
     */
    public static synchronized void configure(String url, String user, String password, String driverClassName) {
        HikariConfig config = new HikariConfig();
        config.setPoolName("SentraX-HikariPool");
        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        if (driverClassName != null && !driverClassName.isBlank()) {
            config.setDriverClassName(driverClassName);
        }
        config.setMaximumPoolSize(10);
        config.setMinimumIdle(2);
        config.setConnectionTimeout(10_000L);
        configure(config);
    }

    /**
     * Ensures the default HikariCP pool is initialized from {@code /db.properties}.
     */
    public static DataSource getDataSource() {
        HikariDataSource current = dataSource;
        if (current == null || current.isClosed()) {
            synchronized (DBConnection.class) {
                current = dataSource;
                if (current == null || current.isClosed()) {
                    dataSource = new HikariDataSource(loadDefaultConfig());
                    current = dataSource;
                }
            }
        }
        return current;
    }

    /**
     * Returns a pooled JDBC connection, or a non-closing handle to the active
     * thread-bound connection when called inside {@link #executeInTransaction}.
     */
    public static Connection getConnection() throws SQLException {
        Connection txConn = TX_CONNECTION.get();
        if (txConn != null) {
            return nonClosingProxy(txConn);
        }
        return getDataSource().getConnection();
    }

    /**
     * Executes {@code work} within a single ACID JDBC transaction. Commits on normal
     * completion and rolls back on any thrown exception or error. Nested calls join the
     * active transaction and let the outermost boundary commit or roll back.
     */
    public static <T> T executeInTransaction(TransactionWork<T> work) {
        if (work == null) {
            throw new IllegalArgumentException("TransactionWork must not be null.");
        }
        if (TX_CONNECTION.get() != null) {
            try {
                return work.execute();
            } catch (RuntimeException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new RuntimeException("Database transaction failed.", ex);
            }
        }

        Connection conn = null;
        boolean previousAutoCommit = true;
        try {
            conn = getDataSource().getConnection();
            previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            TX_CONNECTION.set(conn);

            T result = work.execute();
            conn.commit();
            return result;
        } catch (Throwable primary) {
            if (conn != null) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    primary.addSuppressed(rollbackEx);
                }
            }
            if (primary instanceof RuntimeException) {
                throw (RuntimeException) primary;
            }
            if (primary instanceof Error) {
                throw (Error) primary;
            }
            throw new RuntimeException("Database transaction rolled back.", primary);
        } finally {
            TX_CONNECTION.remove();
            if (conn != null) {
                try {
                    conn.setAutoCommit(previousAutoCommit);
                } catch (SQLException ex) {
                    LOGGER.log(Level.FINE, "Failed to restore autoCommit on pooled connection", ex);
                }
                try {
                    conn.close();
                } catch (SQLException ex) {
                    LOGGER.log(Level.WARNING, "Failed to return connection to pool", ex);
                }
            }
        }
    }

    /**
     * Executes {@code work} within a single ACID JDBC transaction without a return value.
     */
    public static void executeInTransaction(VoidTransactionWork work) {
        if (work == null) {
            throw new IllegalArgumentException("VoidTransactionWork must not be null.");
        }
        executeInTransaction(() -> {
            work.execute();
            return null;
        });
    }

    public static boolean isTransactionActive() {
        return TX_CONNECTION.get() != null;
    }

    public static boolean isPoolActive() {
        HikariDataSource current = dataSource;
        return current != null && !current.isClosed();
    }

    /**
     * Closes the active HikariCP pool if initialized. Safe to call multiple times.
     */
    public static synchronized void shutdown() {
        if (dataSource != null) {
            try {
                if (!dataSource.isClosed()) {
                    dataSource.close();
                }
            } finally {
                dataSource = null;
            }
        }
    }

    private static HikariConfig loadDefaultConfig() {
        Properties props = new Properties();
        try (InputStream in = DBConnection.class.getResourceAsStream(CONFIG_FILE)) {
            if (in != null) {
                props.load(in);
            }
        } catch (IOException e) {
            throw new ExceptionInInitializerError("Failed to read " + CONFIG_FILE + ": " + e.getMessage());
        }

        String url = props.getProperty("db.url", "jdbc:mysql://localhost:3306/sentrax?useSSL=false&serverTimezone=UTC");
        String user = props.getProperty("db.user", "root");
        String password = props.getProperty("db.password", "");
        String driver = props.getProperty("db.driver", "com.mysql.cj.jdbc.Driver");

        HikariConfig config = new HikariConfig();
        config.setPoolName("SentraX-HikariPool");
        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        config.setDriverClassName(driver);
        config.setMaximumPoolSize(parseInt(props.getProperty("db.pool.maximumPoolSize"), 10));
        config.setMinimumIdle(parseInt(props.getProperty("db.pool.minimumIdle"), 2));
        config.setConnectionTimeout(parseLong(props.getProperty("db.pool.connectionTimeoutMs"), 10_000L));
        config.setIdleTimeout(parseLong(props.getProperty("db.pool.idleTimeoutMs"), 300_000L));
        config.setMaxLifetime(parseLong(props.getProperty("db.pool.maxLifetimeMs"), 1_800_000L));

        if (url.startsWith("jdbc:mysql:")) {
            config.addDataSourceProperty("cachePrepStmts", "true");
            config.addDataSourceProperty("prepStmtCacheSize", "250");
            config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        }
        return config;
    }

    private static int parseInt(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return Integer.parseInt(value.trim());
    }

    private static long parseLong(String value, long fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return Long.parseLong(value.trim());
    }

    private static Connection nonClosingProxy(Connection target) {
        return (Connection) Proxy.newProxyInstance(
                DBConnection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("close".equals(method.getName()) && (args == null || args.length == 0)) {
                        return null;
                    }
                    if ("isClosed".equals(method.getName()) && (args == null || args.length == 0)) {
                        return target.isClosed();
                    }
                    try {
                        return method.invoke(target, args);
                    } catch (InvocationTargetException ex) {
                        throw ex.getTargetException();
                    }
                });
    }
}
