package com.slate.tv.benchmark

import android.os.SystemClock
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Instrumentation arguments: `iterations` (5), `journey` (name from [JOURNEYS]), `sync` (false),
 * `compilation` (partial | none | full), `minutes` (soak, 10).
 */
private val args get() = InstrumentationRegistry.getArguments()
private val iterations get() = args.getString("iterations")?.toInt() ?: 5
private val compilation: CompilationMode
    get() = when (args.getString("compilation")) {
        "none" -> CompilationMode.None()
        "full" -> CompilationMode.Full()
        // What a sideloaded install converges to: whatever profile the APK ships, no warm-up JIT profile
        else -> CompilationMode.Partial(BaselineProfileMode.UseIfAvailable, warmupIterations = 0)
    }

@Suppress("DEPRECATION")
private fun writeExtra(name: String, value: JSONObject) {
    val directory = InstrumentationRegistry.getInstrumentation().context.externalMediaDirs.first()
    File(directory, "extra_$name.json").writeText(value.toString())
}

@RunWith(AndroidJUnit4::class)
class SlateBenchmarks {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun journey() {
        val name = requireNotNull(args.getString("journey")) { "-e journey <name>" }
        val journey = requireNotNull(JOURNEYS[name]) { "unknown journey $name; one of ${JOURNEYS.keys}" }
        val sync = args.getString("sync").toBoolean()
        val latencies = mutableListOf<Long>()
        val stages = JSONArray()
        var launched = false
        rule.measureRepeated(
            packageName = TARGET,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = compilation,
            iterations = iterations,
            setupBlock = {
                if (!launched) {
                    startActivityAndWait()
                    Tv.waitForSyncIdle()
                    // A long wait lets the screensaver take the foreground; come back to the app
                    Tv.wake()
                    startActivityAndWait()
                    launched = true
                } else {
                    startActivityAndWait()
                }
                journey.prepare()
                if (sync) {
                    Tv.startSyncIfIdle()
                    stages.put(Tv.status().getString("stage"))
                }
            },
        ) {
            journey.run(latencies)
        }
        writeExtra(
            if (sync) "${name}_sync" else name,
            JSONObject().put("firstFrameMs", JSONArray(latencies)).put("syncStages", stages),
        )
    }

    /** Loops the journeys for `minutes`, sampling memory after each lap. */
    @Test
    fun soak() {
        val minutes = args.getString("minutes")?.toDouble() ?: 10.0
        val samples = JSONArray()
        Tv.device.executeShellCommand("am start -W -n $TARGET/com.slate.tv.MainActivity")
        Tv.waitForSyncIdle()
        Tv.wake()
        Tv.device.executeShellCommand("am start -W -n $TARGET/com.slate.tv.MainActivity")
        val started = SystemClock.uptimeMillis()
        fun sample(lap: Int, after: String) {
            samples.put(
                JSONObject()
                    .put("lap", lap)
                    .put("after", after)
                    .put("seconds", (SystemClock.uptimeMillis() - started) / 1000)
                    .put("meminfo", Tv.device.executeShellCommand("dumpsys meminfo $TARGET")),
            )
            writeExtra("soak", JSONObject().put("samples", samples))
        }
        sample(0, "launch")
        var lap = 0
        while (SystemClock.uptimeMillis() - started < minutes * 60_000) {
            lap++
            for ((name, journey) in JOURNEYS) {
                // A lost journey must not end the soak; its sample says it was cut short
                val ran = runCatching {
                    journey.prepare()
                    journey.run(mutableListOf())
                }
                sample(lap, if (ran.isSuccess) name else "$name (incomplete)")
                if (SystemClock.uptimeMillis() - started >= minutes * 60_000) break
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = TARGET, includeInStartupProfile = true, maxIterations = 3, stableIterations = 2) {
        pressHome()
        startActivityAndWait()
        Tv.waitForSyncIdle()
        Tv.wake()
        startActivityAndWait()
        // `-e journeys guide,screens` records only those, to add to a profile
        val only = InstrumentationRegistry.getArguments().getString("journeys")?.split(",")
        for ((name, journey) in JOURNEYS.filterKeys { only == null || it in only }) {
            // A journey that loses its way costs its own coverage, not the whole profile
            runCatching {
                journey.prepare()
                journey.run(mutableListOf())
            }.onFailure { android.util.Log.w("SlatePerf", "profile journey $name failed", it) }
        }
    }
}
