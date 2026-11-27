package com.synapsecalyx.sentrax.engine;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.exception.InvalidTransactionException;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.rules.FraudRule;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Application-level service tying the DAO layer to the
 * {@link RiskScoringEngine}. Servlets talk only to this class, not to
 * the engine or DAOs directly, keeping persistence and scoring
 * decoupled from the web layer.
 *
 * <p>Scoring and transaction persistence execute inside a JDBC transaction so the
 * saved transaction row is committed before background alert tasks are dispatched.
 * Alert persistence runs on a bounded, named thread pool whose lifecycle is managed
 * via {@link #shutdown(long, TimeUnit)}.</p>
 */
public class FraudDetectionService implements AutoCloseable {

    public static final String CONTEXT_ATTRIBUTE = "sentrax.fraudDetectionService";
    private static final Logger LOGGER = Logger.getLogger(FraudDetectionService.class.getName());
    private static final long DEFAULT_SHUTDOWN_TIMEOUT_SECONDS = 15L;

    @FunctionalInterface
    public interface TransactionRunner {
        <T> T run(DBConnection.TransactionWork<T> work);
    }

    private final TransactionDAO transactionDAO;
    private final CustomerDAO customerDAO;
    private final AlertDAO alertDAO;
    private final RiskScoringEngine engine;
    private final TransactionRunner transactionRunner;
    private final ExecutorService alertExecutor;
    private final Set<CompletableFuture<Void>> inFlightAlerts = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    public FraudDetectionService(TransactionDAO transactionDAO, CustomerDAO customerDAO, AlertDAO alertDAO) {
        this(transactionDAO, customerDAO, alertDAO, DBConnection::executeInTransaction);
    }

    public FraudDetectionService(TransactionDAO transactionDAO, CustomerDAO customerDAO,
                                 AlertDAO alertDAO, TransactionRunner transactionRunner) {
        this.transactionDAO = Objects.requireNonNull(transactionDAO, "transactionDAO must not be null");
        this.customerDAO = Objects.requireNonNull(customerDAO, "customerDAO must not be null");
        this.alertDAO = Objects.requireNonNull(alertDAO, "alertDAO must not be null");
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner must not be null");
        this.engine = new RiskScoringEngine();
        this.alertExecutor = Executors.newFixedThreadPool(2, new AlertThreadFactory());
    }

    /**
     * Validates, scores, saves (transactionally) and asynchronously raises alerts
     * for a new transaction. Returns the saved transaction, carrying its risk score,
     * level, and status.
     */
    public Transaction processTransaction(Transaction transaction) throws InvalidTransactionException {
        if (shuttingDown.get() || alertExecutor.isShutdown()) {
            throw new IllegalStateException("FraudDetectionService has been shut down.");
        }
        validate(transaction);

        try {
            ScoringOutcome outcome = transactionRunner.run(() -> {
                Customer customer = customerDAO.findById(transaction.getCustomerId())
                        .orElseThrow(() -> new InvalidTransactionException(
                                "No customer found with id " + transaction.getCustomerId()));

                List<Transaction> history = transactionDAO.findRecentByCustomer(customer.getId(), 20);

                RiskScoringEngine.ScoringResult result = engine.score(transaction, customer, history);

                transaction.setRiskScore(result.getScore());
                transaction.setRiskLevel(result.getLevel());
                transaction.setStatus(result.getLevel() == RiskLevel.FRAUD
                        ? Transaction.Status.FLAGGED
                        : Transaction.Status.APPROVED);

                Transaction saved = transactionDAO.save(transaction);
                return new ScoringOutcome(saved, result.getTriggeredRules());
            });

            if (!outcome.triggeredRules.isEmpty()) {
                raiseAlertsAsync(outcome.savedTransaction, outcome.triggeredRules);
            }
            return outcome.savedTransaction;
        } catch (RuntimeException ex) {
            if (ex.getCause() instanceof InvalidTransactionException) {
                throw (InvalidTransactionException) ex.getCause();
            }
            throw ex;
        }
    }

    private void raiseAlertsAsync(Transaction transaction, List<FraudRule> triggeredRules) {
        if (shuttingDown.get()) {
            LOGGER.log(Level.WARNING,
                    "Skipping async alert submission during shutdown for transaction {0}",
                    transaction.getId());
            return;
        }
        CompletableFuture<Void> tracker = new CompletableFuture<>();
        inFlightAlerts.add(tracker);
        try {
            alertExecutor.submit(() -> {
                try {
                    for (FraudRule rule : triggeredRules) {
                        try {
                            Alert alert = new Alert(
                                    transaction.getId(),
                                    rule.getName(),
                                    rule.describeViolation(transaction));
                            alertDAO.save(alert);
                        } catch (Exception ex) {
                            // A failure to persist one alert must not stop the others.
                            LOGGER.log(Level.WARNING, "Failed to save alert for rule " + rule.getName(), ex);
                        }
                    }
                } finally {
                    inFlightAlerts.remove(tracker);
                    tracker.complete(null);
                }
            });
        } catch (RejectedExecutionException ex) {
            inFlightAlerts.remove(tracker);
            tracker.complete(null);
            LOGGER.log(Level.WARNING,
                    "Alert executor rejected alert task for transaction " + transaction.getId(), ex);
        }
    }

    /**
     * Waits for all currently queued or running alert persistence tasks to complete.
     */
    public void awaitPendingAlerts(long timeout, TimeUnit unit)
            throws InterruptedException, ExecutionException, TimeoutException {
        long deadlineNanos = System.nanoTime() + unit.toNanos(timeout);
        List<CompletableFuture<Void>> snapshot = new ArrayList<>(inFlightAlerts);
        for (CompletableFuture<Void> future : snapshot) {
            long remainingNanos = Math.max(1L, deadlineNanos - System.nanoTime());
            future.get(remainingNanos, TimeUnit.NANOSECONDS);
        }
    }

    private void validate(Transaction transaction) throws InvalidTransactionException {
        if (transaction == null) {
            throw new InvalidTransactionException("Transaction must not be null.");
        }
        if (transaction.getAmount() <= 0) {
            throw new InvalidTransactionException("Transaction amount must be positive.");
        }
        if (transaction.getCustomerId() <= 0) {
            throw new InvalidTransactionException("Transaction must reference a valid customer.");
        }
        if (transaction.getCurrency() == null || transaction.getCurrency().isBlank()) {
            throw new InvalidTransactionException("Transaction currency is required.");
        }
        if (transaction.getTimestamp() == null) {
            throw new InvalidTransactionException("Transaction timestamp is required.");
        }
    }

    /**
     * Initiates an orderly shutdown of background alert threads and waits up to
     * {@value #DEFAULT_SHUTDOWN_TIMEOUT_SECONDS} seconds for in-flight alert writes to finish.
     */
    public void shutdown() {
        shutdown(DEFAULT_SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Initiates an orderly shutdown and awaits termination up to the given timeout,
     * forcing cancellation if tasks do not finish in time.
     *
     * @return {@code true} if all worker threads terminated cleanly
     */
    public boolean shutdown(long timeout, TimeUnit unit) {
        shuttingDown.set(true);
        alertExecutor.shutdown();
        try {
            if (!alertExecutor.awaitTermination(timeout, unit)) {
                LOGGER.warning("Alert executor did not terminate within timeout; forcing shutdownNow.");
                alertExecutor.shutdownNow();
                return alertExecutor.awaitTermination(5, TimeUnit.SECONDS);
            }
            return true;
        } catch (InterruptedException ex) {
            alertExecutor.shutdownNow();
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public boolean isShutdown() {
        return alertExecutor.isShutdown();
    }

    public boolean isTerminated() {
        return alertExecutor.isTerminated();
    }

    @Override
    public void close() {
        shutdown();
    }

    private static final class ScoringOutcome {
        private final Transaction savedTransaction;
        private final List<FraudRule> triggeredRules;

        private ScoringOutcome(Transaction savedTransaction, List<FraudRule> triggeredRules) {
            this.savedTransaction = savedTransaction;
            this.triggeredRules = triggeredRules;
        }
    }

    private static final class AlertThreadFactory implements ThreadFactory {
        private final AtomicInteger counter = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable r) {
            Thread thread = new Thread(r, "sentrax-alert-worker-" + counter.getAndIncrement());
            thread.setDaemon(false);
            thread.setUncaughtExceptionHandler((t, ex) ->
                    LOGGER.log(Level.SEVERE, "Uncaught exception in " + t.getName(), ex));
            return thread;
        }
    }
}
