package com.agentx.platform.server.stream;

import com.agentx.platform.persistence.jdbc.JdbcPgRunEventNotifier;
import com.agentx.platform.persistence.jdbc.JdbcPostgresSupport;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Single dedicated PostgreSQL LISTEN connection that turns {@code NOTIFY}
 * payloads (run ids) into in-process {@link RunEventWakeup} signals.
 *
 * <p>There is exactly one connection and one daemon thread per application
 * instance, never one per SSE request. The listener is only a latency hint:
 * SSE pumps always re-read persisted state and events. When notifications are
 * disabled, the datasource is not PostgreSQL, or the connection drops, pumps
 * keep their normal polling timeout. A dropped connection is closed and
 * re-opened with bounded exponential backoff ({@value #INITIAL_BACKOFF_MS} ms
 * doubling to {@value #MAX_BACKOFF_MS} ms), re-issuing {@code LISTEN} each time.
 * Notifications missed while disconnected are recovered by polling; the event
 * table remains the source of truth.</p>
 *
 * <p>For a {@link HikariDataSource} the listener opens an independent
 * non-pooled JDBC connection from the configured URL/user/password/properties
 * instead of holding a business-pool connection for its lifetime. Other
 * datasources are used as a direct fallback and the connection is always
 * returned/closed. Normal shutdown executes {@code UNLISTEN <channel>} on the
 * active connection before closing it.</p>
 */
public final class PgRunEventListener implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PgRunEventListener.class);

    public static final String CHANNEL = JdbcPgRunEventNotifier.CHANNEL;

    private static final long INITIAL_BACKOFF_MS = 200L;
    private static final long MAX_BACKOFF_MS = 5_000L;
    private static final long STABLE_CONNECTION_NANOS = TimeUnit.SECONDS.toNanos(5L);
    private static final int NOTIFICATION_WAIT_MS = 500;
    private static final long KEEPALIVE_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(20L);

    private final DataSource dataSource;
    private final RunEventWakeup wakeup;
    private final boolean enabled;
    private final ConnectionFactory connectionFactory;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean listening = new AtomicBoolean(false);
    private final AtomicLong notificationsReceived = new AtomicLong();
    private final AtomicLong reconnectAttempts = new AtomicLong();
    private final AtomicReference<Thread> listenerThread = new AtomicReference<>();
    private final AtomicReference<Connection> activeConnection = new AtomicReference<>();

    @FunctionalInterface
    interface ConnectionFactory {
        Connection open() throws SQLException;
    }

    public PgRunEventListener(DataSource dataSource, RunEventWakeup wakeup, boolean enabled) {
        this(dataSource, wakeup, enabled, connectionFactory(dataSource));
    }

    /**
     * Test seam: lets tests drive the listener with a fake PostgreSQL
     * connection without a real pool or server.
     */
    PgRunEventListener(
        DataSource dataSource,
        RunEventWakeup wakeup,
        boolean enabled,
        ConnectionFactory connectionFactory
    ) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.wakeup = Objects.requireNonNull(wakeup, "wakeup");
        this.enabled = enabled;
        this.connectionFactory =
            Objects.requireNonNull(connectionFactory, "connectionFactory");
    }

    @Override
    public void start() {
        if (!enabled) {
            log.debug("agentx.events.pg-notify.enabled=false; SSE keeps polling");
            return;
        }
        if (!JdbcPostgresSupport.isPostgres(dataSource)) {
            log.info("agentx.events.pg-notify.enabled=true but the datasource is not PostgreSQL; "
                + "SSE keeps polling without LISTEN");
            return;
        }
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Thread worker = new Thread(this::listenLoop, "agentx-pg-notify-listener");
        worker.setDaemon(true);
        listenerThread.set(worker);
        worker.start();
    }

    @Override
    public void stop() {
        running.set(false);
        Thread worker = listenerThread.getAndSet(null);
        if (worker != null) {
            worker.interrupt();
        }
        closeActiveConnection();
        if (worker != null) {
            try {
                worker.join(2_000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        // A worker that lost the race with shutdown may have registered a new
        // connection after the first close; release it as a final safety net.
        closeActiveConnection();
        listening.set(false);
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public int getPhase() {
        return 0;
    }

    @Override
    public void stop(Runnable callback) {
        stop();
        callback.run();
    }

    /** True when notification is enabled for this instance (not necessarily connected). */
    public boolean isEnabled() {
        return enabled;
    }

    /** True while a dedicated connection is currently in LISTEN state. */
    public boolean isListening() {
        return listening.get();
    }

    /** Total notifications received since startup; diagnostics and tests only. */
    public long notificationsReceived() {
        return notificationsReceived.get();
    }

    /** Number of connection/reconnect failures since startup; diagnostics and tests only. */
    public long reconnectAttempts() {
        return reconnectAttempts.get();
    }

    private void listenLoop() {
        long backoffMs = INITIAL_BACKOFF_MS;
        try {
            Class<?> pgConnectionType = Class.forName("org.postgresql.PGConnection");
            Method getNotifications = pgConnectionType.getMethod("getNotifications", int.class);
            while (running.get()) {
                Connection connection = null;
                long listenStartedAt = 0L;
                try {
                    connection = openListenConnection();
                    listenStartedAt = System.nanoTime();
                    listen(connection, pgConnectionType, getNotifications);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception failure) {
                    if (!running.get()) {
                        break;
                    }
                    if (listenStartedAt != 0L
                        && System.nanoTime() - listenStartedAt >= STABLE_CONNECTION_NANOS) {
                        backoffMs = INITIAL_BACKOFF_MS;
                    }
                    reconnectAttempts.incrementAndGet();
                    log.warn("PostgreSQL LISTEN connection lost; SSE keeps polling and the listener "
                        + "will reconnect", failure);
                } finally {
                    listening.set(false);
                    if (connection != null) {
                        releaseConnection(connection);
                    }
                }
                if (!running.get()) {
                    break;
                }
                if (!awaitBackoff(backoffMs)) {
                    break;
                }
                backoffMs = Math.min(MAX_BACKOFF_MS, backoffMs * 2L);
            }
        } catch (ClassNotFoundException | NoSuchMethodException unsupported) {
            log.warn("PostgreSQL JDBC driver notification API is unavailable; SSE keeps polling");
        } finally {
            listening.set(false);
            // Only the registered thread may end this lifecycle; stop() clears
            // the registration before joining, so a stale worker can never
            // clobber a listener that was restarted in the meantime.
            if (listenerThread.compareAndSet(Thread.currentThread(), null)) {
                running.set(false);
                closeActiveConnection();
            }
        }
    }

    private Connection openListenConnection() throws SQLException {
        Connection connection = connectionFactory.open();
        try {
            connection.setAutoCommit(true);
            try (Statement statement = connection.createStatement()) {
                statement.execute("LISTEN " + CHANNEL);
            }
            activeConnection.set(connection);
            listening.set(true);
            log.info("Listening for PostgreSQL run-event notifications on channel '{}'", CHANNEL);
            return connection;
        } catch (SQLException | RuntimeException failure) {
            closeQuietly(connection);
            throw failure;
        }
    }

    private void listen(
        Connection connection,
        Class<?> pgConnectionType,
        Method getNotifications
    ) throws Exception {
        Object pgConnection = connection.unwrap(pgConnectionType);
        long nextKeepalive = System.nanoTime() + KEEPALIVE_INTERVAL_NANOS;
        while (running.get()) {
            Object notifications;
            try {
                notifications = getNotifications.invoke(pgConnection, NOTIFICATION_WAIT_MS);
            } catch (InvocationTargetException failure) {
                Throwable cause = failure.getCause();
                if (cause instanceof Exception exception) {
                    throw exception;
                }
                throw new IllegalStateException(
                    "PostgreSQL notification wait failed", cause);
            }
            if (notifications instanceof Object[] received) {
                for (Object notification : received) {
                    String runId = runIdOf(notification);
                    if (runId != null) {
                        notificationsReceived.incrementAndGet();
                        wakeup.signal(runId);
                    }
                }
            }
            if (System.nanoTime() >= nextKeepalive) {
                validate(connection);
                nextKeepalive = System.nanoTime() + KEEPALIVE_INTERVAL_NANOS;
            }
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
        }
    }

    /** Reads only the notification payload (run id); reflection keeps the module free of a PG compile dependency. */
    private static String runIdOf(Object notification) {
        if (notification == null) {
            return null;
        }
        try {
            Method getParameter = notification.getClass().getMethod("getParameter");
            Object value = getParameter.invoke(notification);
            if (value instanceof String runId && !runId.isBlank()) {
                return runId;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // A malformed notification is ignored: polling still delivers events.
        }
        return null;
    }

    private static void validate(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet ignored = statement.executeQuery("SELECT 1")) {
            ignored.next();
        }
    }

    private boolean awaitBackoff(long backoffMs) {
        try {
            Thread.sleep(backoffMs);
            return running.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void closeActiveConnection() {
        Connection connection = activeConnection.getAndSet(null);
        if (connection != null) {
            unlistenQuietly(connection);
            closeQuietly(connection);
        }
    }

    /**
     * Closes a connection that the loop still owns. If {@code stop()} already
     * claimed it, that caller owns UNLISTEN/close and this is a no-op.
     */
    private void releaseConnection(Connection connection) {
        if (activeConnection.compareAndSet(connection, null)) {
            unlistenQuietly(connection);
            closeQuietly(connection);
        }
    }

    private static void unlistenQuietly(Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("UNLISTEN " + CHANNEL);
        } catch (SQLException | RuntimeException ignored) {
            // Best effort: the server may already have dropped the connection.
        }
    }

    /**
     * Production listener connections bypass a Hikari business pool and use a
     * plain driver connection built from the pool's configuration. Other
     * datasources are borrowed only for this dedicated connection's lifetime
     * and are returned on close.
     */
    static ConnectionFactory connectionFactory(DataSource dataSource) {
        Objects.requireNonNull(dataSource, "dataSource");
        if (dataSource instanceof HikariDataSource hikari
            && hikari.getJdbcUrl() != null && !hikari.getJdbcUrl().isBlank()) {
            return () -> openDirect(hikari);
        }
        return dataSource::getConnection;
    }

    private static Connection openDirect(HikariDataSource hikari) throws SQLException {
        Properties properties = new Properties();
        Properties configured = hikari.getDataSourceProperties();
        if (configured != null) {
            properties.putAll(configured);
        }
        if (hikari.getUsername() != null) {
            properties.setProperty("user", hikari.getUsername());
        }
        if (hikari.getPassword() != null) {
            properties.setProperty("password", hikari.getPassword());
        }
        return DriverManager.getConnection(hikari.getJdbcUrl(), properties);
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException | RuntimeException ignored) {
            // Closing during shutdown or after a server-side drop may fail; nothing to recover.
        }
    }
}
