package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.engine.FraudDetectionService;
import com.synapsecalyx.sentrax.exception.InvalidTransactionException;
import com.synapsecalyx.sentrax.model.Transaction;

import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;

/**
 * Handles the "submit a new transaction" form and runs it through the
 * fraud detection pipeline. GET shows the form; POST evaluates it.
 */
@WebServlet("/transaction/new")
public class TransactionServlet extends HttpServlet {

    private final CustomerDAO customerDAO;
    private volatile FraudDetectionService service;
    private volatile boolean ownsService;

    public TransactionServlet() {
        this.customerDAO = new CustomerDAOImpl();
    }

    public TransactionServlet(CustomerDAO customerDAO, FraudDetectionService service) {
        this.customerDAO = customerDAO;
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
        req.getRequestDispatcher("/newTransaction.jsp").forward(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }

        FraudDetectionService activeService = getOrCreateService();
        try {
            Transaction transaction = buildFromRequest(req);
            FraudDetectionService.ProcessedTransaction processed =
                    activeService.processTransactionWithDetails(transaction);

            req.setAttribute("scoredTransaction", processed.getTransaction());
            req.setAttribute("scoringResult", processed.getScoringResult());
            req.getRequestDispatcher("/transactionResult.jsp").forward(req, resp);

        } catch (InvalidTransactionException e) {
            forwardWithStickyError(req, resp, e.getMessage());
        } catch (NumberFormatException e) {
            forwardWithStickyError(req, resp, "Amount and customer must be valid numbers.");
        }
    }

    private void forwardWithStickyError(HttpServletRequest req, HttpServletResponse resp, String message)
            throws ServletException, IOException {
        req.setAttribute("error", message);
        req.setAttribute("customers", customerDAO.findAll());
        req.setAttribute("formCustomerId", req.getParameter("customerId"));
        req.setAttribute("formAmount", req.getParameter("amount"));
        req.setAttribute("formCurrency", req.getParameter("currency"));
        req.setAttribute("formMerchant", req.getParameter("merchant"));
        req.setAttribute("formLocation", req.getParameter("location"));
        req.setAttribute("formDeviceId", req.getParameter("deviceId"));
        req.getRequestDispatcher("/newTransaction.jsp").forward(req, resp);
    }

    private FraudDetectionService getOrCreateService() {
        if (service == null) {
            synchronized (this) {
                if (service == null) {
                    service = new FraudDetectionService(
                            new TransactionDAOImpl(),
                            customerDAO,
                            new AlertDAOImpl());
                    ownsService = true;
                }
            }
        }
        return service;
    }

    private Transaction buildFromRequest(HttpServletRequest req) {
        String rawCustomerId = req.getParameter("customerId");
        String rawAmount = req.getParameter("amount");
        long customerId = Long.parseLong(rawCustomerId == null ? "" : rawCustomerId.trim());
        double amount = Double.parseDouble(rawAmount == null ? "" : rawAmount.trim());
        String currency = req.getParameter("currency");
        String merchant = req.getParameter("merchant");
        String location = req.getParameter("location");
        String deviceId = req.getParameter("deviceId");

        return new Transaction(customerId, amount,
                currency == null ? null : currency.trim(),
                merchant == null ? null : merchant.trim(),
                location == null ? null : location.trim(),
                deviceId == null ? null : deviceId.trim(),
                LocalDateTime.now());
    }
}
