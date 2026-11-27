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
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Role;
import com.synapsecalyx.sentrax.model.RuleConfig;
import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.rules.OddHourRule;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.ContextState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.RequestState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.ResponseState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.SessionState;
import com.synapsecalyx.sentrax.testsupport.TestDatabaseSupport;
import com.synapsecalyx.sentrax.util.CsrfUtil;
import com.synapsecalyx.sentrax.util.HtmlUtil;
import com.synapsecalyx.sentrax.util.PasswordUtil;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletContext;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletResponse;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Exhaustive endpoint-by-endpoint and edge-case verification executing the full
 * web.xml filter chain (SecurityHeadersFilter -> CsrfFilter -> AuthFilter -> Servlet).
 */
public class EndpointAndEdgeCaseAuditTest {

    private AppUserDAO appUserDAO;
    private CustomerDAO customerDAO;
    private TransactionDAO transactionDAO;
    private AlertDAO alertDAO;
    private RuleConfigDAO ruleConfigDAO;
    private AuditLogDAO auditLogDAO;
    private FraudDetectionService service;

    private SecurityHeadersFilter headersFilter;
    private CsrfFilter csrfFilter;
    private AuthFilter authFilter;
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

        headersFilter = new SecurityHeadersFilter();
        csrfFilter = new CsrfFilter();
        authFilter = new AuthFilter();
        servletContext = new ContextState().asServletContext();
        servletContext.setAttribute(FraudDetectionService.CONTEXT_ATTRIBUTE, service);
    }

    @After
    public void tearDown() {
        service.shutdown(5, TimeUnit.SECONDS);
        DBConnection.shutdown();
    }

    @Test
    public void fullFilterChainCoversAllEndpointsAndInvalidInputs() throws Exception {
        AppUser analyst = appUserDAO.save(new AppUser(0, "audit_analyst",
                PasswordUtil.hash("AuditPass1", 10), "Audit Analyst", Role.ANALYST));
        AppUser admin = appUserDAO.save(new AppUser(0, "audit_admin",
                PasswordUtil.hash("AuditPass1", 10), "Audit Admin", Role.ADMIN));
        Customer customer = customerDAO.save(new Customer(0, "Edge User", "edge@example.com", "Noida", "DEV-E1"));

        // 1. Unauthenticated GET to every protected route redirects to /login with security headers
        List<String> protectedRoutes = Arrays.asList(
                "/dashboard", "/transaction/new", "/transactions/import", "/transactions/detail",
                "/transactions/export", "/alerts", "/customers", "/customers/detail",
                "/account/password", "/admin/users", "/api/metrics", "/api/transactions/detail");
        DashboardServlet dummyServlet = new DashboardServlet(transactionDAO, alertDAO, customerDAO);
        for (String route : protectedRoutes) {
            RequestState unauth = new RequestState("GET", route, null, servletContext);
            ResponseState resp = new ResponseState();
            dispatchFullChain(dummyServlet, unauth, resp);
            assertEquals("Expected redirect to login for " + route, "/sentrax/login", resp.getRedirectLocation());
            assertEquals("DENY", resp.getHeader("X-Frame-Options"));
            assertEquals("nosniff", resp.getHeader("X-Content-Type-Options"));
        }

        // Authenticate as analyst
        SessionState session = loginThroughChain("audit_analyst", "AuditPass1");
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);

        // 2. /transaction/new edge cases (null amount, NaN, Infinity, oversized merchant)
        TransactionServlet txnServlet = new TransactionServlet(customerDAO, service);
        RequestState nullAmount = new RequestState("POST", "/transaction/new", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("customerId", String.valueOf(customer.getId()));
        dispatchFullChain(txnServlet, nullAmount, new ResponseState());
        assertEquals("/newTransaction.jsp", nullAmount.getForwardedPath());
        assertNotNull(nullAmount.getAttribute("error"));

        for (String badAmt : Arrays.asList("NaN", "Infinity", "-50", "0")) {
            RequestState bad = new RequestState("POST", "/transaction/new", session, servletContext)
                    .param(CsrfUtil.TOKEN_PARAM, csrf)
                    .param("customerId", String.valueOf(customer.getId()))
                    .param("amount", badAmt)
                    .param("currency", "INR")
                    .param("merchant", "Shop")
                    .param("location", "Noida")
                    .param("deviceId", "DEV-E1");
            dispatchFullChain(txnServlet, bad, new ResponseState());
            assertEquals("/newTransaction.jsp", bad.getForwardedPath());
            assertNotNull("Expected error for amount=" + badAmt, bad.getAttribute("error"));
        }

        RequestState tooLongMerchant = new RequestState("POST", "/transaction/new", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("customerId", String.valueOf(customer.getId()))
                .param("amount", "100")
                .param("currency", "INR")
                .param("merchant", "M".repeat(120))
                .param("location", "Noida")
                .param("deviceId", "DEV-E1");
        dispatchFullChain(txnServlet, tooLongMerchant, new ResponseState());
        assertNotNull(tooLongMerchant.getAttribute("error"));

        // Valid transaction submission
        RequestState validTxn = new RequestState("POST", "/transaction/new", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("customerId", String.valueOf(customer.getId()))
                .param("amount", "450")
                .param("currency", "INR")
                .param("merchant", "AT&T Store")
                .param("location", "Noida")
                .param("deviceId", "DEV-E1");
        dispatchFullChain(txnServlet, validTxn, new ResponseState());
        assertEquals("/transactionResult.jsp", validTxn.getForwardedPath());

        // 3. /dashboard pagination clamping + special-character query
        RequestState dashReq = new RequestState("GET", "/dashboard", session, servletContext)
                .param("page", "999")
                .param("q", "AT&T");
        dispatchFullChain(dummyServlet, dashReq, new ResponseState());
        assertEquals("/dashboard.jsp", dashReq.getForwardedPath());
        assertEquals(1, dashReq.getAttribute("currentPage"));
        assertEquals(1, dashReq.getAttribute("totalFiltered"));

        // 4. /transactions/detail and /api/transactions/detail invalid/missing IDs
        TransactionDetailServlet detailServlet =
                new TransactionDetailServlet(transactionDAO, customerDAO, alertDAO, service);
        TransactionApiServlet apiServlet =
                new TransactionApiServlet(transactionDAO, customerDAO, alertDAO, service);

        ResponseState badIdResp = new ResponseState();
        dispatchFullChain(detailServlet, new RequestState("GET", "/transactions/detail", session, servletContext)
                .param("id", "abc"), badIdResp);
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, badIdResp.getStatus());

        ResponseState missingIdResp = new ResponseState();
        dispatchFullChain(apiServlet, new RequestState("GET", "/api/transactions/detail", session, servletContext)
                .param("id", "999999"), missingIdResp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, missingIdResp.getStatus());

        // 5. /alerts empty bulk resolve redirects cleanly instead of 400
        AlertServlet alertServlet = new AlertServlet(alertDAO, transactionDAO, customerDAO, auditLogDAO);
        ResponseState emptyBulkResp = new ResponseState();
        dispatchFullChain(alertServlet, new RequestState("POST", "/alerts", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("bulk", "1"), emptyBulkResp);
        assertEquals("/sentrax/alerts", emptyBulkResp.getRedirectLocation());

        // 6. /customers edge cases (blank required fields -> error; nonexistent id -> 404; bad tier -> 400)
        CustomerServlet customerServlet = new CustomerServlet(customerDAO, transactionDAO, auditLogDAO);
        RequestState blankCust = new RequestState("POST", "/customers", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("fullName", " ");
        dispatchFullChain(customerServlet, blankCust, new ResponseState());
        assertNotNull(blankCust.getAttribute("error"));

        ResponseState missingCustResp = new ResponseState();
        dispatchFullChain(customerServlet, new RequestState("GET", "/customers/detail", session, servletContext)
                .param("id", "999999"), missingCustResp);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, missingCustResp.getStatus());

        ResponseState badTierResp = new ResponseState();
        dispatchFullChain(customerServlet, new RequestState("POST", "/customers/detail", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("customerId", String.valueOf(customer.getId()))
                .param("riskTier", "INVALID_TIER"), badTierResp);
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, badTierResp.getStatus());

        // 7. /transactions/import edge cases (empty payload, NaN row)
        BatchImportServlet importServlet = new BatchImportServlet(customerDAO, auditLogDAO, service);
        RequestState emptyBatch = new RequestState("POST", "/transactions/import", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("csvPayload", "   ");
        dispatchFullChain(importServlet, emptyBatch, new ResponseState());
        assertNotNull(emptyBatch.getAttribute("error"));

        RequestState nanBatch = new RequestState("POST", "/transactions/import", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("csvPayload", customer.getId() + ",NaN,INR,Shop,Noida,DEV-E1");
        dispatchFullChain(importServlet, nanBatch, new ResponseState());
        @SuppressWarnings("unchecked")
        List<String> rowErrors = (List<String>) nanBatch.getAttribute("rowErrors");
        assertEquals(1, rowErrors.size());

        // 8. /account/password validation edge cases
        PasswordChangeServlet pwServlet = new PasswordChangeServlet(appUserDAO, auditLogDAO);
        RequestState shortPw = new RequestState("POST", "/account/password", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("currentPassword", "AuditPass1")
                .param("newPassword", "short")
                .param("confirmPassword", "short");
        dispatchFullChain(pwServlet, shortPw, new ResponseState());
        assertNotNull(shortPw.getAttribute("error"));

        // 9. /admin/users edge cases (analyst blocked 403; admin rejects NaN weight, negative threshold, oversized username)
        AdminUserServlet adminServlet = new AdminUserServlet(
                appUserDAO, new RiskScoringEngine(), ruleConfigDAO, auditLogDAO);
        ResponseState analystForbidden = new ResponseState();
        dispatchFullChain(adminServlet, new RequestState("GET", "/admin/users", session, servletContext), analystForbidden);
        assertEquals(HttpServletResponse.SC_FORBIDDEN, analystForbidden.getStatus());

        SessionState adminSession = loginThroughChain("audit_admin", "AuditPass1");
        String adminCsrf = (String) adminSession.getAttributes().get(CsrfUtil.SESSION_ATTR);

        for (String badWeight : Arrays.asList("NaN", "-0.1", "1.1")) {
            RequestState badRule = new RequestState("POST", "/admin/users", adminSession, servletContext)
                    .param(CsrfUtil.TOKEN_PARAM, adminCsrf)
                    .param("action", "updateRule")
                    .param("ruleName", "Amount Threshold")
                    .param("weight", badWeight);
            dispatchFullChain(adminServlet, badRule, new ResponseState());
            assertNotNull("Expected error for weight=" + badWeight, badRule.getAttribute("error"));
        }

        RequestState badThreshold = new RequestState("POST", "/admin/users", adminSession, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, adminCsrf)
                .param("action", "updateRule")
                .param("ruleName", "Amount Threshold")
                .param("weight", "0.30")
                .param("thresholdValue", "NaN");
        dispatchFullChain(adminServlet, badThreshold, new ResponseState());
        assertNotNull(badThreshold.getAttribute("error"));

        RequestState longUsername = new RequestState("POST", "/admin/users", adminSession, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, adminCsrf)
                .param("action", "create")
                .param("username", "u".repeat(60))
                .param("fullName", "Too Long")
                .param("role", "ANALYST")
                .param("password", "ValidPass1");
        dispatchFullChain(adminServlet, longUsername, new ResponseState());
        assertNotNull(longUsername.getAttribute("error"));

        // 10. /logout POST invalidates session
        LogoutServlet logoutServlet = new LogoutServlet();
        ResponseState logoutResp = new ResponseState();
        dispatchFullChain(logoutServlet, new RequestState("POST", "/logout", adminSession, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, adminCsrf), logoutResp);
        assertEquals("/sentrax/login", logoutResp.getRedirectLocation());
        assertTrue(adminSession.isInvalidated());
    }

    @Test
    public void ruleEngineAndUtilEdgeCasesHold() {
        // Null history passed to RiskScoringEngine must not throw NPE
        RiskScoringEngine engine = new RiskScoringEngine();
        Customer customer = new Customer(1, "Null Hist", "n@example.com", "Noida", "DEV-1");
        Transaction tx = new Transaction(1, 500.0, "INR", "Store", "Noida", "DEV-1", LocalDateTime.now().withHour(14));
        RiskScoringEngine.ScoringResult res = engine.score(tx, customer, null);
        assertEquals(RiskLevel.SAFE, res.getLevel());

        // Null-timestamp entry inside history must not break VelocityRule
        Transaction brokenHist = new Transaction(1, 500.0, "INR", "Store", "Noida", "DEV-1", null);
        RiskScoringEngine.ScoringResult res2 = engine.score(tx, customer, Collections.singletonList(brokenHist));
        assertEquals(RiskLevel.SAFE, res2.getLevel());

        // OddHourRule midnight wrap-around (22..03)
        OddHourRule oddHour = new OddHourRule();
        RuleConfig wrapCfg = new RuleConfig("Odd Hour", 0.10, true, 22.0, 3, "admin", LocalDateTime.now());
        assertEquals(40.0, oddHour.evaluate(
                new Transaction(1, 100, "INR", "S", "Noida", "D", LocalDateTime.now().withHour(23)),
                customer, Collections.emptyList(), wrapCfg), 0.001);
        assertEquals(40.0, oddHour.evaluate(
                new Transaction(1, 100, "INR", "S", "Noida", "D", LocalDateTime.now().withHour(2)),
                customer, Collections.emptyList(), wrapCfg), 0.001);
        assertEquals(0.0, oddHour.evaluate(
                new Transaction(1, 100, "INR", "S", "Noida", "D", LocalDateTime.now().withHour(14)),
                customer, Collections.emptyList(), wrapCfg), 0.001);

        // RiskLevel boundary checks
        assertEquals(RiskLevel.SAFE, RiskLevel.fromScore(0.0));
        assertEquals(RiskLevel.SAFE, RiskLevel.fromScore(34.99));
        assertEquals(RiskLevel.SUSPICIOUS, RiskLevel.fromScore(35.0));
        assertEquals(RiskLevel.SUSPICIOUS, RiskLevel.fromScore(69.99));
        assertEquals(RiskLevel.FRAUD, RiskLevel.fromScore(70.0));
        assertEquals(RiskLevel.FRAUD, RiskLevel.fromScore(100.0));

        // URL query param encoding
        assertEquals("AT%26T+%2B+Co", HtmlUtil.encodeUrlParam("AT&T + Co"));
        assertFalse(HtmlUtil.encodeUrlParam("AT&T").contains("&"));
    }

    private SessionState loginThroughChain(String username, String password) throws Exception {
        SessionState session = new SessionState();
        LoginServlet loginServlet = new LoginServlet(appUserDAO);
        dispatchFullChain(loginServlet, new RequestState("GET", "/login", session, servletContext), new ResponseState());
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);

        ResponseState resp = new ResponseState();
        dispatchFullChain(loginServlet, new RequestState("POST", "/login", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("username", username)
                .param("password", password), resp);
        assertEquals("/sentrax/dashboard", resp.getRedirectLocation());
        return session;
    }

    private void dispatchFullChain(HttpServlet servlet, RequestState reqState, ResponseState respState)
            throws Exception {
        List<Filter> filters = Arrays.asList(headersFilter, csrfFilter, authFilter);
        FilterChain terminal = (req, res) -> servlet.service(req, res);
        FilterChain chain = terminal;
        for (int i = filters.size() - 1; i >= 0; i--) {
            Filter current = filters.get(i);
            FilterChain next = chain;
            chain = (req, res) -> current.doFilter(req, res, next);
        }
        chain.doFilter(reqState.asHttpServletRequest(), respState.asHttpServletResponse());
    }
}
