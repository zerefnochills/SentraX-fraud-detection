package com.synapsecalyx.sentrax.servlet;

import com.sun.net.httpserver.HttpServer;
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
import com.synapsecalyx.sentrax.engine.AlertWebhookNotifier;
import com.synapsecalyx.sentrax.engine.FraudDetectionService;
import com.synapsecalyx.sentrax.engine.RiskScoringEngine;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.AppUser;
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
import javax.servlet.http.HttpServletResponse;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.synapsecalyx.sentrax.testsupport.ServletTestSupport.dispatchThroughFilter;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class Stage6IntegrationTest {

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
    public void transactionApiSupportsJsonInspectAndCsrfProtectedDisposition() throws Exception {
        AppUser analyst = appUserDAO.save(new AppUser(0, "soc1",
                PasswordUtil.hash("SocPass1", 10), "SOC Analyst", Role.ANALYST));
        Customer customer = customerDAO.save(new Customer(0, "Drawer Target", "d@example.com", "Noida", "DEV-D1"));

        Transaction txn = new Transaction(customer.getId(), 195_000.0, "INR", "CryptoX",
                "Zurich", "DEV-ROGUE", LocalDateTime.now());
        txn.setRiskScore(88.0);
        txn.setRiskLevel(RiskLevel.FRAUD);
        txn.setStatus(Transaction.Status.FLAGGED);
        transactionDAO.save(txn);
        alertDAO.save(new Alert(txn.getId(), "Amount Threshold", "Spike"));

        SessionState session = authenticatedSession(analyst);
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);
        TransactionApiServlet apiServlet = new TransactionApiServlet(transactionDAO, customerDAO, alertDAO, service);

        // GET /api/transactions/detail returns transaction, customer, and alerts JSON
        RequestState getReq = new RequestState("GET", "/api/transactions/detail", session, servletContext)
                .param("id", String.valueOf(txn.getId()));
        ResponseState getResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, apiServlet, getReq, getResp);
        assertEquals("application/json; charset=UTF-8", getResp.getContentType());
        String body = getResp.getBody();
        assertTrue(body.contains("\"fullName\":\"Drawer Target\""));
        assertTrue(body.contains("\"ruleName\":\"Amount Threshold\""));

        // POST without CSRF -> 403 Forbidden
        RequestState badPost = new RequestState("POST", "/api/transactions/detail", session, servletContext)
                .param("transactionId", String.valueOf(txn.getId()))
                .param("disposition", "CLEARED");
        ResponseState badResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, apiServlet, badPost, badResp);
        assertEquals(HttpServletResponse.SC_FORBIDDEN, badResp.getStatus());

        // POST with X-CSRF-Token header updates disposition and resolves alerts atomically
        RequestState goodPost = new RequestState("POST", "/api/transactions/detail", session, servletContext)
                .header(CsrfUtil.TOKEN_HEADER, csrf)
                .param("transactionId", String.valueOf(txn.getId()))
                .param("disposition", "CLEARED")
                .param("resolutionNote", "Verified with customer");
        ResponseState goodResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, apiServlet, goodPost, goodResp);
        assertTrue(goodResp.getBody().contains("\"status\":\"CLEARED\""));
        assertTrue(alertDAO.findUnresolved().isEmpty());
    }

    @Test
    public void dailyTrendCustomerBaselineAndRuleThresholdsWorkEndToEnd() throws Exception {
        AppUser admin = appUserDAO.save(new AppUser(0, "admin6",
                PasswordUtil.hash("Admin6Pass", 10), "Admin Six", Role.ADMIN));
        Customer c = customerDAO.save(new Customer(0, "Baseline User", "b6@example.com", "Delhi", "DEV-B6"));

        Transaction t1 = new Transaction(c.getId(), 500.0, "INR", "Store", "Delhi", "DEV-B6",
                LocalDateTime.now().minusDays(2));
        t1.setRiskLevel(RiskLevel.SAFE);
        t1.setStatus(Transaction.Status.APPROVED);
        transactionDAO.save(t1);

        Transaction t2 = new Transaction(c.getId(), 2500.0, "INR", "Travel", "Mumbai", "DEV-MOB",
                LocalDateTime.now());
        t2.setRiskLevel(RiskLevel.SUSPICIOUS);
        t2.setRiskScore(42.0);
        t2.setStatus(Transaction.Status.APPROVED);
        transactionDAO.save(t2);

        // CustomerBaseline aggregation
        TransactionDAO.CustomerBaseline baseline = transactionDAO.summarizeCustomerBaseline(c.getId());
        assertEquals(2, baseline.getTxCount());
        assertEquals(1500.0, baseline.getAvgSpend(), 0.01);
        assertEquals(2500.0, baseline.getMaxSpend(), 0.01);
        assertEquals(2, baseline.getDistinctLocations());
        assertEquals(2, baseline.getDistinctDevices());

        // MetricsServlet includes 7-day dailyTrend array
        SessionState session = authenticatedSession(admin);
        MetricsServlet metricsServlet = new MetricsServlet(transactionDAO, alertDAO);
        RequestState metricsReq = new RequestState("GET", "/api/metrics", session, servletContext);
        ResponseState metricsResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, metricsServlet, metricsReq, metricsResp);
        assertTrue(metricsResp.getBody().contains("\"dailyTrend\":["));

        // Admin updates Amount Threshold with custom thresholdValue=5000
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);
        AdminUserServlet adminServlet = new AdminUserServlet(
                appUserDAO, new RiskScoringEngine(), ruleConfigDAO, auditLogDAO);
        RequestState ruleUpdate = new RequestState("POST", "/admin/users", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("action", "updateRule")
                .param("ruleName", "Amount Threshold")
                .param("weight", "0.40")
                .param("thresholdValue", "5000")
                .param("enabled", "true");
        ResponseState ruleResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, adminServlet, ruleUpdate, ruleResp);
        assertEquals("/sentrax/admin/users", ruleResp.getRedirectLocation());

        RuleConfig savedCfg = ruleConfigDAO.findAllAsMap().get("Amount Threshold");
        assertNotNull(savedCfg);
        assertEquals(5000.0, savedCfg.getThresholdValue(), 0.01);
    }

    @Test
    public void fraudServiceDeliversWebhookAsynchronouslyForFlaggedTransaction() throws Exception {
        AtomicReference<String> webhookBody = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", ex -> {
            try (InputStream in = ex.getRequestBody()) {
                webhookBody.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            ex.sendResponseHeaders(200, -1);
            ex.close();
            latch.countDown();
        });
        server.start();

        FraudDetectionService webhookService = null;
        try {
            int port = server.getAddress().getPort();
            webhookService = new FraudDetectionService(
                    transactionDAO, customerDAO, alertDAO, ruleConfigDAO, auditLogDAO,
                    new AlertWebhookNotifier("http://127.0.0.1:" + port + "/hook"));

            Customer blocked = customerDAO.save(new Customer(
                    0, "Webhook Target", "w@example.com", "Noida", "DEV-W", Customer.RiskTier.BLOCKED));
            Transaction saved = webhookService.processTransaction(
                    new Transaction(blocked.getId(), 900.0, "INR", "Shop", "Noida", "DEV-W", LocalDateTime.now()));
            assertEquals(RiskLevel.FRAUD, saved.getRiskLevel());
            assertTrue(latch.await(5, TimeUnit.SECONDS));
            assertTrue(webhookBody.get().contains("\"transactionId\":" + saved.getId()));
        } finally {
            if (webhookService != null) {
                webhookService.shutdown(5, TimeUnit.SECONDS);
            }
            server.stop(0);
        }
    }

    private SessionState authenticatedSession(AppUser user) {
        SessionState session = new SessionState();
        session.getAttributes().put("currentUser", user);
        CsrfUtil.getOrCreateToken(session.asHttpSession(servletContext));
        return session;
    }
}
