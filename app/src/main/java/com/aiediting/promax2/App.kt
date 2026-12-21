package com.aiediting.promax2

import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Process
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.io.File
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Application class.
 *  - Installs a global uncaught-exception handler that saves a full crash report and opens
 *    [CrashActivity] (in its own process) so the error is visible and copyable on screen.
 *  - Provides a Coil [ImageLoader] that can decode video frames (timeline / project thumbnails).
 */
class App : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        // The crash screen runs in its own ":crash" process; never install the handler there,
        // otherwise a crash inside CrashActivity could relaunch itself in a loop.
        if (!isCrashProcess()) {
            com.aiediting.promax2.data.creator.ServiceLocator.init(this)
            installCrashHandler()
        }
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val handling = AtomicBoolean(false)

        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (!handling.compareAndSet(false, true)) {
                previous?.uncaughtException(thread, error)
                return@setDefaultUncaughtExceptionHandler
            }
            try {
                File(filesDir, CRASH_FILE).writeText(buildReport(thread, error))
                startActivity(
                    Intent(this, CrashActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            } catch (t: Throwable) {
                Log.e("App", "Crash handler failed", t)
                previous?.uncaughtException(thread, error)
                return@setDefaultUncaughtExceptionHandler
            }
            Process.killProcess(Process.myPid())
            exitProcess(10)
        }
    }

    private fun buildReport(thread: Thread, error: Throwable): String {
        val rt = Runtime.getRuntime()
        val mb = 1024 * 1024
        val version = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrDefault("?")
        return buildString {
            appendLine("AI Editing Pro Max 2 crash report")
            appendLine("Time: ${Date()}")
            appendLine("App version: $version")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine("Memory: used ${(rt.totalMemory() - rt.freeMemory()) / mb} MB / max ${rt.maxMemory() / mb} MB")
            appendLine("Thread: ${thread.name}")
            appendLine()
            appendLine(Log.getStackTraceString(error))
        }
    }

    private fun isCrashProcess(): Boolean = runCatching {
        File("/proc/self/cmdline").readText().trim { it == '\u0000' || it == ' ' }.endsWith(":crash")
    }.getOrDefault(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components { add(VideoFrameDecoder.Factory()) }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("thumb_cache"))
                    .maxSizePercent(0.02)
                    .build()
            }
            // Video-frame decoders compete with ExoPlayer for hardware codecs: cap them.
            .decoderDispatcher(Dispatchers.Default.limitedParallelism(2))
            .crossfade(true)
            .build()

    companion object {
        const val CRASH_FILE = "last_crash.txt"
    }
}
