package com.synapsecalyx.sentrax.engine;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AuditLogDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.RuleConfigDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.exception.InvalidTransactionException;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.RuleConfig;
import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.rules.FraudRule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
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
    private final RuleConfigDAO ruleConfigDAO;
    private final AuditLogDAO auditLogDAO;
    private final AlertWebhookNotifier webhookNotifier;
    private final RiskScoringEngine engine;
    private final TransactionRunner transactionRunner;
    private final ExecutorService alertExecutor;
    private final Set<CompletableFuture<Void>> inFlightAlerts = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    public FraudDetectionService(TransactionDAO transactionDAO, CustomerDAO customerDAO, AlertDAO alertDAO) {
        this(transactionDAO, customerDAO, alertDAO, null, null, null, DBConnection::executeInTransaction);
    }

    public FraudDetectionService(TransactionDAO transactionDAO, CustomerDAO customerDAO,
                                 AlertDAO alertDAO, TransactionRunner transactionRunner) {
        this(transactionDAO, customerDAO, alertDAO, null, null, null, transactionRunner);
    }

    public FraudDetectionService(TransactionDAO transactionDAO, CustomerDAO customerDAO,
                                 AlertDAO alertDAO, RuleConfigDAO ruleConfigDAO, AuditLogDAO auditLogDAO) {
        this(transactionDAO, customerDAO, alertDAO, ruleConfigDAO, auditLogDAO, null, DBConnection::executeInTransaction);
    }

    public FraudDetectionService(TransactionDAO transactionDAO, CustomerDAO customerDAO,
                                 AlertDAO alertDAO, RuleConfigDAO ruleConfigDAO, AuditLogDAO auditLogDAO,
                                 AlertWebhookNotifier webhookNotifier) {
        this(transactionDAO, customerDAO, alertDAO, ruleConfigDAO, auditLogDAO, webhookNotifier,
                DBConnection::executeInTransaction);
    }

    public FraudDetectionService(TransactionDAO transactionDAO, CustomerDAO customerDAO,
                                 AlertDAO alertDAO, RuleConfigDAO ruleConfigDAO, AuditLogDAO auditLogDAO,
                                 TransactionRunner transactionRunner) {
        this(transactionDAO, customerDAO, alertDAO, ruleConfigDAO, auditLogDAO, null, transactionRunner);
    }

    public FraudDetectionService(TransactionDAO transactionDAO, CustomerDAO customerDAO,
                                 AlertDAO alertDAO, RuleConfigDAO ruleConfigDAO, AuditLogDAO auditLogDAO,
                                 AlertWebhookNotifier webhookNotifier, TransactionRunner transactionRunner) {
        this.transactionDAO = Objects.requireNonNull(transactionDAO, "transactionDAO must not be null");
        this.customerDAO = Objects.requireNonNull(customerDAO, "customerDAO must not be null");
        this.alertDAO = Objects.requireNonNull(alertDAO, "alertDAO must not be null");
        this.ruleConfigDAO = ruleConfigDAO;
        this.auditLogDAO = auditLogDAO;
        this.webhookNotifier = webhookNotifier;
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
        return processTransactionWithDetails(transaction).getTransaction();
    }

    /**
     * Processes a transaction and returns both the saved entity and the full
     * {@link RiskScoringEngine.ScoringResult} breakdown for UI explainability.
     */
    public ProcessedTransaction processTransactionWithDetails(Transaction transaction)
            throws InvalidTransactionException {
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
                Map<String, RuleConfig> ruleConfigs = ruleConfigDAO != null
                        ? ruleConfigDAO.findAllAsMap()
                        : Collections.emptyMap();

                RiskScoringEngine.ScoringResult result = engine.score(transaction, customer, history, ruleConfigs);

                double adjustedScore = result.getScore();
                RiskLevel adjustedLevel = result.getLevel();
                String tierAlertRule = null;
                String tierAlertMessage = null;

                if (customer.getRiskTier() == Customer.RiskTier.BLOCKED) {
                    adjustedScore = 100.0;
                    adjustedLevel = RiskLevel.FRAUD;
                    tierAlertRule = "Blocked Customer";
                    tierAlertMessage = "Transaction attempted on BLOCKED customer account #" + customer.getId();
                } else if (customer.getRiskTier() == Customer.RiskTier.WATCHLIST) {
                    adjustedScore = Math.min(100.0, adjustedScore + 15.0);
                    adjustedLevel = RiskLevel.fromScore(adjustedScore);
                    if (adjustedLevel != RiskLevel.SAFE) {
                        tierAlertRule = "Watchlist Customer";
                        tierAlertMessage = "Elevated activity on WATCHLIST customer #" + customer.getId();
                    }
                }

                transaction.setRiskScore(adjustedScore);
                transaction.setRiskLevel(adjustedLevel);
                transaction.setStatus(adjustedLevel == RiskLevel.FRAUD
                        ? Transaction.Status.FLAGGED
                        : Transaction.Status.APPROVED);

                RiskScoringEngine.ScoringResult effectiveResult = adjustedScore == result.getScore()
                        ? result
                        : new RiskScoringEngine.ScoringResult(
                                adjustedScore, adjustedLevel, result.getTriggeredRules(), result.getEvaluations());

                Transaction saved = transactionDAO.save(transaction);
                return new ScoringOutcome(saved, effectiveResult, tierAlertRule, tierAlertMessage);
            });

            if (!outcome.scoringResult.getTriggeredRules().isEmpty() || outcome.tierAlertRule != null) {
                raiseAlertsAsync(
                        outcome.savedTransaction,
                        outcome.scoringResult.getTriggeredRules(),
                        outcome.tierAlertRule,
                        outcome.tierAlertMessage);
            }
            return new ProcessedTransaction(outcome.savedTransaction, outcome.scoringResult);
        } catch (RuntimeException ex) {
            if (ex.getCause() instanceof InvalidTransactionException) {
                throw (InvalidTransactionException) ex.getCause();
            }
            throw ex;
        }
    }

    /**
     * Atomically records an analyst case disposition ({@code CLEARED} or
     * {@code CONFIRMED_FRAUD}) and resolves all open alerts for the transaction.
     */
    public Transaction resolveTransactionCase(long transactionId, Transaction.Status disposition,
                                            String reviewedBy, String resolutionNote) {
        if (disposition != Transaction.Status.CLEARED && disposition != Transaction.Status.CONFIRMED_FRAUD) {
            throw new IllegalArgumentException("Disposition must be CLEARED or CONFIRMED_FRAUD.");
        }
        return transactionRunner.run(() -> {
            Transaction existing = transactionDAO.findById(transactionId)
                    .orElseThrow(() -> new IllegalArgumentException("Transaction not found: " + transactionId));
            transactionDAO.updateDisposition(existing.getId(), disposition, reviewedBy, resolutionNote);
            alertDAO.resolveByTransaction(existing.getId(), reviewedBy);
            if (auditLogDAO != null) {
                auditLogDAO.record(reviewedBy, "CASE_DISPOSITION",
                        "txn#" + existing.getId(), disposition.name());
            }
            return transactionDAO.findById(existing.getId()).orElse(existing);
        });
    }

    public List<FraudRule> getRegisteredRules() {
        return engine.getRules();
    }

    private void raiseAlertsAsync(Transaction transaction, List<FraudRule> triggeredRules,
                                  String tierAlertRule, String tierAlertMessage) {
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
                    if (tierAlertRule != null) {
                        try {
                            alertDAO.save(new Alert(transaction.getId(), tierAlertRule, tierAlertMessage));
                        } catch (Exception ex) {
                            LOGGER.log(Level.WARNING, "Failed to save tier alert " + tierAlertRule, ex);
                        }
                    }
                    if (webhookNotifier != null && webhookNotifier.isEnabled()
                            && transaction.getRiskLevel() == RiskLevel.FRAUD) {
                        List<String> ruleNames = new ArrayList<>();
                        for (FraudRule rule : triggeredRules) {
                            ruleNames.add(rule.getName());
                        }
                        if (tierAlertRule != null) {
                            ruleNames.add(tierAlertRule);
                        }
                        webhookNotifier.notifyFraud(transaction, ruleNames);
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
        if (!Double.isFinite(transaction.getAmount()) || transaction.getAmount() <= 0) {
            throw new InvalidTransactionException("Transaction amount must be a positive finite number.");
        }
        if (transaction.getCustomerId() <= 0) {
            throw new InvalidTransactionException("Transaction must reference a valid customer.");
        }
        if (transaction.getCurrency() == null || transaction.getCurrency().isBlank()
                || transaction.getCurrency().trim().length() > 10) {
            throw new InvalidTransactionException("Transaction currency is required (max 10 characters).");
        }
        if (transaction.getMerchant() != null && transaction.getMerchant().length() > 100) {
            throw new InvalidTransactionException("Merchant name must be 100 characters or fewer.");
        }
        if (transaction.getLocation() != null && transaction.getLocation().length() > 100) {
            throw new InvalidTransactionException("Location must be 100 characters or fewer.");
        }
        if (transaction.getDeviceId() != null && transaction.getDeviceId().length() > 100) {
            throw new InvalidTransactionException("Device ID must be 100 characters or fewer.");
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

    public static final class ProcessedTransaction {
        private final Transaction transaction;
        private final RiskScoringEngine.ScoringResult scoringResult;

        public ProcessedTransaction(Transaction transaction, RiskScoringEngine.ScoringResult scoringResult) {
            this.transaction = transaction;
            this.scoringResult = scoringResult;
        }

        public Transaction getTransaction() { return transaction; }
        public RiskScoringEngine.ScoringResult getScoringResult() { return scoringResult; }
    }

    private static final class ScoringOutcome {
        private final Transaction savedTransaction;
        private final RiskScoringEngine.ScoringResult scoringResult;
        private final String tierAlertRule;
        private final String tierAlertMessage;

        private ScoringOutcome(Transaction savedTransaction, RiskScoringEngine.ScoringResult scoringResult,
                               String tierAlertRule, String tierAlertMessage) {
            this.savedTransaction = savedTransaction;
            this.scoringResult = scoringResult;
            this.tierAlertRule = tierAlertRule;
            this.tierAlertMessage = tierAlertMessage;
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
