package com.noman.device_monitor

object AppConfig {
    const val DISCOVERY_HOST = "127.0.0.1"
    const val DISCOVERY_PORT = 7000
    const val DISCOVERY_POLL_MS = 2000L
    const val TICK_INTERVAL_MS = 200L
    val DB_PATH: String = "${System.getProperty("user.home")}/.device-monitor/device-monitor.db"
}
