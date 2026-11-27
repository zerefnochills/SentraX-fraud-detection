package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.engine.FraudDetectionService;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.util.JsonUtil;

import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * JSON endpoint powering the dashboard slide-over Quick-Inspector drawer.
 * GET returns transaction + customer + linked alerts; POST executes atomic disposition.
 */
@WebServlet("/api/transactions/detail")
public class TransactionApiServlet extends HttpServlet {

    private final TransactionDAO transactionDAO;
    private final CustomerDAO customerDAO;
    private final AlertDAO alertDAO;
    private volatile FraudDetectionService service;
    private volatile boolean ownsService;

    public TransactionApiServlet() {
        this(new TransactionDAOImpl(), new CustomerDAOImpl(), new AlertDAOImpl(), null);
    }

    public TransactionApiServlet(TransactionDAO transactionDAO, CustomerDAO customerDAO,
                                 AlertDAO alertDAO, FraudDetectionService service) {
        this.transactionDAO = transactionDAO;
        this.customerDAO = customerDAO;
        this.alertDAO = alertDAO;
        this.service = service;
        this.ownsService = false;
    }

    @Override
    public void init() throws ServletException {
        super.init();
        if (this.service == null) {
            ServletContext ctx = getServletContext();
            this.service = ServletSupport.resolveSharedService(ctx, customerDAO);
            this.ownsService = !ServletSupport.isSharedService(ctx, this.service);
        }
    }

    @Override
    public void destroy() {
        if (ownsService && service != null) {
            service.shutdown();
        }
        super.destroy();
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }
        long id;
        try {
            id = Long.parseLong(req.getParameter("id"));
        } catch (NumberFormatException ex) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid transaction ID.");
            return;
        }

        Optional<Transaction> txnOpt = transactionDAO.findById(id);
        if (txnOpt.isEmpty()) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND, "Transaction not found.");
            return;
        }

        Transaction txn = txnOpt.get();
        Customer customer = customerDAO.findById(txn.getCustomerId()).orElse(null);
        List<Alert> alerts = alertDAO.findByTransactionId(id);

        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        PrintWriter out = resp.getWriter();
        out.print(buildDetailJson(txn, customer, alerts));
        out.flush();
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }
        long id;
        try {
            id = Long.parseLong(req.getParameter("transactionId"));
        } catch (NumberFormatException ex) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid transaction ID.");
            return;
        }

        Transaction.Status disposition =
                ServletSupport.parseEnum(req.getParameter("disposition"), Transaction.Status.class);
        if (disposition != Transaction.Status.CLEARED && disposition != Transaction.Status.CONFIRMED_FRAUD) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid disposition.");
            return;
        }

        String note = req.getParameter("resolutionNote");
        if (note != null && note.length() > 255) {
            note = note.substring(0, 255);
        }

        AppUser current = (AppUser) req.getSession().getAttribute("currentUser");
        FraudDetectionService activeService = getOrCreateService();
        Transaction updated;
        try {
            updated = activeService.resolveTransactionCase(id, disposition, current.getUsername(), note);
        } catch (IllegalArgumentException ex) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND, ex.getMessage());
            return;
        }

        int openAlerts = alertDAO.findUnresolved().size();
        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        PrintWriter out = resp.getWriter();
        out.print("{"
                + "\"id\":" + updated.getId() + ","
                + "\"status\":" + JsonUtil.quote(updated.getStatus().name()) + ","
                + "\"reviewedBy\":" + JsonUtil.quote(updated.getReviewedBy()) + ","
                + "\"resolutionNote\":" + JsonUtil.quote(updated.getResolutionNote()) + ","
                + "\"openAlertCount\":" + openAlerts
                + "}");
        out.flush();
    }

    private String buildDetailJson(Transaction t, Customer c, List<Alert> alerts) {
        StringBuilder alertsJson = new StringBuilder("[");
        for (int i = 0; i < alerts.size(); i++) {
            Alert a = alerts.get(i);
            if (i > 0) alertsJson.append(',');
            alertsJson.append("{")
                    .append("\"id\":").append(a.getId()).append(',')
                    .append("\"ruleName\":").append(JsonUtil.quote(a.getRuleName())).append(',')
                    .append("\"message\":").append(JsonUtil.quote(a.getMessage())).append(',')
                    .append("\"resolved\":").append(a.isResolved())
                    .append("}");
        }
        alertsJson.append(']');

        String customerJson = c == null ? "null" : ("{"
                + "\"id\":" + c.getId() + ","
                + "\"fullName\":" + JsonUtil.quote(c.getFullName()) + ","
                + "\"homeLocation\":" + JsonUtil.quote(c.getHomeLocation()) + ","
                + "\"registeredDeviceId\":" + JsonUtil.quote(c.getRegisteredDeviceId()) + ","
                + "\"riskTier\":" + JsonUtil.quote(c.getRiskTier().name())
                + "}");

        return "{"
                + "\"transaction\":{"
                + "\"id\":" + t.getId() + ","
                + "\"customerId\":" + t.getCustomerId() + ","
                + "\"amount\":" + String.format(Locale.ROOT, "%.2f", t.getAmount()) + ","
                + "\"currency\":" + JsonUtil.quote(t.getCurrency()) + ","
                + "\"merchant\":" + JsonUtil.quote(t.getMerchant()) + ","
                + "\"location\":" + JsonUtil.quote(t.getLocation()) + ","
                + "\"deviceId\":" + JsonUtil.quote(t.getDeviceId()) + ","
                + "\"timestamp\":" + JsonUtil.quote(t.getTimestamp()) + ","
                + "\"riskScore\":" + String.format(Locale.ROOT, "%.1f", t.getRiskScore()) + ","
                + "\"riskLevel\":" + JsonUtil.quote(t.getRiskLevel().name()) + ","
                + "\"status\":" + JsonUtil.quote(t.getStatus().name()) + ","
                + "\"reviewedBy\":" + JsonUtil.quote(t.getReviewedBy()) + ","
                + "\"resolutionNote\":" + JsonUtil.quote(t.getResolutionNote())
                + "},"
                + "\"customer\":" + customerJson + ","
                + "\"alerts\":" + alertsJson
                + "}";
    }

    private FraudDetectionService getOrCreateService() {
        if (service == null) {
            synchronized (this) {
                if (service == null) {
                    service = ServletSupport.resolveSharedService(getServletContext(), customerDAO);
                    ownsService = !ServletSupport.isSharedService(getServletContext(), service);
                }
            }
        }
        return service;
    }
}
