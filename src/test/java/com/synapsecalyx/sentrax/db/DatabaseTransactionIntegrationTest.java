package com.synapsecalyx.sentrax.db;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.testsupport.TestDatabaseSupport;
import com.zaxxer.hikari.pool.HikariProxyConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class DatabaseTransactionIntegrationTest {

    private final CustomerDAO customerDAO = new CustomerDAOImpl();
    private final TransactionDAO transactionDAO = new TransactionDAOImpl();
    private final AlertDAO alertDAO = new AlertDAOImpl();

    @Before
    public void setUp() {
        TestDatabaseSupport.initPoolAndSchema(4);
    }

    @After
    public void tearDown() {
        DBConnection.shutdown();
    }

    @Test
    public void hikariConnectionPoolReusesConnectionsWithoutExhaustion() throws Exception {
        assertTrue(DBConnection.isPoolActive());

        try (Connection conn = DBConnection.getConnection()) {
            assertTrue("Expected HikariCP pooled connection proxy", conn instanceof HikariProxyConnection);
            assertFalse(conn.isClosed());
        }

        // Borrow and return many more connections than maxPoolSize=4 to verify pooling/reuse.
        for (int i = 0; i < 25; i++) {
            try (Connection conn = DBConnection.getConnection();
                 PreparedStatement ps = conn.prepareStatement("SELECT 1");
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
        }
    }

    @Test
    public void executeInTransactionCommitsMultiDaoWritesAtomically() {
        Alert savedAlert = DBConnection.executeInTransaction(() -> {
            assertTrue(DBConnection.isTransactionActive());

            Customer customer = customerDAO.save(new Customer(0, "Priya Sharma", "priya@example.com", "Mumbai", "DEV-77"));
            Transaction txn = new Transaction(customer.getId(), 95000.0, "INR", "LuxStore", "London", "DEV-99",
                    LocalDateTime.now());
            txn.setRiskScore(82.0);
            txn.setRiskLevel(RiskLevel.FRAUD);
            txn.setStatus(Transaction.Status.FLAGGED);
            Transaction savedTxn = transactionDAO.save(txn);

            Alert alert = new Alert(savedTxn.getId(), "Amount Threshold", "High amount deviation");
            return alertDAO.save(alert);
        });

        assertFalse(DBConnection.isTransactionActive());
        assertNotNull(savedAlert);
        assertEquals(1, TestDatabaseSupport.countRows("customer"));
        assertEquals(1, TestDatabaseSupport.countRows("transaction"));
        assertEquals(1, TestDatabaseSupport.countRows("alert"));
    }

    @Test
    public void executeInTransactionRollsBackAllChangesOnApplicationException() {
        try {
            DBConnection.executeInTransaction(() -> {
                Customer customer = customerDAO.save(new Customer(0, "Rollback User", "rb@example.com", "Delhi", "DEV-11"));
                Transaction txn = new Transaction(customer.getId(), 500.0, "INR", "Store", "Delhi", "DEV-11",
                        LocalDateTime.now());
                transactionDAO.save(txn);
                throw new IllegalStateException("Simulated failure before commit");
            });
            fail("Expected IllegalStateException to propagate");
        } catch (IllegalStateException expected) {
            assertEquals("Simulated failure before commit", expected.getMessage());
        }

        assertFalse(DBConnection.isTransactionActive());
        assertEquals(0, TestDatabaseSupport.countRows("customer"));
        assertEquals(0, TestDatabaseSupport.countRows("transaction"));
    }

    @Test
    public void executeInTransactionRollsBackOnForeignKeyConstraintFailure() {
        Customer existing = customerDAO.save(new Customer(0, "Base Customer", "base@example.com", "Noida", "DEV-1"));

        try {
            DBConnection.executeInTransaction(() -> {
                Transaction validTxn = new Transaction(existing.getId(), 1200.0, "INR", "BookShop", "Noida", "DEV-1",
                        LocalDateTime.now());
                transactionDAO.save(validTxn);

                // Violates fk_alert_transaction because transaction 999999 does not exist.
                alertDAO.save(new Alert(999_999L, "Rule", "Invalid FK"));
            });
            fail("Expected RuntimeException due to foreign key constraint violation");
        } catch (RuntimeException expected) {
            assertNotNull(expected.getMessage());
        }

        assertEquals(1, TestDatabaseSupport.countRows("customer"));
        assertEquals("Valid transaction in rolled-back tx must not persist", 0, TestDatabaseSupport.countRows("transaction"));
        assertEquals(0, TestDatabaseSupport.countRows("alert"));
    }

    @Test
    public void uncommittedChangesAreNotVisibleOutsideTransactionUntilCommit() throws Exception {
        CountDownLatch insideTxLatch = new CountDownLatch(1);
        CountDownLatch externalReadDoneLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            Future<?> txFuture = executor.submit(() -> DBConnection.executeInTransaction(() -> {
                customerDAO.save(new Customer(0, "Isolated User", "iso@example.com", "Pune", "DEV-5"));
                insideTxLatch.countDown();
                assertTrue(externalReadDoneLatch.await(5, TimeUnit.SECONDS));
            }));

            assertTrue(insideTxLatch.await(5, TimeUnit.SECONDS));
            assertEquals("Uncommitted customer must not be visible on another pooled connection",
                    0, TestDatabaseSupport.countRows("customer"));

            externalReadDoneLatch.countDown();
            txFuture.get(5, TimeUnit.SECONDS);

            assertEquals("Committed customer must now be visible", 1, TestDatabaseSupport.countRows("customer"));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void nestedTransactionParticipatesInOuterRollback() {
        try {
            DBConnection.executeInTransaction(() -> {
                customerDAO.save(new Customer(0, "Outer", "outer@example.com", "Noida", "DEV-1"));
                DBConnection.executeInTransaction(() -> {
                    customerDAO.save(new Customer(0, "Inner", "inner@example.com", "Delhi", "DEV-2"));
                });
                throw new RuntimeException("Outer failure");
            });
            fail("Expected outer exception");
        } catch (RuntimeException expected) {
            assertEquals("Outer failure", expected.getMessage());
        }

        assertEquals(0, TestDatabaseSupport.countRows("customer"));
    }
}
