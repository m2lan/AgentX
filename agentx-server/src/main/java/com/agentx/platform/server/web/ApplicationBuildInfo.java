package com.agentx.platform.server.web;

/**
 * Resolves the application build version from the packaging manifest without
 * exposing environment or host details.
 */
final class ApplicationBuildInfo {

    private ApplicationBuildInfo() {
    }

    static String version() {
        Package applicationPackage = ApplicationBuildInfo.class.getPackage();
        String version = applicationPackage == null
            ? null
            : applicationPackage.getImplementationVersion();
        return version == null || version.isBlank() ? "unknown" : version;
    }
}
