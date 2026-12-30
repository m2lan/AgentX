package com.agentx.platform.server.stream;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Non-PostgreSQL safety: the listener must detect the dialect from live
 * metadata and never issue LISTEN (or any other statement) against H2/SQLite.
 */
class PgRunEventListenerTest {

    @Test
    void nonPostgresDatabaseNeverAttemptsListenAndStaysPollingOnly() {
        List<String> statements = new CopyOnWriteArrayList<>();
        AtomicBoolean closed = new AtomicBoolean(false);
        DataSource dataSource = dataSource("H2", statements, closed);

        RunEventWakeup wakeup = new RunEventWakeup();
        PgRunEventListener listener = new PgRunEventListener(dataSource, wakeup, true);
        listener.start();
        try {
            assertTrue(listener.isEnabled());
            assertFalse(listener.isListening());
            assertFalse(listener.isRunning());
            assertEquals(0L, listener.notificationsReceived());
            assertEquals(0L, listener.reconnectAttempts());
            assertTrue(statements.isEmpty(),
                "non-PostgreSQL datasources must not see LISTEN: " + statements);
            assertTrue(closed.get(), "the detection connection must be closed");
            assertNullListenerThread();
        } finally {
            listener.stop();
        }
    }

    @Test
    void disabledListenerDoesNotTouchTheDatasource() {
        DataSource exploding = (DataSource) Proxy.newProxyInstance(
            DataSource.class.getClassLoader(),
            new Class<?>[]{DataSource.class},
            (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return objectMethod(proxy, method, args);
                }
                throw new AssertionError(
                    "disabled pg-notify listener must not call " + method.getName());
            });
        PgRunEventListener listener =
            new PgRunEventListener(exploding, new RunEventWakeup(), false);
        listener.start();
        assertFalse(listener.isEnabled());
        assertFalse(listener.isListening());
        assertFalse(listener.isRunning());
        listener.stop();
    }

    @Test
    void listenerUsesADedicatedConnectionAndUnlistensOnStop() throws Exception {
        AtomicInteger activeBorrows = new AtomicInteger();
        AtomicInteger borrows = new AtomicInteger();
        DataSource dataSource = countingPostgresDataSource(activeBorrows, borrows);
        FakePgConnection fake = new FakePgConnection();
        RunEventWakeup wakeup = new RunEventWakeup();
        PgRunEventListener listener =
            new PgRunEventListener(dataSource, wakeup, true, () -> fake.connection);
        listener.start();
        try {
            await(listener::isListening, 5_000L, "fake PG listener did not start");
            assertEquals(0, activeBorrows.get(),
                "the business pool must not keep a connection borrowed for LISTEN");
            assertEquals(1, borrows.get(),
                "the pool is touched only once for dialect detection");
            assertTrue(fake.statements.contains("LISTEN " + PgRunEventListener.CHANNEL),
                "the dedicated connection must issue LISTEN: " + fake.statements);

            try (RunEventWakeup.Watch watch = wakeup.watch("run-wakeup")) {
                long version = watch.version();
                fake.notifyRun("run-wakeup");
                assertTrue(watch.awaitChange(version, 3_000L),
                    "a notification on the dedicated connection must signal wakeup");
            }
            await(() -> listener.notificationsReceived() == 1L, 3_000L,
                "notification counter did not advance");

            listener.stop();
            assertFalse(listener.isListening());
            assertFalse(listener.isRunning());
            assertTrue(fake.closed.get(), "normal stop must close the dedicated connection");
            assertTrue(fake.statements.contains("UNLISTEN " + PgRunEventListener.CHANNEL),
                "normal stop must execute UNLISTEN before closing: " + fake.statements);
            assertEquals(0, activeBorrows.get());
        } finally {
            listener.stop();
        }
    }

    @Test
    void droppedConnectionReconnectsAndReissuesListen() throws Exception {
        AtomicInteger activeBorrows = new AtomicInteger();
        AtomicInteger borrows = new AtomicInteger();
        DataSource dataSource = countingPostgresDataSource(activeBorrows, borrows);
        FakePgConnection dropped = new FakePgConnection();
        dropped.failOnWait.set(true);
        FakePgConnection reconnected = new FakePgConnection();
        AtomicInteger opened = new AtomicInteger();
        RunEventWakeup wakeup = new RunEventWakeup();
        PgRunEventListener listener = new PgRunEventListener(
            dataSource, wakeup, true,
            () -> opened.getAndIncrement() == 0 ? dropped.connection : reconnected.connection);
        listener.start();
        try {
            await(() -> listener.reconnectAttempts() >= 1L, 5_000L,
                "listener did not observe the dropped connection");
            await(listener::isListening, 5_000L, "listener did not reconnect and re-LISTEN");
            assertEquals(2, opened.get(), "exactly one reconnect attempt should be needed");
            assertTrue(dropped.closed.get(), "the dropped connection must be closed");
            assertTrue(reconnected.statements.contains("LISTEN " + PgRunEventListener.CHANNEL),
                "reconnect must re-issue LISTEN: " + reconnected.statements);
            assertEquals(0, activeBorrows.get());

            try (RunEventWakeup.Watch watch = wakeup.watch("run-after-reconnect")) {
                long version = watch.version();
                reconnected.notifyRun("run-after-reconnect");
                assertTrue(watch.awaitChange(version, 3_000L),
                    "the reconnected connection must still wake SSE");
            }

            listener.stop();
            assertTrue(reconnected.closed.get());
            assertTrue(reconnected.statements.contains("UNLISTEN " + PgRunEventListener.CHANNEL),
                "stop after reconnect must UNLISTEN the active connection: "
                    + reconnected.statements);
        } finally {
            listener.stop();
        }
    }

    @Test
    void reconnectBackoffIsBounded() throws Exception {
        AtomicInteger activeBorrows = new AtomicInteger();
        AtomicInteger borrows = new AtomicInteger();
        DataSource dataSource = countingPostgresDataSource(activeBorrows, borrows);
        AtomicInteger attempts = new AtomicInteger();
        RunEventWakeup wakeup = new RunEventWakeup();
        PgRunEventListener listener = new PgRunEventListener(dataSource, wakeup, true, () -> {
            attempts.incrementAndGet();
            throw new SQLException("synthetic connection failure");
        });
        listener.start();
        try {
            await(() -> listener.reconnectAttempts() >= 1L, 5_000L,
                "listener did not count the failed connection attempt");
            Thread.sleep(900L);
            long reconnects = listener.reconnectAttempts();
            assertTrue(reconnects >= 1L && reconnects <= 6L,
                "reconnect attempts must be bounded by exponential backoff, were " + reconnects);
            assertFalse(listener.isListening());
            assertEquals(0, activeBorrows.get());
        } finally {
            listener.stop();
        }
    }

    @Test
    void hikariDataSourceUsesDirectDriverConnectionInsteadOfBorrowingThePool()
        throws Exception {
        Properties captured = new Properties();
        AtomicInteger connects = new AtomicInteger();
        FakePgConnection fake = new FakePgConnection();
        Driver driver = new FakePostgresDriver(captured, connects, fake.connection);
        DriverManager.registerDriver(driver);
        HikariDataSource hikari = new HikariDataSource();
        try {
            String url = "jdbc:agentx-hikari-test:verify";
            String user = "verify-user";
            String secret = "verify-" + "synthetic-" + "value";
            hikari.setJdbcUrl(url);
            hikari.setUsername(user);
            hikari.setPassword(secret);
            hikari.addDataSourceProperty("ApplicationName", "agentx-verify");

            PgRunEventListener.ConnectionFactory factory =
                PgRunEventListener.connectionFactory(hikari);
            try (Connection connection = factory.open()) {
                assertNotNull(connection);
            }
            assertEquals(1, connects.get());
            assertEquals(user, captured.getProperty("user"));
            assertEquals(secret, captured.getProperty("password"));
            assertEquals("agentx-verify", captured.getProperty("ApplicationName"));
            assertEquals(null, hikari.getHikariPoolMXBean(),
                "the Hikari business pool must never be started by the listener");
        } finally {
            hikari.close();
            DriverManager.deregisterDriver(driver);
        }
    }

    private static void assertNullListenerThread() {
        assertFalse(Thread.getAllStackTraces().keySet().stream()
                .anyMatch(thread -> thread.getName().equals("agentx-pg-notify-listener")),
            "no listener thread is started for a non-PostgreSQL database");
    }

    private static DataSource dataSource(
        String productName,
        List<String> statements,
        AtomicBoolean closed
    ) {
        Connection connection = connection(productName, statements, closed);
        return (DataSource) Proxy.newProxyInstance(
            DataSource.class.getClassLoader(),
            new Class<?>[]{DataSource.class},
            (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return objectMethod(proxy, method, args);
                }
                if (method.getName().equals("getConnection")) {
                    return connection;
                }
                throw new AssertionError("unexpected DataSource call " + method.getName());
            });
    }

    private static Connection connection(
        String productName,
        List<String> statements,
        AtomicBoolean closed
    ) {
        DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(
            DatabaseMetaData.class.getClassLoader(),
            new Class<?>[]{DatabaseMetaData.class},
            (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return objectMethod(proxy, method, args);
                }
                if (method.getName().equals("getDatabaseProductName")) {
                    return productName;
                }
                return defaultValue(method.getReturnType());
            });
        Supplier<Object> statement = () -> Proxy.newProxyInstance(
            java.sql.Statement.class.getClassLoader(),
            new Class<?>[]{java.sql.Statement.class},
            (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return objectMethod(proxy, method, args);
                }
                if (method.getName().equals("execute") || method.getName().equals("executeQuery")
                    || method.getName().equals("executeUpdate")) {
                    statements.add(String.valueOf(args == null ? "" : args[0]));
                    throw new AssertionError("unexpected SQL on non-PostgreSQL: " + statements);
                }
                return defaultValue(method.getReturnType());
            });
        return (Connection) Proxy.newProxyInstance(
            Connection.class.getClassLoader(),
            new Class<?>[]{Connection.class},
            (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return objectMethod(proxy, method, args);
                }
                switch (method.getName()) {
                    case "getMetaData":
                        return metadata;
                    case "close":
                        closed.set(true);
                        return null;
                    case "isClosed":
                        return closed.get();
                    case "createStatement":
                        return statement.get();
                    default:
                        throw new AssertionError(
                            "unexpected Connection call " + method.getName());
                }
            });
    }

    private static Object objectMethod(Object proxy, Method method, Object[] args) {
        return switch (method.getName()) {
            case "toString" -> proxy.getClass().getName() + "@proxy";
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == (args == null ? null : args[0]);
            default -> null;
        };
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return '\0';
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0f;
        }
        return 0d;
    }

    private static void await(
        BooleanSupplier condition,
        long timeoutMs,
        String message
    ) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(20L);
        }
        throw new AssertionError(message);
    }

    private static DataSource countingPostgresDataSource(
        AtomicInteger activeBorrows,
        AtomicInteger borrows
    ) {
        return (DataSource) Proxy.newProxyInstance(
            DataSource.class.getClassLoader(),
            new Class<?>[]{DataSource.class},
            (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return objectMethod(proxy, method, args);
                }
                if (!method.getName().equals("getConnection")) {
                    throw new AssertionError("unexpected DataSource call " + method.getName());
                }
                borrows.incrementAndGet();
                activeBorrows.incrementAndGet();
                DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(
                    DatabaseMetaData.class.getClassLoader(),
                    new Class<?>[]{DatabaseMetaData.class},
                    (metaProxy, metaMethod, metaArgs) -> {
                        if (metaMethod.getDeclaringClass() == Object.class) {
                            return objectMethod(metaProxy, metaMethod, metaArgs);
                        }
                        if (metaMethod.getName().equals("getDatabaseProductName")) {
                            return "PostgreSQL";
                        }
                        return defaultValue(metaMethod.getReturnType());
                    });
                AtomicBoolean closed = new AtomicBoolean(false);
                return Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (connectionProxy, connectionMethod, connectionArgs) -> {
                        if (connectionMethod.getDeclaringClass() == Object.class) {
                            return objectMethod(connectionProxy, connectionMethod, connectionArgs);
                        }
                        switch (connectionMethod.getName()) {
                            case "getMetaData":
                                return metadata;
                            case "close":
                                if (closed.compareAndSet(false, true)) {
                                    activeBorrows.decrementAndGet();
                                }
                                return null;
                            case "isClosed":
                                return closed.get();
                            default:
                                return defaultValue(connectionMethod.getReturnType());
                        }
                    });
            });
    }

    /** Minimal fake PostgreSQL connection driven by a notification queue. */
    private static final class FakePgConnection {

        private final LinkedBlockingQueue<PGNotification[]> notifications =
            new LinkedBlockingQueue<>();
        private final List<String> statements = new CopyOnWriteArrayList<>();
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicBoolean failOnWait = new AtomicBoolean(false);
        private final PGConnection pgConnection;
        private final Connection connection;

        private FakePgConnection() {
            this.pgConnection = (PGConnection) Proxy.newProxyInstance(
                PGConnection.class.getClassLoader(),
                new Class<?>[]{PGConnection.class},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return objectMethod(proxy, method, args);
                    }
                    if (method.getName().equals("getNotifications")) {
                        if (failOnWait.get()) {
                            throw new SQLException("synthetic connection drop");
                        }
                        int timeout = args != null && args.length == 1
                            && args[0] instanceof Integer value ? value : 0;
                        try {
                            PGNotification[] received = timeout > 0
                                ? notifications.poll(timeout, TimeUnit.MILLISECONDS)
                                : notifications.poll();
                            return received == null ? new PGNotification[0] : received;
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new SQLException("interrupted", interrupted);
                        }
                    }
                    return defaultValue(method.getReturnType());
                });
            this.connection = (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return objectMethod(proxy, method, args);
                    }
                    switch (method.getName()) {
                        case "setAutoCommit":
                            return null;
                        case "createStatement":
                            return statement();
                        case "unwrap":
                            Class<?> type = (Class<?>) args[0];
                            if (type.isInstance(pgConnection)) {
                                return pgConnection;
                            }
                            throw new SQLException("not a wrapper for " + type.getName());
                        case "isWrapperFor":
                            return ((Class<?>) args[0]).isInstance(pgConnection);
                        case "close":
                            closed.set(true);
                            return null;
                        case "isClosed":
                            return closed.get();
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
        }

        private Object statement() {
            return Proxy.newProxyInstance(
                Statement.class.getClassLoader(),
                new Class<?>[]{Statement.class},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return objectMethod(proxy, method, args);
                    }
                    switch (method.getName()) {
                        case "execute": {
                            String sql = args == null || args.length == 0
                                ? "" : String.valueOf(args[0]);
                            statements.add(sql);
                            return false;
                        }
                        case "executeQuery": {
                            String sql = args == null || args.length == 0
                                ? "" : String.valueOf(args[0]);
                            statements.add(sql);
                            return resultSet();
                        }
                        case "executeUpdate": {
                            String sql = args == null || args.length == 0
                                ? "" : String.valueOf(args[0]);
                            statements.add(sql);
                            return 0;
                        }
                        case "close":
                            return null;
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
        }

        private static Object resultSet() {
            return Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return objectMethod(proxy, method, args);
                    }
                    if (method.getName().equals("next")) {
                        return true;
                    }
                    if (method.getName().equals("close")) {
                        return null;
                    }
                    return defaultValue(method.getReturnType());
                });
        }

        private void notifyRun(String runId) {
            notifications.add(new PGNotification[]{new TestNotification(runId)});
        }
    }

    /** Public implementation so reflective {@code getParameter()} lookup succeeds. */
    public static final class TestNotification implements PGNotification {

        private final String parameter;

        public TestNotification(String parameter) {
            this.parameter = parameter;
        }

        @Override
        public String getName() {
            return PgRunEventListener.CHANNEL;
        }

        @Override
        public int getPID() {
            return 1;
        }

        @Override
        public String getParameter() {
            return parameter;
        }
    }

    private static final class FakePostgresDriver implements Driver {

        private final Properties captured;
        private final AtomicInteger connects;
        private final Connection connection;

        private FakePostgresDriver(
            Properties captured,
            AtomicInteger connects,
            Connection connection
        ) {
            this.captured = captured;
            this.connects = connects;
            this.connection = connection;
        }

        @Override
        public Connection connect(String url, Properties info) {
            if (!acceptsURL(url)) {
                return null;
            }
            connects.incrementAndGet();
            captured.putAll(info);
            return connection;
        }

        @Override
        public boolean acceptsURL(String url) {
            return url != null && url.startsWith("jdbc:agentx-hikari-test:");
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
            return new DriverPropertyInfo[0];
        }

        @Override
        public int getMajorVersion() {
            return 1;
        }

        @Override
        public int getMinorVersion() {
            return 0;
        }

        @Override
        public boolean jdbcCompliant() {
            return false;
        }

        @Override
        public java.util.logging.Logger getParentLogger()
            throws SQLFeatureNotSupportedException {
            throw new SQLFeatureNotSupportedException();
        }
    }
}
