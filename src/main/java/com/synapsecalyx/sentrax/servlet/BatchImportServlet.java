package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AuditLogDAO;
import com.synapsecalyx.sentrax.dao.AuditLogDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.engine.FraudDetectionService;
import com.synapsecalyx.sentrax.exception.InvalidTransactionException;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Transaction;

import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Bulk CSV transaction ingestion servlet: scores and persists batches of
 * comma-separated transactions through {@link FraudDetectionService}.
 */
@WebServlet("/transactions/import")
public class BatchImportServlet extends HttpServlet {

    private static final int MAX_ROWS_PER_BATCH = 200;

    private final CustomerDAO customerDAO;
    private final AuditLogDAO auditLogDAO;
    private volatile FraudDetectionService service;
    private volatile boolean ownsService;

    public BatchImportServlet() {
        this(new CustomerDAOImpl(), new AuditLogDAOImpl(), null);
    }

    public BatchImportServlet(CustomerDAO customerDAO, AuditLogDAO auditLogDAO, FraudDetectionService service) {
        this.customerDAO = customerDAO;
        this.auditLogDAO = auditLogDAO;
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
        req.setAttribute("customers", customerDAO.findAll());
        req.getRequestDispatcher("/importTransactions.jsp").forward(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }

        String csvPayload = req.getParameter("csvPayload");
        req.setAttribute("customers", customerDAO.findAll());
        req.setAttribute("csvPayload", csvPayload);

        if (csvPayload == null || csvPayload.isBlank()) {
            req.setAttribute("error", "Please provide at least one CSV transaction row.");
            req.getRequestDispatcher("/importTransactions.jsp").forward(req, resp);
            return;
        }

        String[] lines = csvPayload.split("\\r?\\n");
        if (lines.length > MAX_ROWS_PER_BATCH) {
            req.setAttribute("error", "Batch size exceeds maximum of " + MAX_ROWS_PER_BATCH + " lines.");
            req.getRequestDispatcher("/importTransactions.jsp").forward(req, resp);
            return;
        }

        FraudDetectionService activeService = getOrCreateService();
        List<Transaction> processed = new ArrayList<>();
        List<String> rowErrors = new ArrayList<>();
        int safeCount = 0;
        int suspiciousCount = 0;
        int fraudCount = 0;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            if (i == 0 && line.toLowerCase().startsWith("customerid,")) {
                continue;
            }
            String[] parts = line.split(",", -1);
            if (parts.length < 6) {
                rowErrors.add("Line " + (i + 1) + ": expected 6 comma-separated columns.");
                continue;
            }
            try {
                long customerId = Long.parseLong(parts[0].trim());
                double amount = Double.parseDouble(parts[1].trim());
                String currency = parts[2].trim();
                String merchant = parts[3].trim();
                String location = parts[4].trim();
                String deviceId = parts[5].trim();

                Transaction txn = new Transaction(
                        customerId, amount, currency, merchant, location, deviceId, LocalDateTime.now());
                Transaction saved = activeService.processTransaction(txn);
                processed.add(saved);
                if (saved.getRiskLevel() == RiskLevel.SAFE) {
                    safeCount++;
                } else if (saved.getRiskLevel() == RiskLevel.SUSPICIOUS) {
                    suspiciousCount++;
                } else {
                    fraudCount++;
                }
            } catch (NumberFormatException ex) {
                rowErrors.add("Line " + (i + 1) + ": invalid customerId or amount.");
            } catch (InvalidTransactionException ex) {
                rowErrors.add("Line " + (i + 1) + ": " + ex.getMessage());
            }
        }

        AppUser current = (AppUser) req.getSession().getAttribute("currentUser");
        ServletSupport.recordAudit(auditLogDAO, current != null ? current.getUsername() : "system",
                "BATCH_IMPORTED", processed.size() + " txns",
                String.format("safe=%d, suspicious=%d, fraud=%d, errors=%d",
                        safeCount, suspiciousCount, fraudCount, rowErrors.size()));

        req.setAttribute("processedRows", processed);
        req.setAttribute("rowErrors", rowErrors);
        req.setAttribute("safeCount", safeCount);
        req.setAttribute("suspiciousCount", suspiciousCount);
        req.setAttribute("fraudCount", fraudCount);
        req.getRequestDispatcher("/importTransactions.jsp").forward(req, resp);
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
