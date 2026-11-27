package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AuditLogDAO;
import com.synapsecalyx.sentrax.dao.AuditLogDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.Transaction;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Lists and registers customers (/customers) and displays Customer 360 history (/customers/detail). */
@WebServlet(urlPatterns = {"/customers", "/customers/detail"})
public class CustomerServlet extends HttpServlet {

    private final CustomerDAO customerDAO;
    private final TransactionDAO transactionDAO;
    private final AuditLogDAO auditLogDAO;

    public CustomerServlet() {
        this(new CustomerDAOImpl(), new TransactionDAOImpl(), new AuditLogDAOImpl());
    }

    public CustomerServlet(CustomerDAO customerDAO, TransactionDAO transactionDAO) {
        this(customerDAO, transactionDAO, new AuditLogDAOImpl());
    }

    public CustomerServlet(CustomerDAO customerDAO, TransactionDAO transactionDAO, AuditLogDAO auditLogDAO) {
        this.customerDAO = customerDAO;
        this.transactionDAO = transactionDAO;
        this.auditLogDAO = auditLogDAO;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }

        String uri = req.getRequestURI();
        if (uri != null && uri.endsWith("/customers/detail")) {
            showCustomerDetail(req, resp);
            return;
        }

        List<Customer> customers = customerDAO.findAll();
        Map<Long, Integer> txnCounts = new HashMap<>();
        for (Transaction t : transactionDAO.findAll()) {
            txnCounts.merge(t.getCustomerId(), 1, Integer::sum);
        }

        req.setAttribute("customers", customers);
        req.setAttribute("txnCounts", txnCounts);
        req.getRequestDispatcher("/customers.jsp").forward(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }

        String uri = req.getRequestURI();
        if (uri != null && uri.endsWith("/customers/detail")) {
            handleTierUpdate(req, resp);
            return;
        }

        String fullName = trimOrEmpty(req.getParameter("fullName"));
        String email = trimOrEmpty(req.getParameter("email"));
        String homeLocation = trimOrEmpty(req.getParameter("homeLocation"));
        String deviceId = trimOrEmpty(req.getParameter("registeredDeviceId"));
        Customer.RiskTier tier = ServletSupport.parseEnum(req.getParameter("riskTier"), Customer.RiskTier.class);
        if (tier == null) {
            tier = Customer.RiskTier.STANDARD;
        }

        if (fullName.isEmpty() || homeLocation.isEmpty() || deviceId.isEmpty()) {
            req.setAttribute("error", "Full name, home location, and registered device ID are required.");
            doGet(req, resp);
            return;
        }

        Customer saved = customerDAO.save(new Customer(0, fullName, email, homeLocation, deviceId, tier));
        AppUser current = (AppUser) req.getSession().getAttribute("currentUser");
        ServletSupport.recordAudit(auditLogDAO, current != null ? current.getUsername() : "system",
                "CUSTOMER_CREATED", "customer#" + saved.getId(), fullName + " (" + tier.name() + ")");
        resp.sendRedirect(req.getContextPath() + "/customers");
    }

    private void handleTierUpdate(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        long customerId;
        try {
            customerId = Long.parseLong(req.getParameter("customerId"));
        } catch (NumberFormatException ex) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid customer ID.");
            return;
        }
        Customer.RiskTier tier = ServletSupport.parseEnum(req.getParameter("riskTier"), Customer.RiskTier.class);
        if (tier == null) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid risk tier.");
            return;
        }
        if (customerDAO.findById(customerId).isEmpty()) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND, "Customer not found.");
            return;
        }
        customerDAO.updateRiskTier(customerId, tier);
        AppUser current = (AppUser) req.getSession().getAttribute("currentUser");
        ServletSupport.recordAudit(auditLogDAO, current != null ? current.getUsername() : "system",
                "CUSTOMER_TIER_UPDATED", "customer#" + customerId, tier.name());
        resp.sendRedirect(req.getContextPath() + "/customers/detail?id=" + customerId + "&updated=1");
    }

    private void showCustomerDetail(HttpServletRequest req, HttpServletResponse resp)
            throws ServletException, IOException {
        long customerId;
        try {
            customerId = Long.parseLong(req.getParameter("id"));
        } catch (NumberFormatException ex) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid customer ID.");
            return;
        }

        Optional<Customer> customerOpt = customerDAO.findById(customerId);
        if (customerOpt.isEmpty()) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND, "Customer not found.");
            return;
        }

        List<Transaction> history = transactionDAO.findRecentByCustomer(customerId, 50);
        TransactionDAO.CustomerBaseline baseline = transactionDAO.summarizeCustomerBaseline(customerId);
        double avgSpend = baseline.getAvgSpend();

        req.setAttribute("customer", customerOpt.get());
        req.setAttribute("history", history);
        req.setAttribute("averageSpend", avgSpend);
        req.setAttribute("baseline", baseline);
        req.setAttribute("updated", "1".equals(req.getParameter("updated")));
        req.getRequestDispatcher("/customerDetail.jsp").forward(req, resp);
    }

    private String trimOrEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
