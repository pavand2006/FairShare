package com.fairshare.config;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Ensures pre-existing local H2 databases created before Stage 15 allow NULL in
 * {@code users.password_hash} for passwordless Google OAuth accounts.
 * Hibernate {@code ddl-auto=update} does not drop NOT NULL constraints on existing columns.
 */
@Component
@Profile("dev")
public class H2SchemaCompatibilityInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(H2SchemaCompatibilityInitializer.class);

    private final DataSource dataSource;

    public H2SchemaCompatibilityInitializer(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String product = meta.getDatabaseProductName();
            if (product == null || !product.toLowerCase().contains("h2")) {
                return;
            }

            boolean needsAlter = false;
            try (ResultSet cols = meta.getColumns(null, "PUBLIC", "USERS", "PASSWORD_HASH")) {
                if (cols.next()) {
                    String isNullable = cols.getString("IS_NULLABLE");
                    if ("NO".equalsIgnoreCase(isNullable)) {
                        needsAlter = true;
                    }
                }
            }

            if (needsAlter) {
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute("ALTER TABLE users ALTER COLUMN password_hash SET NULL");
                }
                log.info("Updated local H2 users.password_hash column to allow NULL for Google-only accounts.");
            }
        }
    }
}
