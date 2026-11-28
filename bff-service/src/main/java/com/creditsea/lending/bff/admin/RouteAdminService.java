package com.creditsea.lending.bff.admin;

import com.creditsea.lending.bff.admin.RouteAdminDtos.CacheView;
import com.creditsea.lending.bff.admin.RouteAdminDtos.CreateRouteRequest;
import com.creditsea.lending.bff.admin.RouteAdminDtos.RouteView;
import com.creditsea.lending.bff.admin.RouteAdminDtos.UpdateRouteRequest;
import com.creditsea.lending.bff.envelope.BffErrorCode;
import com.creditsea.lending.bff.routing.CompiledRoute;
import com.creditsea.lending.bff.routing.RouteTable;
import com.creditsea.lending.bff.routing.RouteTableProvider;
import com.creditsea.lending.commons.error.ApiException;
import com.creditsea.lending.commons.error.CommonErrorCode;
import com.creditsea.lending.commons.id.Ids;
import com.creditsea.lending.commons.web.RequestIds;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

/**
 * Changes routing configuration. Every change is written with an audit row (who, what, before,
 * after) in the same transaction, then all BFF instances are told to reload, so it is live at once.
 */
@Service
public class RouteAdminService {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final RouteTableProvider routes;
    private final JsonMapper json;

    public RouteAdminService(JdbcTemplate jdbc, TransactionTemplate tx, RouteTableProvider routes, JsonMapper json) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.routes = routes;
        this.json = json;
    }

    public List<RouteView> list() {
        return routes.table().routes().stream().map(RouteAdminService::view).toList();
    }

    public RouteView create(CreateRouteRequest request, String actor) {
        String routeId = Ids.newId();
        try {
            tx.executeWithoutResult(status -> {
                jdbc.update("""
                        INSERT INTO routes (id, route_key, http_method, path_pattern, mode, timeout_ms, priority, enabled, description)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                        routeId, request.routeKey(), request.method(), request.pathPattern(),
                        request.mode() == null ? "PROXY" : request.mode(),
                        request.timeoutMs() == null ? 3000 : request.timeoutMs(),
                        request.priority() == null ? 100 : request.priority(),
                        request.enabled() == null || request.enabled(), request.description());
                int order = 1;
                for (var target : request.targets()) {
                    jdbc.update("""
                            INSERT INTO route_targets (id, route_id, target_order, service_code, http_method, path_template,
                                response_key, required, timeout_ms, retry_attempts, forward_body, forward_query, injected_fields)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                            Ids.newId(), routeId, order++, target.serviceCode(), target.method(), target.pathTemplate(),
                            target.responseKey(), target.required() == null || target.required(), target.timeoutMs(),
                            target.retryAttempts() == null ? 0 : target.retryAttempts(),
                            target.forwardBody() == null || target.forwardBody(),
                            target.forwardQuery() == null || target.forwardQuery(),
                            target.injectedFields() == null ? null : json.writeValueAsString(target.injectedFields()));
                }
                int pre = 1;
                int post = 1;
                for (var rule : request.rules() == null ? List.<RouteAdminDtos.RuleRequest>of() : request.rules()) {
                    String phase = rule.phase() == null ? "PRE" : rule.phase();
                    jdbc.update("""
                            INSERT INTO route_rules (id, route_id, rule_type, phase, execution_order, params)
                            VALUES (?, ?, ?, ?, ?, ?)""",
                            Ids.newId(), routeId, rule.type(), phase, "PRE".equals(phase) ? pre++ : post++,
                            json.writeValueAsString(rule.params() == null ? Map.of() : rule.params()));
                }
                audit("ROUTE", request.routeKey(), "CREATE", null, json.writeValueAsString(request), actor);
            });
        } catch (DuplicateKeyException e) {
            throw new ApiException(CommonErrorCode.CONFLICT, "A route with this key or method and path already exists.");
        }
        return find(routes.refreshEverywhere(), request.routeKey());
    }

    public RouteView update(String routeKey, UpdateRouteRequest request, String actor) {
        tx.executeWithoutResult(status -> {
            Map<String, Object> before = jdbc.queryForList(
                    "SELECT enabled, timeout_ms, priority, description FROM routes WHERE route_key = ? FOR UPDATE", routeKey)
                    .stream().findFirst().orElseThrow(() -> new ApiException(BffErrorCode.ROUTE_NOT_FOUND));
            jdbc.update("""
                    UPDATE routes SET enabled = COALESCE(?, enabled), timeout_ms = COALESCE(?, timeout_ms),
                           priority = COALESCE(?, priority), description = COALESCE(?, description), version = version + 1
                    WHERE route_key = ?""",
                    request.enabled(), request.timeoutMs(), request.priority(), request.description(), routeKey);
            String action = request.enabled() == null ? "UPDATE" : request.enabled() ? "ENABLE" : "DISABLE";
            audit("ROUTE", routeKey, action, json.writeValueAsString(before), json.writeValueAsString(request), actor);
        });
        return find(routes.refreshEverywhere(), routeKey);
    }

    public void delete(String routeKey, String actor) {
        tx.executeWithoutResult(status -> {
            int deleted = jdbc.update("DELETE FROM routes WHERE route_key = ?", routeKey);
            if (deleted == 0) {
                throw new ApiException(BffErrorCode.ROUTE_NOT_FOUND);
            }
            audit("ROUTE", routeKey, "DELETE", null, null, actor);
        });
        routes.refreshEverywhere();
    }

    public CacheView refresh(String actor) {
        RouteTable table = routes.refreshEverywhere();
        tx.executeWithoutResult(status -> audit("CACHE", null, "REFRESH", null, null, actor));
        return cache(table);
    }

    public CacheView cache() {
        return cache(routes.table());
    }

    private CacheView cache(RouteTable table) {
        return new CacheView(table.config().fingerprint(), table.config().loadedAt(), table.source(),
                table.routes().size(),
                (int) table.routes().stream().filter(r -> r.definition().enabled()).count(),
                table.routes().stream().filter(r -> !r.isUsable()).map(r -> r.key() + ": " + r.problem()).toList());
    }

    private void audit(String entity, String entityId, String action, String before, String after, String actor) {
        jdbc.update("""
                INSERT INTO route_config_audit (entity_type, entity_id, action, before_state, after_state, changed_by, request_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)""", entity, entityId, action, before, after, actor, RequestIds.current());
    }

    private static RouteView find(RouteTable table, String routeKey) {
        return table.routes().stream().filter(r -> r.key().equals(routeKey)).findFirst().map(RouteAdminService::view)
                .orElseThrow(() -> new ApiException(BffErrorCode.ROUTE_NOT_FOUND));
    }

    private static RouteView view(CompiledRoute route) {
        var d = route.definition();
        return new RouteView(d.key(), d.method(), d.pathPattern(), d.mode(), d.timeoutMs(), d.priority(), d.enabled(),
                route.isUsable(), route.problem(),
                d.rules().stream().filter(r -> "PRE".equals(r.phase())).map(r -> r.type()).toList(),
                d.rules().stream().filter(r -> "POST".equals(r.phase())).map(r -> r.type()).toList(),
                d.targets().stream().map(t -> t.serviceCode() + " " + t.method() + " " + t.pathTemplate()).toList());
    }
}
