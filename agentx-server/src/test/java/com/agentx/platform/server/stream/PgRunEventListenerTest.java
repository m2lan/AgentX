package com.agentx.platform.server.stream;

import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
}
