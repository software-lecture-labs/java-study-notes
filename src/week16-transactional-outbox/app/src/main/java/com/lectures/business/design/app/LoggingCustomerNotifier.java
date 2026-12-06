package com.lectures.business.design.app;

import com.lectures.business.design.sales.application.CustomerNotifier;
import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Dependent
public class LoggingCustomerNotifier implements CustomerNotifier {

    private static final System.Logger LOG = System.getLogger(LoggingCustomerNotifier.class.getName());

    private final Optional<Path> outageFile;

    @Inject
    public LoggingCustomerNotifier(@ConfigProperty(name = "sales.notifier.outage-file") Optional<String> outageFile) {
        this.outageFile = Objects.requireNonNull(outageFile, "outageFile must not be null").map(Path::of);
    }

    @Override
    public void notify(String customerId, String message) {
        if (outageFile.filter(Files::exists).isPresent()) {
            throw new IllegalStateException("notification service is unavailable, " + customerId + " was not notified");
        }
        LOG.log(System.Logger.Level.INFO, "[notify {0}] {1}", customerId, message);
    }
}
