package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.AuditLogDAO;
import com.synapsecalyx.sentrax.dao.AuditLogDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.Transaction;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Lists open or resolved alerts (GET) and lets an analyst resolve one (POST). */
@WebServlet("/alerts")
public class AlertServlet extends HttpServlet {

    private final AlertDAO alertDAO;
    private final TransactionDAO transactionDAO;
    private final CustomerDAO customerDAO;
    private final AuditLogDAO auditLogDAO;

    public AlertServlet() {
        this(new AlertDAOImpl(), new TransactionDAOImpl(), new CustomerDAOImpl(), new AuditLogDAOImpl());
    }

    public AlertServlet(AlertDAO alertDAO) {
        this(alertDAO, new TransactionDAOImpl(), new CustomerDAOImpl(), new AuditLogDAOImpl());
    }

    public AlertServlet(AlertDAO alertDAO, TransactionDAO transactionDAO, CustomerDAO customerDAO) {
        this(alertDAO, transactionDAO, customerDAO, new AuditLogDAOImpl());
    }

    public AlertServlet(AlertDAO alertDAO, TransactionDAO transactionDAO,
                        CustomerDAO customerDAO, AuditLogDAO auditLogDAO) {
        this.alertDAO = alertDAO;
        this.transactionDAO = transactionDAO;
        this.customerDAO = customerDAO;
        this.auditLogDAO = auditLogDAO;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }

        String tab = "resolved".equalsIgnoreCase(req.getParameter("tab")) ? "resolved" : "open";
        List<Alert> openAlerts = alertDAO.findUnresolved();
        List<Alert> resolvedAlerts = alertDAO.findResolved();

        Map<Long, Transaction> txnMap = new HashMap<>();
        for (Transaction t : transactionDAO.findAll()) {
            txnMap.put(t.getId(), t);
        }

        req.setAttribute("tab", tab);
        req.setAttribute("alerts", "resolved".equals(tab) ? resolvedAlerts : openAlerts);
        req.setAttribute("openAlertCount", openAlerts.size());
        req.setAttribute("resolvedAlertCount", resolvedAlerts.size());
        req.setAttribute("transactionMap", txnMap);
        req.setAttribute("customerMap", ServletSupport.loadCustomerMap(customerDAO));

        req.getRequestDispatcher("/alerts.jsp").forward(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }

        AppUser current = (AppUser) req.getSession().getAttribute("currentUser");
        String[] batchIds = req.getParameterValues("alertIds");
        if (batchIds != null && batchIds.length > 0) {
            List<Long> ids = new ArrayList<>();
            try {
                for (String raw : batchIds) {
                    ids.add(Long.parseLong(raw));
                }
            } catch (NumberFormatException ex) {
                resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid alert ID in batch.");
                return;
            }
            int resolvedCount = alertDAO.resolveBatch(ids, current.getUsername());
            ServletSupport.recordAudit(auditLogDAO, current.getUsername(), "ALERTS_BULK_RESOLVED",
                    resolvedCount + " alerts", "Batch triage");
            resp.sendRedirect(req.getContextPath() + "/alerts");
            return;
        }
        if ("1".equals(req.getParameter("bulk"))) {
            resp.sendRedirect(req.getContextPath() + "/alerts");
            return;
        }

        long alertId;
        try {
            alertId = Long.parseLong(req.getParameter("alertId"));
        } catch (NumberFormatException ex) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid alert ID.");
            return;
        }

        alertDAO.resolve(alertId, current.getUsername());
        ServletSupport.recordAudit(auditLogDAO, current.getUsername(), "ALERT_RESOLVED",
                "alert#" + alertId, "Marked resolved");

        resp.sendRedirect(req.getContextPath() + "/alerts");
    }
}
