package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Transaction;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;

@WebServlet("/dashboard")
public class DashboardServlet extends HttpServlet {

    private static final int PAGE_SIZE = 15;

    private final TransactionDAO transactionDAO;
    private final AlertDAO alertDAO;
    private final CustomerDAO customerDAO;

    public DashboardServlet() {
        this(new TransactionDAOImpl(), new AlertDAOImpl(), new CustomerDAOImpl());
    }

    public DashboardServlet(TransactionDAO transactionDAO, AlertDAO alertDAO, CustomerDAO customerDAO) {
        this.transactionDAO = transactionDAO;
        this.alertDAO = alertDAO;
        this.customerDAO = customerDAO;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }

        RiskLevel riskFilter = ServletSupport.parseEnum(req.getParameter("riskLevel"), RiskLevel.class);
        Transaction.Status statusFilter = ServletSupport.parseEnum(req.getParameter("status"), Transaction.Status.class);
        String query = req.getParameter("q");
        int requestedPage = ServletSupport.parsePositiveInt(req.getParameter("page"), 1);

        int totalFiltered = transactionDAO.countFiltered(riskFilter, statusFilter, query);
        int totalPages = Math.max(1, (int) Math.ceil(totalFiltered / (double) PAGE_SIZE));
        int currentPage = Math.min(requestedPage, totalPages);
        int offset = (currentPage - 1) * PAGE_SIZE;

        List<Transaction> filtered = transactionDAO.findFiltered(riskFilter, statusFilter, query, PAGE_SIZE, offset);
        List<Transaction> flagged = transactionDAO.findFlagged();
        List<Alert> unresolvedAlerts = alertDAO.findUnresolved();

        int safeCount = transactionDAO.countFiltered(RiskLevel.SAFE, null, null);
        int suspiciousCount = transactionDAO.countFiltered(RiskLevel.SUSPICIOUS, null, null);
        int fraudCount = transactionDAO.countFiltered(RiskLevel.FRAUD, null, null);

        req.setAttribute("recentTransactions", filtered);
        req.setAttribute("flaggedTransactions", flagged);
        req.setAttribute("unresolvedAlerts", unresolvedAlerts);
        req.setAttribute("openAlertCount", unresolvedAlerts.size());
        req.setAttribute("ruleAlertCounts", alertDAO.countAllByRule());
        req.setAttribute("customerMap", ServletSupport.loadCustomerMap(customerDAO));
        req.setAttribute("safeCount", (long) safeCount);
        req.setAttribute("suspiciousCount", (long) suspiciousCount);
        req.setAttribute("fraudCount", (long) fraudCount);
        req.setAttribute("totalFiltered", totalFiltered);
        req.setAttribute("currentPage", currentPage);
        req.setAttribute("totalPages", totalPages);
        req.setAttribute("filterRiskLevel", riskFilter != null ? riskFilter.name() : "");
        req.setAttribute("filterStatus", statusFilter != null ? statusFilter.name() : "");
        req.setAttribute("filterQuery", query != null ? query.trim() : "");

        req.getRequestDispatcher("/dashboard.jsp").forward(req, resp);
    }
}
