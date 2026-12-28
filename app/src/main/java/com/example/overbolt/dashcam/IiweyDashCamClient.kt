package com.example.overbolt.dashcam

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * =========================================================================================
 * OVERBOLT OS - IIWEY N5 4-CHANNEL DASH CAM 5GHz WI-FI HTTP CLIENT
 * =========================================================================================
 *
 * [L3 Basic] Connects to your 4-channel IIWEY N5 dash cam over local Wi-Fi to list recordings,
 * trigger live Sentry snapshots, and download MP4 clips offline.
 * [L2 Intermediate] Uses bounded-timeout `OkHttpClient` HTTP calls (`cmd=3015` / `cmd=1001`)
 * against the Novatek/Allwinner local camera endpoint (`192.168.1.254`).
 * [L1 Advanced] Maps camera filename channel tags (`FRONT_2K`, `REAR_1080P`, `LEFT_CABIN`,
 * `RIGHT_CABIN`) on `Dispatchers.IO` with clean failure recovery when AAWireless occupies Wi-Fi.
 */
class IiweyDashCamClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    data class DashCamRemoteFile(
        val fileName: String,
        val channelTag: String, // FRONT_2K, REAR_1080P, LEFT_CABIN, RIGHT_CABIN
        val downloadUrl: String
    )

    data class DashCamConnectionStatus(
        val reachable: Boolean,
        val message: String,
        val discoveredFiles: List<DashCamRemoteFile> = emptyList()
    )

    suspend fun probeAndListClips(baseUrl: String = "http://192.168.1.254"): DashCamConnectionStatus =
        withContext(Dispatchers.IO) {
            val cleanBase = baseUrl.trimEnd('/')
            runCatching {
                val req = Request.Builder()
                    .url("$cleanBase/?custom=1&cmd=3015")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@use DashCamConnectionStatus(
                            false,
                            "IIWEY N5 responded HTTP ${resp.code}. Ensure phone is on IIWEY 5GHz Wi-Fi (after parking)."
                        )
                    }
                    val xml = resp.body?.string().orEmpty()
                    val fileNames = Regex("<Name>([^<]+\\.MP4)</Name>", RegexOption.IGNORE_CASE)
                        .findAll(xml)
                        .map { it.groupValues[1] }
                        .toList()

                    val mapped = fileNames.map { name ->
                        val channel = when {
                            name.contains("_R", true) || name.contains("REAR", true) -> "REAR_1080P"
                            name.contains("_L", true) || name.contains("LEFT", true) -> "LEFT_CABIN"
                            name.contains("_I", true) || name.contains("RIGHT", true) -> "RIGHT_CABIN"
                            else -> "FRONT_2K"
                        }
                        DashCamRemoteFile(
                            fileName = name,
                            channelTag = channel,
                            downloadUrl = "$cleanBase/DCIM/Movie/$name"
                        )
                    }

                    DashCamConnectionStatus(
                        reachable = true,
                        message = "Connected to IIWEY N5 5GHz Wi-Fi - found ${mapped.size} MP4 clips.",
                        discoveredFiles = mapped
                    )
                }
            }.getOrElse {
                DashCamConnectionStatus(
                    reachable = false,
                    message = "IIWEY N5 offline at $cleanBase. Remember: AAWireless TWO+ occupies Wi-Fi while driving; sync clips after parking or via ESP32 Wi-Fi wake."
                )
            }
        }

    suspend fun requestLiveSnapshot(baseUrl: String = "http://192.168.1.254"): Result<String> =
        withContext(Dispatchers.IO) {
            val cleanBase = baseUrl.trimEnd('/')
            runCatching {
                val req = Request.Builder()
                    .url("$cleanBase/?custom=1&cmd=1001")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Snapshot HTTP ${resp.code}")
                    "IIWEY N5 Snapshot triggered at $cleanBase"
                }
            }
        }
}
