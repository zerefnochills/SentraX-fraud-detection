package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AuditLogDAO;
import com.synapsecalyx.sentrax.dao.AuditLogDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.util.HtmlUtil;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.List;
import java.util.Map;

/** Exports filtered transactions as an RFC-4180 CSV file with formula-injection protection. */
@WebServlet("/transactions/export")
public class TransactionExportServlet extends HttpServlet {

    private static final int EXPORT_LIMIT = 5_000;

    private final TransactionDAO transactionDAO;
    private final CustomerDAO customerDAO;
    private final AuditLogDAO auditLogDAO;

    public TransactionExportServlet() {
        this(new TransactionDAOImpl(), new CustomerDAOImpl(), new AuditLogDAOImpl());
    }

    public TransactionExportServlet(TransactionDAO transactionDAO, CustomerDAO customerDAO) {
        this(transactionDAO, customerDAO, new AuditLogDAOImpl());
    }

    public TransactionExportServlet(TransactionDAO transactionDAO, CustomerDAO customerDAO, AuditLogDAO auditLogDAO) {
        this.transactionDAO = transactionDAO;
        this.customerDAO = customerDAO;
        this.auditLogDAO = auditLogDAO;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }

        RiskLevel riskLevel = ServletSupport.parseEnum(req.getParameter("riskLevel"), RiskLevel.class);
        Transaction.Status status = ServletSupport.parseEnum(req.getParameter("status"), Transaction.Status.class);
        String query = req.getParameter("q");

        List<Transaction> rows = transactionDAO.findFiltered(riskLevel, status, query, EXPORT_LIMIT, 0);
        Map<Long, Customer> customers = ServletSupport.loadCustomerMap(customerDAO);

        resp.setContentType("text/csv; charset=UTF-8");
        resp.setHeader("Content-Disposition", "attachment; filename=\"sentrax-transactions.csv\"");

        PrintWriter out = resp.getWriter();
        out.println("ID,Customer,Amount,Currency,Merchant,Location,DeviceID,Timestamp,RiskLevel,RiskScore,Status,ReviewedBy");
        for (Transaction t : rows) {
            Customer c = customers.get(t.getCustomerId());
            String customerName = c != null ? c.getFullName() : ("#" + t.getCustomerId());
            out.print(HtmlUtil.escapeCsvCell(t.getId()));
            out.print(',');
            out.print(HtmlUtil.escapeCsvCell(customerName));
            out.print(',');
            out.print(HtmlUtil.escapeCsvCell(String.format("%.2f", t.getAmount())));
            out.print(',');
            out.print(HtmlUtil.escapeCsvCell(t.getCurrency()));
            out.print(',');
            out.print(HtmlUtil.escapeCsvCell(t.getMerchant()));
            out.print(',');
            out.print(HtmlUtil.escapeCsvCell(t.getLocation()));
            out.print(',');
            out.print(HtmlUtil.escapeCsvCell(t.getDeviceId()));
            out.print(',');
            out.print(HtmlUtil.escapeCsvCell(t.getTimestamp()));
            out.print(',');
            out.print(HtmlUtil.escapeCsvCell(t.getRiskLevel().name()));
            out.print(',');
            out.print(HtmlUtil.escapeCsvCell(String.format("%.1f", t.getRiskScore())));
            out.print(',');
            out.print(HtmlUtil.escapeCsvCell(t.getStatus().name()));
            out.print(',');
            out.println(HtmlUtil.escapeCsvCell(t.getReviewedBy()));
        }
        out.flush();
        AppUser current = (AppUser) req.getSession().getAttribute("currentUser");
        ServletSupport.recordAudit(auditLogDAO, current != null ? current.getUsername() : "system",
                "CSV_EXPORTED", "transactions", rows.size() + " rows");
    }
}
