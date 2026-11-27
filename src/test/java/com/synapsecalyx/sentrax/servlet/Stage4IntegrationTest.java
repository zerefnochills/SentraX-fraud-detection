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
import com.synapsecalyx.sentrax.engine.RiskScoringEngine;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.AuditLogEntry;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Role;
import com.synapsecalyx.sentrax.model.RuleConfig;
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
import java.util.concurrent.TimeUnit;

import static com.synapsecalyx.sentrax.testsupport.ServletTestSupport.dispatchThroughFilter;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class Stage4IntegrationTest {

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
    public void adminRuleConfigurationUpdatesScoringBehaviorAndRecordsAuditTrail() throws Exception {
        AppUser admin = appUserDAO.save(new AppUser(0, "admin",
                PasswordUtil.hash("AdminPass1", 10), "Admin", Role.ADMIN));
        Customer customer = customerDAO.save(new Customer(0, "Rule Target", "rt@example.com", "Noida", "DEV-1"));
        transactionDAO.save(approvedTxn(customer.getId(), 500.0, "Noida", "DEV-1", 12));

        SessionState session = authenticatedSession(admin);
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);
        AdminUserServlet adminServlet = new AdminUserServlet(
                appUserDAO, new RiskScoringEngine(), ruleConfigDAO, auditLogDAO);

        // Reject out-of-range rule weight.
        RequestState invalidWeight = new RequestState("POST", "/admin/users", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("action", "updateRule")
                .param("ruleName", "Amount Threshold")
                .param("weight", "1.5");
        dispatchThroughFilter(csrfFilter, adminServlet, invalidWeight, new ResponseState());
        assertNotNull(invalidWeight.getAttribute("error"));

        // Boost Amount Threshold weight to 0.80 and disable Odd Hour rule.
        RequestState updateAmount = new RequestState("POST", "/admin/users", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("action", "updateRule")
                .param("ruleName", "Amount Threshold")
                .param("weight", "0.80")
                .param("enabled", "true");
        ResponseState updateResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, adminServlet, updateAmount, updateResp);
        assertEquals("/sentrax/admin/users", updateResp.getRedirectLocation());

        RequestState disableOddHour = new RequestState("POST", "/admin/users", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("action", "updateRule")
                .param("ruleName", "Odd Hour")
                .param("weight", "0.10"); // unchecked enabled checkbox -> disabled
        dispatchThroughFilter(csrfFilter, adminServlet, disableOddHour, new ResponseState());

        RuleConfig oddHourCfg = ruleConfigDAO.findAllAsMap().get("Odd Hour");
        assertNotNull(oddHourCfg);
        assertFalse(oddHourCfg.isEnabled());

        // Evaluate a 2 AM high-amount transaction: Amount Threshold weight 0.80 pushes it to FRAUD,
        // while Odd Hour is disabled and contributes 0.
        FraudDetectionService.ProcessedTransaction processed = service.processTransactionWithDetails(
                new Transaction(customer.getId(), 250_000.0, "INR", "LuxStore", "Noida", "DEV-1",
                        LocalDateTime.now().withHour(2)));

        assertEquals(RiskLevel.FRAUD, processed.getTransaction().getRiskLevel());
        assertTrue(processed.getTransaction().getRiskScore() >= 70.0);
        RiskScoringEngine.RuleEvaluation oddHourEval = processed.getScoringResult().getEvaluations().stream()
                .filter(e -> "Odd Hour".equals(e.getRuleName()))
                .findFirst()
                .orElseThrow();
        assertFalse(oddHourEval.isTriggered());
        assertEquals(0.0, oddHourEval.getWeightedScore(), 0.001);
        assertEquals("Disabled by administrator", oddHourEval.getExplanation());

        // Verify audit trail captured both rule updates and shows on GET /admin/users.
        List<AuditLogEntry> logs = auditLogDAO.findRecent(10);
        assertEquals(2, logs.size());
        assertEquals("RULE_UPDATED", logs.get(0).getAction());

        RequestState adminGet = new RequestState("GET", "/admin/users", session, servletContext);
        dispatchThroughFilter(csrfFilter, adminServlet, adminGet, new ResponseState());
        assertEquals("/adminUsers.jsp", adminGet.getForwardedPath());
        assertNotNull(adminGet.getAttribute("auditLogs"));
    }

    @Test
    public void metricsServletReturnsLiveJsonCountsAndAuditLogsRecordEvents() throws Exception {
        AppUser analyst = appUserDAO.save(new AppUser(0, "ops",
                PasswordUtil.hash("OpsPass123", 10), "Ops Analyst", Role.ANALYST));
        Customer c = customerDAO.save(new Customer(0, "Telemetry User", "t@example.com", "Delhi", "DEV-T"));

        transactionDAO.save(approvedTxn(c.getId(), 400.0, "Delhi", "DEV-T", 14));
        Transaction flagged = new Transaction(c.getId(), 150_000.0, "INR", "Store", "Paris", "DEV-X",
                LocalDateTime.now());
        flagged.setRiskLevel(RiskLevel.FRAUD);
        flagged.setRiskScore(85.0);
        flagged.setStatus(Transaction.Status.FLAGGED);
        transactionDAO.save(flagged);
        alertDAO.save(new Alert(flagged.getId(), "Amount Threshold", "High amount"));

        SessionState session = authenticatedSession(analyst);
        MetricsServlet metricsServlet = new MetricsServlet(transactionDAO, alertDAO);
        RequestState req = new RequestState("GET", "/api/metrics", session, servletContext);
        ResponseState resp = new ResponseState();
        dispatchThroughFilter(csrfFilter, metricsServlet, req, resp);

        assertEquals("application/json; charset=UTF-8", resp.getContentType());
        assertEquals("no-store", resp.getHeader("Cache-Control"));
        String json = resp.getBody();
        assertTrue(json.contains("\"safeCount\":1"));
        assertTrue(json.contains("\"fraudCount\":1"));
        assertTrue(json.contains("\"totalTransactions\":2"));
        assertTrue(json.contains("\"openAlertCount\":1"));
        assertTrue(json.contains("\"flaggedCount\":1"));

        // Resolving case records CASE_DISPOSITION in audit_log.
        service.resolveTransactionCase(flagged.getId(), Transaction.Status.CONFIRMED_FRAUD, "ops", "Verified fraud");
        List<AuditLogEntry> logs = auditLogDAO.findRecent(5);
        assertEquals(1, logs.size());
        assertEquals("CASE_DISPOSITION", logs.get(0).getAction());
        assertEquals("ops", logs.get(0).getActor());
    }

    private Transaction approvedTxn(long customerId, double amount, String loc, String dev, int hour) {
        Transaction t = new Transaction(customerId, amount, "INR", "DailyMart", loc, dev,
                LocalDateTime.now().minusDays(1).withHour(hour));
        t.setStatus(Transaction.Status.APPROVED);
        t.setRiskLevel(RiskLevel.SAFE);
        t.setRiskScore(0.0);
        return t;
    }

    private SessionState authenticatedSession(AppUser user) {
        SessionState session = new SessionState();
        session.getAttributes().put("currentUser", user);
        CsrfUtil.getOrCreateToken(session.asHttpSession(servletContext));
        return session;
    }
}
