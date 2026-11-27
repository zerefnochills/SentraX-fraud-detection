package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.AppUserDAO;
import com.synapsecalyx.sentrax.dao.AppUserDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.engine.FraudDetectionService;
import com.synapsecalyx.sentrax.engine.RiskScoringEngine;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.AppUser;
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
import javax.servlet.http.HttpServletResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.synapsecalyx.sentrax.testsupport.ServletTestSupport.dispatchThroughFilter;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class WorkflowIntegrationTest {

    private AppUserDAO appUserDAO;
    private CustomerDAO customerDAO;
    private TransactionDAO transactionDAO;
    private AlertDAO alertDAO;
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
        service = new FraudDetectionService(transactionDAO, customerDAO, alertDAO);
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
    public void transactionDetailResolvesAlertsAndUpdatesDispositionAtomically() throws Exception {
        AppUser analyst = appUserDAO.save(new AppUser(0, "investigator",
                PasswordUtil.hash("Pass1234", 10), "Investigator", Role.ANALYST));
        Customer customer = customerDAO.save(new Customer(0, "Neha Verma", "neha@example.com", "Delhi", "DEV-N1"));

        Transaction txn = new Transaction(customer.getId(), 180_000.0, "INR", "LuxuryWatch",
                "Zurich", "DEV-ROGUE", LocalDateTime.now());
        txn.setRiskScore(78.0);
        txn.setRiskLevel(RiskLevel.FRAUD);
        txn.setStatus(Transaction.Status.FLAGGED);
        transactionDAO.save(txn);

        alertDAO.save(new Alert(txn.getId(), "Amount Threshold", "Spike"));
        alertDAO.save(new Alert(txn.getId(), "Location Mismatch", "Zurich"));

        SessionState session = authenticatedSession(analyst);
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);

        TransactionDetailServlet detailServlet =
                new TransactionDetailServlet(transactionDAO, customerDAO, alertDAO, service);

        // GET detail page
        RequestState getReq = new RequestState("GET", "/transactions/detail", session, servletContext)
                .param("id", String.valueOf(txn.getId()));
        dispatchThroughFilter(csrfFilter, detailServlet, getReq, new ResponseState());
        assertEquals("/transactionDetail.jsp", getReq.getForwardedPath());

        // POST disposition -> CONFIRMED_FRAUD resolves all alerts in same transaction
        RequestState postReq = new RequestState("POST", "/transactions/detail", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("transactionId", String.valueOf(txn.getId()))
                .param("disposition", "CONFIRMED_FRAUD")
                .param("resolutionNote", "Customer confirmed card was stolen");
        ResponseState postResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, detailServlet, postReq, postResp);
        assertEquals("/sentrax/transactions/detail?id=" + txn.getId() + "&updated=1",
                postResp.getRedirectLocation());

        Transaction updated = transactionDAO.findById(txn.getId()).orElseThrow();
        assertEquals(Transaction.Status.CONFIRMED_FRAUD, updated.getStatus());
        assertEquals("investigator", updated.getReviewedBy());
        assertEquals("Customer confirmed card was stolen", updated.getResolutionNote());
        assertNotNull(updated.getReviewedAt());

        List<Alert> alerts = alertDAO.findByTransactionId(txn.getId());
        assertEquals(2, alerts.size());
        assertTrue(alerts.stream().allMatch(Alert::isResolved));
    }

    @Test
    public void dashboardFilteringAndCsvExportSanitizeAndPaginate() throws Exception {
        AppUser analyst = appUserDAO.save(new AppUser(0, "reporter",
                PasswordUtil.hash("Pass1234", 10), "Reporter", Role.ANALYST));
        Customer customer = customerDAO.save(new Customer(0, "Formula Victim", "fv@example.com", "Noida", "DEV-1"));

        Transaction safe = new Transaction(customer.getId(), 200.0, "INR", "LocalCafe", "Noida", "DEV-1",
                LocalDateTime.now().minusHours(2));
        safe.setRiskScore(5.0);
        safe.setRiskLevel(RiskLevel.SAFE);
        safe.setStatus(Transaction.Status.APPROVED);
        transactionDAO.save(safe);

        Transaction formula = new Transaction(customer.getId(), 50000.0, "INR", "=CMD|'/C calc'!A0",
                "London", "DEV-9", LocalDateTime.now().minusHours(1));
        formula.setRiskScore(75.0);
        formula.setRiskLevel(RiskLevel.FRAUD);
        formula.setStatus(Transaction.Status.FLAGGED);
        transactionDAO.save(formula);

        SessionState session = authenticatedSession(analyst);

        DashboardServlet dashboardServlet = new DashboardServlet(transactionDAO, alertDAO, customerDAO);
        RequestState dashReq = new RequestState("GET", "/dashboard", session, servletContext)
                .param("riskLevel", "FRAUD")
                .param("q", "London");
        dispatchThroughFilter(csrfFilter, dashboardServlet, dashReq, new ResponseState());
        assertEquals("/dashboard.jsp", dashReq.getForwardedPath());
        assertEquals(1, dashReq.getAttribute("totalFiltered"));

        TransactionExportServlet exportServlet = new TransactionExportServlet(transactionDAO, customerDAO);
        RequestState exportReq = new RequestState("GET", "/transactions/export", session, servletContext)
                .param("riskLevel", "FRAUD");
        ResponseState exportResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, exportServlet, exportReq, exportResp);

        assertEquals("text/csv; charset=UTF-8", exportResp.getContentType());
        String csv = exportResp.getBody();
        assertTrue(csv.contains("'=CMD|'/C calc'!A0"));
    }

    @Test
    public void customerRegistrationAndAdminUserManagementWorkEndToEnd() throws Exception {
        AppUser admin = appUserDAO.save(new AppUser(0, "rootadmin",
                PasswordUtil.hash("AdminPass1", 10), "Root Admin", Role.ADMIN));
        SessionState session = authenticatedSession(admin);
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);

        // Register customer
        CustomerServlet customerServlet = new CustomerServlet(customerDAO, transactionDAO);
        RequestState addCust = new RequestState("POST", "/customers", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("fullName", "Aarav Mehta")
                .param("email", "aarav@example.com")
                .param("homeLocation", "Bengaluru")
                .param("registeredDeviceId", "DEV-BLR-1");
        ResponseState addCustResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, customerServlet, addCust, addCustResp);
        assertEquals("/sentrax/customers", addCustResp.getRedirectLocation());

        Customer created = customerDAO.findAll().get(0);
        RequestState custDetail = new RequestState("GET", "/customers/detail", session, servletContext)
                .param("id", String.valueOf(created.getId()));
        dispatchThroughFilter(csrfFilter, customerServlet, custDetail, new ResponseState());
        assertEquals("/customerDetail.jsp", custDetail.getForwardedPath());

        // Admin creates a new analyst and cannot delete self
        AdminUserServlet adminServlet = new AdminUserServlet(appUserDAO, new RiskScoringEngine());
        RequestState createAnalyst = new RequestState("POST", "/admin/users", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("action", "create")
                .param("username", "junior")
                .param("fullName", "Junior Analyst")
                .param("role", "ANALYST")
                .param("password", "JuniorPass1");
        ResponseState createResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, adminServlet, createAnalyst, createResp);
        assertEquals("/sentrax/admin/users", createResp.getRedirectLocation());

        AppUser junior = appUserDAO.findByUsername("junior").orElseThrow();
        assertEquals(Role.ANALYST, junior.getRole());
        assertTrue(PasswordUtil.matches("JuniorPass1", junior.getPasswordHash()));

        // Self-delete blocked
        RequestState selfDelete = new RequestState("POST", "/admin/users", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("action", "delete")
                .param("userId", String.valueOf(admin.getId()));
        dispatchThroughFilter(csrfFilter, adminServlet, selfDelete, new ResponseState());
        assertNotNull(selfDelete.getAttribute("error"));

        // Deleting junior analyst succeeds
        RequestState deleteJunior = new RequestState("POST", "/admin/users", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("action", "delete")
                .param("userId", String.valueOf(junior.getId()));
        dispatchThroughFilter(csrfFilter, adminServlet, deleteJunior, new ResponseState());
        assertTrue(appUserDAO.findById(junior.getId()).isEmpty());

        // Non-admin blocked directly by servlet too
        SessionState analystSession = authenticatedSession(admin);
        analystSession.getAttributes().put("currentUser",
                new AppUser(99L, "other", "x", "Other", Role.ANALYST));
        RequestState forbiddenReq = new RequestState("GET", "/admin/users", analystSession, servletContext);
        ResponseState forbiddenResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, adminServlet, forbiddenReq, forbiddenResp);
        assertEquals(HttpServletResponse.SC_FORBIDDEN, forbiddenResp.getStatus());
    }

    private SessionState authenticatedSession(AppUser user) {
        SessionState session = new SessionState();
        session.getAttributes().put("currentUser", user);
        CsrfUtil.getOrCreateToken(session.asHttpSession(servletContext));
        return session;
    }
}
