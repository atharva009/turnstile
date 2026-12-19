package io.github.atharva009.turnstile.lifecycle;

import java.nio.file.Path;

/**
 * Resolves repository paths from the project base directory, so tests work both
 * locally and in the audit container (/work). Surefire sets the {@code basedir}
 * system property; the working directory is the fallback.
 */
final class ProjectPaths {

    private ProjectPaths() {
    }

    static Path baseDir() {
        String basedir = System.getProperty("basedir");
        return Path.of(basedir != null ? basedir : System.getProperty("user.dir")).toAbsolutePath();
    }

    static Path resolve(String relative) {
        return baseDir().resolve(relative);
    }
}
