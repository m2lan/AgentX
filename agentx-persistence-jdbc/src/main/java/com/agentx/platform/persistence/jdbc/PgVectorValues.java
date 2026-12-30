package com.agentx.platform.persistence.jdbc;

/**
 * Safe serialization of vector values for bound pgvector casts. Values are
 * never concatenated into SQL text; the literal is always passed as a JDBC
 * parameter to {@code ?::vector}.
 */
final class PgVectorValues {

    private PgVectorValues() {
    }

    static String literal(float[] values, int expectedDimensions, String purpose) {
        if (values == null || values.length == 0 || values.length != expectedDimensions) {
            throw new IllegalStateException(
                purpose + " dimensions do not match the configured pgvector dimensions");
        }
        StringBuilder literal = new StringBuilder(values.length * 12 + 2);
        literal.append('[');
        for (int i = 0; i < values.length; i++) {
            if (!Float.isFinite(values[i])) {
                throw new IllegalStateException(purpose + " contains a non-finite value");
            }
            if (i > 0) {
                literal.append(',');
            }
            literal.append(values[i]);
        }
        literal.append(']');
        return literal.toString();
    }
}
