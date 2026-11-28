package com.creditsea.lending.bff.routing;

import com.creditsea.lending.bff.routing.RouteConfig.ErrorMapping;
import com.creditsea.lending.bff.routing.RouteConfig.Route;
import com.creditsea.lending.bff.routing.RouteConfig.Rule;
import com.creditsea.lending.bff.routing.RouteConfig.Service;
import com.creditsea.lending.bff.routing.RouteConfig.Target;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads routing configuration from bff_db. */
@Repository
public class RouteConfigRepository {

    /**
     * Row counts and latest {@code updated_at} of every config table. Any insert, update or delete,
     * including one made by hand in SQL, changes it, so polling this one cheap query is enough to
     * know when to reload.
     */
    static final String FINGERPRINT_SQL = """
            SELECT CONCAT_WS('|',
              (SELECT COUNT(*) FROM routes),              (SELECT MAX(updated_at) FROM routes),
              (SELECT COUNT(*) FROM route_targets),       (SELECT MAX(updated_at) FROM route_targets),
              (SELECT COUNT(*) FROM route_rules),         (SELECT MAX(updated_at) FROM route_rules),
              (SELECT COUNT(*) FROM downstream_services), (SELECT MAX(updated_at) FROM downstream_services),
              (SELECT COUNT(*) FROM error_mappings),      (SELECT MAX(updated_at) FROM error_mappings))""";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public RouteConfigRepository(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public String fingerprint() {
        return jdbc.queryForObject(FINGERPRINT_SQL, String.class);
    }

    /** Loads everything in one read-only transaction so the snapshot is consistent. */
    @Transactional(readOnly = true)
    public RouteConfig load() {
        String fingerprint = fingerprint();

        Map<String, List<Target>> targets = new HashMap<>();
        jdbc.query("""
                SELECT route_id, target_order, service_code, http_method, path_template, response_key, required,
                       timeout_ms, retry_attempts, forward_body, forward_query, injected_fields
                FROM route_targets ORDER BY route_id, target_order""", rs -> {
            Integer timeout = (Integer) rs.getObject("timeout_ms");
            targets.computeIfAbsent(rs.getString("route_id"), k -> new ArrayList<>()).add(new Target(
                    rs.getInt("target_order"), rs.getString("service_code"), rs.getString("http_method"),
                    rs.getString("path_template"), rs.getString("response_key"), rs.getBoolean("required"), timeout,
                    rs.getInt("retry_attempts"), rs.getBoolean("forward_body"), rs.getBoolean("forward_query"),
                    rs.getString("injected_fields")));
        });

        Map<String, List<Rule>> rules = new HashMap<>();
        jdbc.query("""
                SELECT id, route_id, rule_type, phase, execution_order, params, enabled
                FROM route_rules ORDER BY route_id, phase, execution_order""", rs -> {
            rules.computeIfAbsent(rs.getString("route_id"), k -> new ArrayList<>()).add(new Rule(
                    rs.getString("id"), rs.getString("rule_type"), rs.getString("phase"), rs.getInt("execution_order"),
                    rs.getString("params"), rs.getBoolean("enabled")));
        });

        List<Route> routes = jdbc.query("""
                SELECT id, route_key, http_method, path_pattern, mode, timeout_ms, priority, enabled
                FROM routes ORDER BY priority, route_key""", (rs, n) -> new Route(
                rs.getString("id"), rs.getString("route_key"), rs.getString("http_method"), rs.getString("path_pattern"),
                rs.getString("mode"), rs.getInt("timeout_ms"), rs.getInt("priority"), rs.getBoolean("enabled"),
                List.copyOf(targets.getOrDefault(rs.getString("id"), List.of())),
                List.copyOf(rules.getOrDefault(rs.getString("id"), List.of()))));

        Map<String, Service> services = new LinkedHashMap<>();
        jdbc.query("SELECT code, base_url, audience, connect_timeout_ms, default_timeout_ms, enabled FROM downstream_services",
                rs -> {
                    services.put(rs.getString("code"), new Service(rs.getString("code"), rs.getString("base_url"),
                            rs.getString("audience"), rs.getInt("connect_timeout_ms"), rs.getInt("default_timeout_ms"),
                            rs.getBoolean("enabled")));
                });

        List<ErrorMapping> mappings = jdbc.query("""
                SELECT service_code, downstream_code, public_code, http_status, public_message FROM error_mappings""",
                (rs, n) -> new ErrorMapping(rs.getString("service_code"), rs.getString("downstream_code"),
                        rs.getString("public_code"), rs.getInt("http_status"), rs.getString("public_message")));

        return new RouteConfig(fingerprint, clock.instant(), routes, services, mappings);
    }
}
