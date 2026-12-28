package com.example.overbolt.config

import com.example.BuildConfig

/**
 * [L3 Basic] Centralized identity and channel switch so every screen, exporter prefix, and link
 * derives its studio attribution and feature flags from a single compile-time source.
 * [L2 Intermediate] Backed by `BuildConfig.IS_UNBRANDED_MODE`, injected by `app/build.gradle.kts`
 * when `-PoverboltBrandingMode=UNBRANDED` is active (with `.preview` applicationId suffix).
 * [L1 Advanced] Guarantees deterministic compile-time teaser isolation without Gradle product
 * flavors, keeping branded and unbranded installs cleanly sandboxed side by side.
 */
enum class BrandingMode {
    BRANDED,
    UNBRANDED
}

object OverBoltBranding {
    const val ENABLE_DONATE_PAGE: Boolean = false

    val mode: BrandingMode = if (BuildConfig.IS_UNBRANDED_MODE) {
        BrandingMode.UNBRANDED
    } else {
        BrandingMode.BRANDED
    }

    val isUnbranded: Boolean = mode == BrandingMode.UNBRANDED

    val appDisplayName: String = if (isUnbranded) {
        "Dash Companion Preview"
    } else {
        "OverBolt OS™"
    }

    val studioName: String = if (isUnbranded) {
        "Independent Preview Build"
    } else {
        "Rogue TK Systems™"
    }

    val tagline: String = if (isUnbranded) {
        "Local Vehicle Telemetry & Trip Log"
    } else {
        "Bolt EV Telemetry, Sentry & Tax Arbitrage"
    }

    val supportEmail: String = if (isUnbranded) {
        ""
    } else {
        "support@roguetksystems.com"
    }

    val githubRepoSlug: String = if (isUnbranded) {
        ""
    } else {
        "RogueTKSystems/Overbolt-OS"
    }

    val exportFilePrefix: String = if (isUnbranded) {
        "preview_export_"
    } else {
        "OverBolt_"
    }

    val allowUpdateChecker: Boolean = !isUnbranded
    val allowOutboundBrandedLinks: Boolean = !isUnbranded
}
