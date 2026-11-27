package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.AuditLogDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.RuleConfigDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.engine.AlertWebhookNotifier;
import com.synapsecalyx.sentrax.engine.FraudDetectionService;

import javax.servlet.ServletContextEvent;
import javax.servlet.ServletContextListener;
import javax.servlet.annotation.WebListener;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Manages application-scoped resources: initializes the shared
 * {@link FraudDetectionService} and HikariCP pool on startup, and shuts down
 * background alert worker threads before closing the database pool on undeploy.
 */
@WebListener
public class AppLifecycleListener implements ServletContextListener {

    private static final Logger LOGGER = Logger.getLogger(AppLifecycleListener.class.getName());
    private static final long ALERT_SHUTDOWN_TIMEOUT_SECONDS = 15L;

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        DBConnection.getDataSource();
        FraudDetectionService service = new FraudDetectionService(
                new TransactionDAOImpl(),
                new CustomerDAOImpl(),
                new AlertDAOImpl(),
                new RuleConfigDAOImpl(),
                new AuditLogDAOImpl(),
                AlertWebhookNotifier.fromClasspathConfig());
        sce.getServletContext().setAttribute(FraudDetectionService.CONTEXT_ATTRIBUTE, service);
        LOGGER.info("SentraX application initialized (HikariCP pool and FraudDetectionService ready).");
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        Object attr = sce.getServletContext().getAttribute(FraudDetectionService.CONTEXT_ATTRIBUTE);
        if (attr instanceof FraudDetectionService) {
            FraudDetectionService service = (FraudDetectionService) attr;
            boolean terminated = service.shutdown(ALERT_SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!terminated) {
                LOGGER.log(Level.WARNING, "FraudDetectionService alert pool did not terminate cleanly before timeout.");
            }
            sce.getServletContext().removeAttribute(FraudDetectionService.CONTEXT_ATTRIBUTE);
        }
        DBConnection.shutdown();
        LOGGER.info("SentraX application shut down cleanly.");
    }
}
