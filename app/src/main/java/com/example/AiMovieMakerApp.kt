package com.example

import android.app.Application
import android.content.Intent
import android.os.Process
import android.util.Log
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

class AiMovieMakerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val trace = "Thread: ${thread.name}\n\n$sw"
                Log.e("CrashGuard", trace)
                val intent = Intent(this, CrashReportActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TASK or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
                    putExtra(CrashReportActivity.EXTRA_TRACE, trace.take(12_000))
                }
                startActivity(intent)
                Thread.sleep(300L)
                Process.killProcess(Process.myPid())
                exitProcess(10)
            } catch (secondary: Throwable) {
                Log.e("CrashGuard", "Failed to show CrashReportActivity", secondary)
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }
}
