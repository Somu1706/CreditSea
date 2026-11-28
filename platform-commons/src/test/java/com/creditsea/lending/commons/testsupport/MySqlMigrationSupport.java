package com.creditsea.lending.commons.testsupport;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.Map;

/**
 * Shared setup for each service's schema tests: the same MySQL version and server settings as
 * docker-compose, the service's real Flyway migrations, and a JdbcTemplate to probe the result.
 */
public final class MySqlMigrationSupport {

    /** Must match the image in docker-compose.yml. */
    public static final DockerImageName MYSQL_IMAGE = DockerImageName.parse("mysql:8.4");

    private MySqlMigrationSupport() {
    }

    /** A MySQL container configured like the Compose one, with an empty database {@code databaseName}. */
    public static MySQLContainer mysql(String databaseName) {
        return new MySQLContainer(MYSQL_IMAGE)
                .withDatabaseName(databaseName)
                .withCommand("--character-set-server=utf8mb4",
                        "--collation-server=utf8mb4_0900_ai_ci",
                        "--default-time-zone=+00:00");
    }

    /** Applies {@code classpath:db/migration} exactly as the service does at startup. */
    public static MigrateResult migrate(MySQLContainer mysql, Map<String, String> placeholders) {
        return Flyway.configure()
                .dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword())
                .locations("classpath:db/migration")
                .placeholders(placeholders)
                .cleanDisabled(true)
                .load()
                .migrate();
    }

    public static JdbcTemplate jdbc(MySQLContainer mysql) {
        return new JdbcTemplate(new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()));
    }
}
