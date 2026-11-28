package com.creditsea.lending.bff.routing;

import com.creditsea.lending.bff.config.BffProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Holds the live routing table and keeps it current, so a route added or changed in bff_db goes
 * live without a restart:
 * <ul>
 *     <li><b>memory</b>: the compiled table every request reads (an atomic reference, swapped whole)</li>
 *     <li><b>Redis</b>: the raw snapshot ({@code bff:routes:snapshot}, TTL 10 min), so instances
 *         starting up or reloading can share one database read</li>
 *     <li><b>change detection</b>: every few seconds a one-row fingerprint query; a different value
 *         triggers a reload. This catches edits made directly in SQL.</li>
 *     <li><b>immediate invalidation</b>: the admin API publishes on {@code bff:routes:invalidate};
 *         every instance reloads at once</li>
 * </ul>
 * If Redis is down, the database is used directly; if the database is down, the last good table
 * keeps serving.
 */
@Component
public class RouteTableProvider implements MessageListener, ApplicationRunner {

    public static final String SNAPSHOT_KEY = "bff:routes:snapshot";
    public static final String INVALIDATION_CHANNEL = "bff:routes:invalidate";
    private static final Logger log = LoggerFactory.getLogger(RouteTableProvider.class);

    private final RouteConfigRepository repository;
    private final RouteCompiler compiler;
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final BffProperties properties;
    private final AtomicReference<RouteTable> current = new AtomicReference<>(RouteTable.empty());

    public RouteTableProvider(RouteConfigRepository repository, RouteCompiler compiler, StringRedisTemplate redis,
                              JsonMapper json, BffProperties properties) {
        this.repository = repository;
        this.compiler = compiler;
        this.redis = redis;
        this.json = json;
        this.properties = properties;
    }

    public RouteTable table() {
        return current.get();
    }

    /** Runs before the application reports ready, so readiness implies a loaded route table. */
    @Override
    public void run(ApplicationArguments args) {
        String fingerprint = repository.fingerprint();
        RouteConfig shared = readSnapshot();
        if (shared != null && fingerprint.equals(shared.fingerprint())) {
            install(compiler.compile(shared, "REDIS"));
        } else {
            reloadFromDatabase();
        }
    }

    /** Polls the fingerprint; reloads only when the configuration actually changed. */
    @Scheduled(fixedDelayString = "${bff.route-refresh-interval:5s}", initialDelayString = "${bff.route-refresh-interval:5s}")
    public void refreshIfChanged() {
        try {
            if (!repository.fingerprint().equals(current.get().config().fingerprint())) {
                log.info("Route configuration changed; reloading");
                reloadFromDatabase();
            }
        } catch (DataAccessException e) {
            log.warn("Route config check failed, keeping current table: {}", e.getClass().getSimpleName());
        }
    }

    /** Reloads now and tells every other instance to do the same. Used by the admin API. */
    public RouteTable refreshEverywhere() {
        RouteTable table = reloadFromDatabase();
        try {
            redis.convertAndSend(INVALIDATION_CHANNEL, table.config().fingerprint());
        } catch (DataAccessException e) {
            log.warn("Could not publish route invalidation: {}", e.getClass().getSimpleName());
        }
        return table;
    }

    /** Another instance changed the configuration. */
    @Override
    public void onMessage(Message message, byte[] pattern) {
        String fingerprint = new String(message.getBody());
        if (!fingerprint.equals(current.get().config().fingerprint())) {
            reloadFromDatabase();
        }
    }

    public synchronized RouteTable reloadFromDatabase() {
        RouteConfig config = repository.load();
        writeSnapshot(config);
        RouteTable table = compiler.compile(config, "DB");
        install(table);
        return table;
    }

    private void install(RouteTable table) {
        current.set(table);
        log.info("Route table installed: {} routes, source {}, fingerprint {}", table.routes().size(), table.source(),
                table.config().fingerprint());
    }

    private RouteConfig readSnapshot() {
        try {
            String raw = redis.opsForValue().get(SNAPSHOT_KEY);
            return raw == null ? null : json.readValue(raw, RouteConfig.class);
        } catch (RuntimeException e) {
            log.warn("Route snapshot unavailable in Redis: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private void writeSnapshot(RouteConfig config) {
        try {
            redis.opsForValue().set(SNAPSHOT_KEY, json.writeValueAsString(config), properties.routeSnapshotTtl());
        } catch (RuntimeException e) {
            log.warn("Could not cache route snapshot: {}", e.getClass().getSimpleName());
        }
    }
}
