package com.agentx.platform.core.error;

public final class PlatformException extends RuntimeException {

    public enum Code {
        INVALID_REQUEST,
        UNAUTHENTICATED,
        FORBIDDEN,
        NOT_FOUND,
        CONFLICT,
        TOO_MANY_REQUESTS,
        INTERNAL
    }

    private final Code code;

    public PlatformException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public PlatformException(Code code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public Code code() {
        return code;
    }

    public static PlatformException invalid(String message) {
        return new PlatformException(Code.INVALID_REQUEST, message);
    }

    public static PlatformException unauthenticated(String message) {
        return new PlatformException(Code.UNAUTHENTICATED, message);
    }

    public static PlatformException notFound(String message) {
        return new PlatformException(Code.NOT_FOUND, message);
    }

    public static PlatformException tooManyRequests(String message) {
        return new PlatformException(Code.TOO_MANY_REQUESTS, message);
    }

    public static PlatformException internal(String message, Throwable cause) {
        return new PlatformException(Code.INTERNAL, message, cause);
    }
}
