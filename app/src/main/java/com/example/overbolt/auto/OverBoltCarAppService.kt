package com.example.overbolt.auto

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.validation.HostValidator
import com.example.overbolt.obd.BoltLiveTelemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * =========================================================================================
 * OVERBOLT OS - ANDROID AUTO SHARED LIVE TELEMETRY BUS & CAR APP SERVICE
 * =========================================================================================
 *
 * [L3 Basic] Bridges live car telemetry from the phone into the Android Auto dashboard app.
 * [L2 Intermediate] Exposes `OverBoltCarAppService` (`CarAppService`) and `OverBoltCarSharedBus`
 * so the Bolt EV head unit discovers and renders distraction-safe screens.
 * [L1 Advanced] Switches `HostValidator` between `ALLOW_ALL_HOSTS_VALIDATOR` on debuggable builds
 * (for AAWireless TWO+ / DHU) and `hosts_allowlist_sample` in signed release builds.
 */
object OverBoltCarSharedBus {
    private val _latestTelemetry = MutableStateFlow(BoltLiveTelemetry())
    val latestTelemetry: StateFlow<BoltLiveTelemetry> = _latestTelemetry.asStateFlow()

    fun publishTelemetry(snapshot: BoltLiveTelemetry) {
        _latestTelemetry.value = snapshot
    }
}

/**
 * Main entry point discovered by Android Auto on the OnePlus 13 + AAWireless TWO+ + 2021 Bolt EV.
 */
class OverBoltCarAppService : CarAppService() {

    /**
     * Validates which Android Auto host apps are allowed to bind to OverBolt OS.
     * - Debug builds allow all hosts (essential for AAWireless Developer Mode, DHU, and testing).
     * - Release builds trust Google's official Android Auto & Automotive host allowlist.
     */
    @SuppressLint("PrivateResource")
    override fun createHostValidator(): HostValidator {
        return if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }
    }

    override fun onCreateSession(sessionInfo: SessionInfo): Session {
        return OverBoltCarSession()
    }
}

/**
 * Represents one active connection session to the Chevrolet Bolt EV's 10.2" dash display.
 */
class OverBoltCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        return OverBoltAutoCockpitScreen(carContext)
    }
}
