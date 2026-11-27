package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.engine.FraudDetectionService;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.Transaction;

import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;

/**
 * Displays a single transaction with customer context and linked alerts (GET)
 * and handles atomic analyst case disposition (POST).
 */
@WebServlet("/transactions/detail")
public class TransactionDetailServlet extends HttpServlet {

    private final TransactionDAO transactionDAO;
    private final CustomerDAO customerDAO;
    private final AlertDAO alertDAO;
    private volatile FraudDetectionService service;
    private volatile boolean ownsService;

    public TransactionDetailServlet() {
        this(new TransactionDAOImpl(), new CustomerDAOImpl(), new AlertDAOImpl(), null);
    }

    public TransactionDetailServlet(TransactionDAO transactionDAO, CustomerDAO customerDAO,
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

        req.setAttribute("transaction", txn);
        req.setAttribute("customer", customer);
        req.setAttribute("alerts", alertDAO.findByTransactionId(id));
        req.setAttribute("updated", "1".equals(req.getParameter("updated")));
        req.getRequestDispatcher("/transactionDetail.jsp").forward(req, resp);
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
        try {
            activeService.resolveTransactionCase(id, disposition, current.getUsername(), note);
        } catch (IllegalArgumentException ex) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND, ex.getMessage());
            return;
        }

        resp.sendRedirect(req.getContextPath() + "/transactions/detail?id=" + id + "&updated=1");
    }

    private FraudDetectionService getOrCreateService() {
        if (service == null) {
            synchronized (this) {
                if (service == null) {
                    service = new FraudDetectionService(transactionDAO, customerDAO, alertDAO);
                    ownsService = true;
                }
            }
        }
        return service;
    }
}
