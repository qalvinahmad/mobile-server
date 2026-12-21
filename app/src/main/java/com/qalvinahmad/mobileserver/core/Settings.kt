package com.qalvinahmad.mobileserver.core

import android.content.Context

/**
 * Small persisted settings that are not secrets. Tokens and passwords live in
 * EncryptedSharedPreferences instead.
 */
class Settings(ctx: Context) {

    private val prefs = ctx.getSharedPreferences("avps_settings", Context.MODE_PRIVATE)

    var webServer: String
        get() = prefs.getString("web_server", "nginx") ?: "nginx"
        set(value) = prefs.edit().putString("web_server", value).apply()

    var sshEnabled: Boolean
        get() = prefs.getBoolean("ssh_enabled", false)
        set(value) = prefs.edit().putBoolean("ssh_enabled", value).apply()

    var sshPort: Int
        get() = prefs.getInt("ssh_port", 2222)
        set(value) = prefs.edit().putInt("ssh_port", value).apply()

    var sshPasswordAuth: Boolean
        get() = prefs.getBoolean("ssh_password_auth", false)
        set(value) = prefs.edit().putBoolean("ssh_password_auth", value).apply()

    var jevEnabled: Boolean
        get() = prefs.getBoolean("jev_enabled", false)
        set(value) = prefs.edit().putBoolean("jev_enabled", value).apply()

    var backendEnabled: Boolean
        get() = prefs.getBoolean("backend_enabled", true)
        set(value) = prefs.edit().putBoolean("backend_enabled", value).apply()

    var mariadbEnabled: Boolean
        get() = prefs.getBoolean("mariadb_enabled", false)
        set(value) = prefs.edit().putBoolean("mariadb_enabled", value).apply()

    var postgresEnabled: Boolean
        get() = prefs.getBoolean("postgres_enabled", false)
        set(value) = prefs.edit().putBoolean("postgres_enabled", value).apply()

    var tunnelProtocol: String
        get() = prefs.getString("tunnel_protocol", "auto") ?: "auto"
        set(value) = prefs.edit().putString("tunnel_protocol", value).apply()

    var tunnelMode: String
        get() = prefs.getString("tunnel_mode", "token") ?: "token"
        set(value) = prefs.edit().putString("tunnel_mode", value).apply()

    var alertsEnabled: Boolean
        get() = prefs.getBoolean("alerts_enabled", true)
        set(value) = prefs.edit().putBoolean("alerts_enabled", value).apply()

    var alertInfo: Boolean
        get() = prefs.getBoolean("alert_info", true)
        set(value) = prefs.edit().putBoolean("alert_info", value).apply()

    var alertWarning: Boolean
        get() = prefs.getBoolean("alert_warning", true)
        set(value) = prefs.edit().putBoolean("alert_warning", value).apply()

    var alertCritical: Boolean
        get() = prefs.getBoolean("alert_critical", true)
        set(value) = prefs.edit().putBoolean("alert_critical", value).apply()

    /** Bring the server back after a reboot or after Android killed the app. */
    var autoStart: Boolean
        get() = prefs.getBoolean("auto_start", false)
        set(value) = prefs.edit().putBoolean("auto_start", value).apply()

    /** Wall clock time of the last server start. */
    var serverStartedAt: Long
        get() = prefs.getLong("server_started_at", 0)
        set(value) = prefs.edit().putLong("server_started_at", value).apply()

    /** Still true on the next launch when Android killed the app while the server was up. */
    var serverRunning: Boolean
        get() = prefs.getBoolean("server_running", false)
        set(value) = prefs.edit().putBoolean("server_running", value).commit().let { }

    var autoUpdateCheck: Boolean
        get() = prefs.getBoolean("auto_update_check", true)
        set(value) = prefs.edit().putBoolean("auto_update_check", value).apply()

    var updateCheckedAt: Long
        get() = prefs.getLong("update_checked_at", 0)
        set(value) = prefs.edit().putLong("update_checked_at", value).apply()

    /** The newest version already announced, so each one is announced once. */
    var updateAnnounced: String
        get() = prefs.getString("update_announced", "") ?: ""
        set(value) = prefs.edit().putString("update_announced", value).apply()

    var trafficLimits: TrafficLimits
        get() = TrafficLimits(
            second = prefs.getLong("traffic_limit_second", 0),
            minute = prefs.getLong("traffic_limit_minute", 0),
            hour = prefs.getLong("traffic_limit_hour", 0),
        )
        set(value) = prefs.edit()
            .putLong("traffic_limit_second", value.second)
            .putLong("traffic_limit_minute", value.minute)
            .putLong("traffic_limit_hour", value.hour)
            .apply()
}
