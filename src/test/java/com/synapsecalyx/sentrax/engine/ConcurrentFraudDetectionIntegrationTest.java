package com.synapsecalyx.sentrax.engine;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.servlet.AppLifecycleListener;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.ContextState;
import com.synapsecalyx.sentrax.testsupport.TestDatabaseSupport;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.ServletContext;
import javax.servlet.ServletContextEvent;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ConcurrentFraudDetectionIntegrationTest {

    private CustomerDAO customerDAO;
    private TransactionDAO transactionDAO;
    private AlertDAO alertDAO;
    private FraudDetectionService service;

    @Before
    public void setUp() {
        TestDatabaseSupport.initPoolAndSchema(8);
        customerDAO = new CustomerDAOImpl();
        transactionDAO = new TransactionDAOImpl();
        alertDAO = new AlertDAOImpl();
        service = new FraudDetectionService(transactionDAO, customerDAO, alertDAO);
    }

    @After
    public void tearDown() {
        if (service != null && !service.isTerminated()) {
            service.shutdown(5, TimeUnit.SECONDS);
        }
        DBConnection.shutdown();
    }

    @Test
    public void concurrentTransactionsAreScoredPersistedAndAlertsFlushBeforeShutdown() throws Exception {
        int totalWorkers = 8;
        int txnsPerWorker = 3; // 24 concurrent transactions across 24 distinct customers (12 safe, 12 anomalous)
        List<Customer> customers = new ArrayList<>();
        for (int i = 0; i < totalWorkers * txnsPerWorker; i++) {
            Customer c = customerDAO.save(new Customer(
                    0, "Customer " + i, "c" + i + "@example.com", "Noida", "DEV-" + i));
            customers.add(c);
            for (int h = 1; h <= 3; h++) {
                Transaction baseline = new Transaction(
                        c.getId(), 500.0, "INR", "DailyMart", "Noida", "DEV-" + i,
                        LocalDateTime.now().minusDays(h));
                baseline.setStatus(Transaction.Status.APPROVED);
                baseline.setRiskScore(0.0);
                baseline.setRiskLevel(RiskLevel.SAFE);
                transactionDAO.save(baseline);
            }
        }

        CountDownLatch ready = new CountDownLatch(totalWorkers);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService callers = Executors.newFixedThreadPool(totalWorkers);

        List<Future<List<Transaction>>> futures = new ArrayList<>();
        for (int w = 0; w < totalWorkers; w++) {
            final int workerIndex = w;
            Callable<List<Transaction>> task = () -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));

                List<Transaction> processed = new ArrayList<>();
                for (int k = 0; k < txnsPerWorker; k++) {
                    int idx = workerIndex * txnsPerWorker + k;
                    Customer customer = customers.get(idx);
                    boolean anomalous = idx % 2 == 0;
                    Transaction txn = anomalous
                            ? new Transaction(customer.getId(), 150_000.0, "INR", "ForeignLux",
                                    "UnknownCity", "DEV-ROGUE-" + idx,
                                    LocalDateTime.now().withHour(2))
                            : new Transaction(customer.getId(), 520.0, "INR", "DailyMart",
                                    customer.getHomeLocation(), customer.getRegisteredDeviceId(),
                                    LocalDateTime.now().withHour(14));
                    processed.add(service.processTransaction(txn));
                }
                return processed;
            };
            futures.add(callers.submit(task));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        List<Transaction> allProcessed = new ArrayList<>();
        for (Future<List<Transaction>> f : futures) {
            allProcessed.addAll(f.get(15, TimeUnit.SECONDS));
        }
        callers.shutdown();
        assertTrue(callers.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals(totalWorkers * txnsPerWorker, allProcessed.size());
        long elevatedCount = allProcessed.stream()
                .filter(t -> t.getRiskLevel() == RiskLevel.SUSPICIOUS || t.getRiskLevel() == RiskLevel.FRAUD)
                .count();
        long safeCount = allProcessed.stream()
                .filter(t -> t.getRiskLevel() == RiskLevel.SAFE)
                .count();
        assertEquals(12, elevatedCount);
        assertEquals(12, safeCount);

        // Shut down service and verify background alert threads finish persisting every alert.
        boolean terminated = service.shutdown(10, TimeUnit.SECONDS);
        assertTrue("Background alert executor must terminate cleanly", terminated);
        assertTrue(service.isTerminated());

        // Total transactions = 72 baseline + 24 processed = 96
        assertEquals(96, TestDatabaseSupport.countRows("transaction"));

        List<Alert> persistedAlerts = alertDAO.findAll();
        assertTrue("Expected alerts from concurrent anomalous transactions to be persisted before shutdown",
                persistedAlerts.size() >= 12);
    }

    @Test
    public void rapidBurstWithAnomaliesFlagsFraudAndPersistsAlerts() throws Exception {
        Customer customer = customerDAO.save(
                new Customer(0, "Velocity Target", "vt@example.com", "Noida", "DEV-VT"));
        LocalDateTime burstTime = LocalDateTime.now().withHour(2).withMinute(30);
        for (int i = 1; i <= 6; i++) {
            Transaction prior = new Transaction(
                    customer.getId(), 300.0, "INR", "DailyMart", "Noida", "DEV-VT",
                    burstTime.minusMinutes(i));
            prior.setStatus(Transaction.Status.APPROVED);
            prior.setRiskLevel(RiskLevel.SAFE);
            transactionDAO.save(prior);
        }

        Transaction fraudTxn = new Transaction(
                customer.getId(), 250_000.0, "INR", "ForeignLux", "London", "DEV-ROGUE", burstTime);
        Transaction scored = service.processTransaction(fraudTxn);

        assertEquals(RiskLevel.FRAUD, scored.getRiskLevel());
        assertEquals(Transaction.Status.FLAGGED, scored.getStatus());
        assertTrue("Expected score >= 70 for multi-rule fraud burst", scored.getRiskScore() >= 70.0);

        service.awaitPendingAlerts(5, TimeUnit.SECONDS);
        List<Alert> alerts = alertDAO.findAll();
        assertTrue("Expected multiple rule alerts for flagged fraud transaction", alerts.size() >= 4);
    }

    @Test(expected = IllegalStateException.class)
    public void processTransactionAfterShutdownThrowsIllegalState() throws Exception {
        assertTrue(service.shutdown(5, TimeUnit.SECONDS));
        Customer c = customerDAO.save(new Customer(0, "Late User", "late@example.com", "Delhi", "DEV-LATE"));
        Transaction txn = new Transaction(c.getId(), 500.0, "INR", "Shop", "Delhi", "DEV-LATE", LocalDateTime.now());
        service.processTransaction(txn);
    }

    @Test
    public void appLifecycleListenerShutsDownAlertThreadsBeforeClosingDatabasePool() throws Exception {
        ContextState contextState = new ContextState();
        ServletContext servletContext = contextState.asServletContext();
        AppLifecycleListener listener = new AppLifecycleListener();
        ServletContextEvent event = new ServletContextEvent(servletContext);

        listener.contextInitialized(event);
        FraudDetectionService managed =
                (FraudDetectionService) servletContext.getAttribute(FraudDetectionService.CONTEXT_ATTRIBUTE);
        assertNotNull(managed);
        assertTrue(DBConnection.isPoolActive());

        Customer c = customerDAO.save(new Customer(0, "Lifecycle User", "life@example.com", "Noida", "DEV-1"));
        Transaction fraudTxn = new Transaction(c.getId(), 200_000.0, "INR", "Offshore", "Zurich", "DEV-UNKNOWN",
                LocalDateTime.now().withHour(2));
        managed.processTransaction(fraudTxn);

        // Destroying context must flush background alert writes BEFORE closing HikariCP.
        listener.contextDestroyed(event);

        assertTrue(managed.isTerminated());
        assertNull(servletContext.getAttribute(FraudDetectionService.CONTEXT_ATTRIBUTE));
        assertFalse("DBConnection pool must be closed on contextDestroyed", DBConnection.isPoolActive());

        // Reconnect to the same H2 in-memory DB (DB_CLOSE_DELAY=-1) without resetting schema
        // to prove the alert was persisted before the pool shut down.
        DBConnection.configure(TestDatabaseSupport.TEST_JDBC_URL, "sa", "", "org.h2.Driver");
        assertTrue("Background alerts must have been persisted before pool closed",
                TestDatabaseSupport.countRows("alert") > 0);
    }
}
