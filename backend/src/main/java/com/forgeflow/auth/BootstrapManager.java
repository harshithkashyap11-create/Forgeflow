package com.forgeflow.auth;

import com.forgeflow.ForgeFlowApplication;
import java.util.Arrays;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;

/** Offline, explicit operator entry point. Run with the Oracle profile and a terminal. */
public final class BootstrapManager {
    public static void main(String[] args) {
        if (args.length != 2 || System.console() == null) {
            throw new IllegalArgumentException("Run in a terminal with arguments: employee-id username");
        }
        var application = new SpringApplication(ForgeFlowApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setAdditionalProfiles("oracle");
        try (var context = application.run()) {
            var accounts = context.getBean(AccountAdministration.class);
            char[] password = System.console().readPassword("New manager password: ");
            if (password == null) throw new IllegalArgumentException("No password entered.");
            String hash;
            try {
                hash = accounts.bootstrapHash(new String(password));
            } finally {
                Arrays.fill(password, '\0');
            }
            accounts.bootstrap(Long.parseLong(args[0]), args[1], hash);
            System.out.println("Factory manager provisioned.");
        }
    }
}
