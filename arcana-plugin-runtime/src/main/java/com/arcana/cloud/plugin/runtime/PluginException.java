package com.arcana.cloud.plugin.runtime;

/**
 * A plugin operation that was refused or failed. The message is safe to show to an administrator.
 */
public class PluginException extends RuntimeException {

    /** Why the operation did not succeed. */
    public enum Reason {
        /** The plugin system is off or could not start. */
        UNAVAILABLE,
        /** No plugin has this key. */
        NOT_FOUND,
        /** A plugin with this key is already installed. */
        ALREADY_INSTALLED,
        /** The file is not trusted, not a plugin, or needs another platform or API version. */
        REJECTED,
        /** The plugin was accepted but did not install, start or stop. */
        FAILED
    }

    private final Reason reason;

    public PluginException(Reason reason, String message) {
        this(reason, message, null);
    }

    public PluginException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
