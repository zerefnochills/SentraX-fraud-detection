package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.AppUserDAO;
import com.synapsecalyx.sentrax.dao.AppUserDAOImpl;
import com.synapsecalyx.sentrax.dao.AuditLogDAO;
import com.synapsecalyx.sentrax.dao.AuditLogDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.RuleConfigDAO;
import com.synapsecalyx.sentrax.dao.RuleConfigDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.engine.FraudDetectionService;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.AuditLogEntry;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Role;
import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.ContextState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.RequestState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.ResponseState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.SessionState;
import com.synapsecalyx.sentrax.testsupport.TestDatabaseSupport;
import com.synapsecalyx.sentrax.util.CsrfUtil;
import com.synapsecalyx.sentrax.util.PasswordUtil;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.ServletContext;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.synapsecalyx.sentrax.testsupport.ServletTestSupport.dispatchThroughFilter;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class Stage5IntegrationTest {

    private AppUserDAO appUserDAO;
    private CustomerDAO customerDAO;
    private TransactionDAO transactionDAO;
    private AlertDAO alertDAO;
    private RuleConfigDAO ruleConfigDAO;
    private AuditLogDAO auditLogDAO;
    private FraudDetectionService service;
    private CsrfFilter csrfFilter;
    private ServletContext servletContext;

    @Before
    public void setUp() {
        TestDatabaseSupport.initPoolAndSchema();
        appUserDAO = new AppUserDAOImpl();
        customerDAO = new CustomerDAOImpl();
        transactionDAO = new TransactionDAOImpl();
        alertDAO = new AlertDAOImpl();
        ruleConfigDAO = new RuleConfigDAOImpl();
        auditLogDAO = new AuditLogDAOImpl();
        service = new FraudDetectionService(transactionDAO, customerDAO, alertDAO, ruleConfigDAO, auditLogDAO);
        csrfFilter = new CsrfFilter();
        servletContext = new ContextState().asServletContext();
        servletContext.setAttribute(FraudDetectionService.CONTEXT_ATTRIBUTE, service);
    }

    @After
    public void tearDown() {
        service.shutdown(5, TimeUnit.SECONDS);
        DBConnection.shutdown();
    }

    @Test
    public void customerRiskTiersControlScoringAndEmitWatchlistAndBlockedAlerts() throws Exception {
        AppUser analyst = appUserDAO.save(new AppUser(0, "tierops",
                PasswordUtil.hash("Pass1234", 10), "Tier Ops", Role.ANALYST));
        Customer customer = customerDAO.save(new Customer(0, "Tiered User", "tier@example.com", "Noida", "DEV-1"));
        Transaction baseline = new Transaction(customer.getId(), 500.0, "INR", "DailyMart", "Noida", "DEV-1",
                LocalDateTime.now().minusDays(1));
        baseline.setStatus(Transaction.Status.APPROVED);
        baseline.setRiskLevel(RiskLevel.SAFE);
        transactionDAO.save(baseline);

        // Update customer tier to WATCHLIST via CustomerServlet
        SessionState session = authenticatedSession(analyst);
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);
        CustomerServlet customerServlet = new CustomerServlet(customerDAO, transactionDAO, auditLogDAO);

        RequestState tierReq = new RequestState("POST", "/customers/detail", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("customerId", String.valueOf(customer.getId()))
                .param("riskTier", "WATCHLIST");
        ResponseState tierResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, customerServlet, tierReq, tierResp);
        assertEquals("/sentrax/customers/detail?id=" + customer.getId() + "&updated=1",
                tierResp.getRedirectLocation());
        assertEquals(Customer.RiskTier.WATCHLIST, customerDAO.findById(customer.getId()).orElseThrow().getRiskTier());

        // Moderately unusual transaction (base ~27) + 15 WATCHLIST uplift -> SUSPICIOUS (>= 35)
        Transaction watchlistTxn = service.processTransaction(
                new Transaction(customer.getId(), 4000.0, "INR", "Gadgets", "Delhi", "DEV-1",
                        LocalDateTime.now().withHour(14)));
        assertEquals(RiskLevel.SUSPICIOUS, watchlistTxn.getRiskLevel());
        assertTrue(watchlistTxn.getRiskScore() >= 35.0);

        // Escalate customer to BLOCKED -> any transaction is forced to 100.0 / FRAUD / FLAGGED
        customerDAO.updateRiskTier(customer.getId(), Customer.RiskTier.BLOCKED);
        Transaction blockedTxn = service.processTransaction(
                new Transaction(customer.getId(), 100.0, "INR", "DailyMart", "Noida", "DEV-1",
                        LocalDateTime.now().withHour(14)));
        assertEquals(RiskLevel.FRAUD, blockedTxn.getRiskLevel());
        assertEquals(100.0, blockedTxn.getRiskScore(), 0.001);
        assertEquals(Transaction.Status.FLAGGED, blockedTxn.getStatus());

        service.awaitPendingAlerts(5, TimeUnit.SECONDS);
        List<Alert> alerts = alertDAO.findAll();
        assertTrue(alerts.stream().anyMatch(a -> "Blocked Customer".equals(a.getRuleName())));
        assertTrue(alerts.stream().anyMatch(a -> "Watchlist Customer".equals(a.getRuleName())));
    }

    @Test
    public void batchImportCsvScoresValidRowsAndCollectsRowErrorsWithoutAborting() throws Exception {
        AppUser analyst = appUserDAO.save(new AppUser(0, "batcher",
                PasswordUtil.hash("Pass1234", 10), "Batcher", Role.ANALYST));
        Customer c = customerDAO.save(new Customer(0, "Batch User", "b@example.com", "Delhi", "DEV-B1"));
        Customer blocked = customerDAO.save(new Customer(
                0, "Blocked User", "blk@example.com", "Delhi", "DEV-BLK", Customer.RiskTier.BLOCKED));
        Transaction base = new Transaction(c.getId(), 500.0, "INR", "Store", "Delhi", "DEV-B1",
                LocalDateTime.now().minusDays(1));
        base.setStatus(Transaction.Status.APPROVED);
        base.setRiskLevel(RiskLevel.SAFE);
        transactionDAO.save(base);

        String csv = String.join("\n",
                "customerId,amount,currency,merchant,location,deviceId",
                c.getId() + ",450.00,INR,DailyMart,Delhi,DEV-B1",
                c.getId() + ",250000.00,INR,Offshore,Zurich,DEV-ROGUE",
                blocked.getId() + ",100.00,INR,LocalShop,Delhi,DEV-BLK",
                "bad-id,100.00,INR,Shop,Delhi,DEV-B1",
                "999999,100.00,INR,MissingCustomer,Delhi,DEV-B1");

        SessionState session = authenticatedSession(analyst);
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);
        BatchImportServlet importServlet = new BatchImportServlet(customerDAO, auditLogDAO, service);

        RequestState req = new RequestState("POST", "/transactions/import", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("csvPayload", csv);
        dispatchThroughFilter(csrfFilter, importServlet, req, new ResponseState());

        assertEquals("/importTransactions.jsp", req.getForwardedPath());
        assertEquals(1, req.getAttribute("safeCount"));
        assertEquals(1, req.getAttribute("suspiciousCount"));
        assertEquals(1, req.getAttribute("fraudCount"));

        @SuppressWarnings("unchecked")
        List<String> rowErrors = (List<String>) req.getAttribute("rowErrors");
        assertNotNull(rowErrors);
        assertEquals(2, rowErrors.size());

        List<AuditLogEntry> logs = auditLogDAO.findRecent(5);
        assertTrue(logs.stream().anyMatch(l -> "BATCH_IMPORTED".equals(l.getAction())));
    }

    @Test
    public void bulkAlertTriageAndRuleTriggerAnalyticsWorkEndToEnd() throws Exception {
        AppUser analyst = appUserDAO.save(new AppUser(0, "triage",
                PasswordUtil.hash("Pass1234", 10), "Triage", Role.ANALYST));
        Customer c = customerDAO.save(new Customer(0, "Alert User", "a@example.com", "Mumbai", "DEV-M1"));
        Transaction txn = new Transaction(c.getId(), 90000.0, "INR", "Luxury", "London", "DEV-X",
                LocalDateTime.now());
        txn.setRiskLevel(RiskLevel.FRAUD);
        txn.setRiskScore(80.0);
        txn.setStatus(Transaction.Status.FLAGGED);
        transactionDAO.save(txn);

        Alert a1 = alertDAO.save(new Alert(txn.getId(), "Amount Threshold", "High amount"));
        Alert a2 = alertDAO.save(new Alert(txn.getId(), "Location Mismatch", "London"));
        Alert a3 = alertDAO.save(new Alert(txn.getId(), "New Device", "DEV-X"));

        // Verify rule analytics aggregation & MetricsServlet JSON output
        Map<String, Integer> ruleCounts = alertDAO.countAllByRule();
        assertEquals(Integer.valueOf(1), ruleCounts.get("Amount Threshold"));
        assertEquals(Integer.valueOf(1), ruleCounts.get("Location Mismatch"));

        SessionState session = authenticatedSession(analyst);
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);

        MetricsServlet metricsServlet = new MetricsServlet(transactionDAO, alertDAO);
        RequestState metricsReq = new RequestState("GET", "/api/metrics", session, servletContext);
        ResponseState metricsResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, metricsServlet, metricsReq, metricsResp);
        assertTrue(metricsResp.getBody().contains("\"ruleTriggers\":{"));
        assertTrue(metricsResp.getBody().contains("\"Amount Threshold\":1"));

        // Bulk resolve a1 and a2 while leaving a3 unresolved
        AlertServlet alertServlet = new AlertServlet(alertDAO, transactionDAO, customerDAO, auditLogDAO);
        RequestState bulkReq = new RequestState("POST", "/alerts", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .paramValues("alertIds", String.valueOf(a1.getId()), String.valueOf(a2.getId()));
        ResponseState bulkResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, alertServlet, bulkReq, bulkResp);
        assertEquals("/sentrax/alerts", bulkResp.getRedirectLocation());

        assertTrue(alertDAO.findById(a1.getId()).orElseThrow().isResolved());
        assertTrue(alertDAO.findById(a2.getId()).orElseThrow().isResolved());
        assertEquals(1, alertDAO.findUnresolved().size());
        assertEquals(a3.getId(), alertDAO.findUnresolved().get(0).getId());
    }

    private SessionState authenticatedSession(AppUser user) {
        SessionState session = new SessionState();
        session.getAttributes().put("currentUser", user);
        CsrfUtil.getOrCreateToken(session.asHttpSession(servletContext));
        return session;
    }
}
