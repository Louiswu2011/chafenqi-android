package com.nltv.chafenqi.updater

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.PowerManager.WakeLock
import android.service.quicksettings.TileService
import android.util.Log
import androidx.annotation.Keep
import androidx.core.app.NotificationCompat
import com.nltv.chafenqi.ChafenqiApplication
import com.nltv.chafenqi.R
import com.nltv.chafenqi.tile.UpdaterTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import java.io.IOException
import java.util.concurrent.Executors

class ChafenqiProxy : VpnService() {
    companion object {
        private const val TAG = "ChafenqiProxy.Service"
        private const val ACTION_START = "start"
        private const val ACTION_STOP = "stop"
        private const val NOTIFICATION_ID = 101

        @Volatile
        private var serviceActive = false

        init {
            System.loadLibrary("tun2http")
        }

        fun start(context: Context) {
            val intent = Intent(context, ChafenqiProxy::class.java)
            intent.action = ACTION_START
            serviceActive = true
            try {
                context.startForegroundService(intent)
            } catch (ex: Throwable) {
                serviceActive = false
                throw ex
            }
        }

        fun stop(context: Context) {
            // Only talk to the service when it is running or starting, otherwise startService in background throws.
            if (!ProxyState.instance.running.value && !serviceActive) return
            val intent = Intent(context, ChafenqiProxy::class.java)
            intent.action = ACTION_STOP
            try {
                context.startService(intent)
            } catch (ex: IllegalStateException) {
                Log.w(TAG, "stop ignored because service cannot be started in background: $ex")
            }
        }
    }

    @Volatile
    private var wlInstance: WakeLock? = null

    private lateinit var workerDispatcher: ExecutorCoroutineDispatcher
    private lateinit var serviceScope: CoroutineScope
    private lateinit var controller: ProxyLifecycleController<ParcelFileDescriptor>

    @Suppress("unused")
    @Synchronized
    private fun getLock(context: Context): WakeLock? {
        if (wlInstance == null) {
            val pm = context.getSystemService(POWER_SERVICE) as PowerManager
            wlInstance = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                context.getString(R.string.app_name) + " wakelock"
            )
            wlInstance?.setReferenceCounted(true)
        }
        return wlInstance
    }

    private external fun jni_init()

    private external fun jni_start(
        tun: Int,
        fwd53: Boolean,
        rcode: Int,
        proxyIp: String?,
        proxyPort: Int
    ): Boolean

    private external fun jni_stop(tun: Int)

    private external fun jni_get_mtu(): Int

    private external fun jni_done()

    override fun onRevoke() {
        Log.i(TAG, "Revoke")
        // Do not call super.onRevoke() synchronously: it immediately calls stopSelf(), which would
        // block the main thread in onDestroy() before native teardown finishes in the background.
        controller.onRevoke()
    }

    @Throws(SecurityException::class)
    private fun startVPN(builder: Builder?): ParcelFileDescriptor? {
        return try {
            builder!!.establish()
        } catch (ex: SecurityException) {
            throw ex
        } catch (ex: Throwable) {
            Log.e(
                TAG, """
     $ex
     ${Log.getStackTraceString(ex)}
     """.trimIndent()
            )
            null
        }
    }

    private fun getBuilder(): Builder {
        // Build VPN service
        val builder = Builder()
        builder.setSession(getString(R.string.app_name))

        // VPN address
        builder.addAddress("10.1.10.1", 32)
        builder.addAddress("fd00:1:fd00:1:fd00:1:fd00:1", 128)
        builder.addRoute("0.0.0.0", 0)
        builder.addRoute("0:0:0:0:0:0:0:0", 0)
        val dnsList: MutableList<String> =
            Util.getDefaultDNS(ChafenqiApplication.applicationContext()).toMutableList()
        for (dns in dnsList) {
            Log.i(TAG, "default DNS:$dns")
            builder.addDnsServer(dns)
        }

        // MTU
        val mtu = jni_get_mtu()
        Log.i(TAG, "MTU=$mtu")
        builder.setMtu(mtu)

        return builder
    }

    private fun startNative(vpn: ParcelFileDescriptor): Boolean {
        val proxyHost = "43.139.107.206"
        val proxyPort = 8999
        return jni_start(vpn.fd, false, 3, proxyHost, proxyPort)
    }

    private fun stopNative(vpn: ParcelFileDescriptor) {
        try {
            jni_stop(vpn.fd)
        } catch (ex: Throwable) {
            // File descriptor might be closed
            Log.e(TAG, "jni_stop failed: $ex\n${Log.getStackTraceString(ex)}")
            jni_stop(-1)
        }
    }

    private fun stopVPN(pfd: ParcelFileDescriptor) {
        Log.i(TAG, "Stopping")
        try {
            pfd.close()
        } catch (ex: IOException) {
            Log.e(
                TAG, """
     $ex
     ${Log.getStackTraceString(ex)}
     """.trimIndent()
            )
        }
    }

    @Keep
    @Suppress("unused")
    private fun nativeStarted() {
        Log.i(TAG, "Native started")
        controller.onNativeStarted()
    }

    // Called from native code, possibly on a native thread: never call jni_stop from here.
    @Keep
    @Suppress("unused")
    private fun nativeExit(reason: String?) {
        Log.w(TAG, "Native exit reason=$reason")
        controller.onNativeExit(reason)
    }

    // Called from native code
    @Suppress("unused")
    private fun nativeError(error: Int, message: String) {
        Log.w(TAG, "Native error $error: $message")
    }

    @Suppress("unused")
    private fun isSupported(protocol: Int): Boolean {
        return protocol == 1 || protocol == 59 || protocol == 6 || protocol == 17 /* UDP */
    }

    override fun onCreate() {
        serviceActive = true
        // Native init
        jni_init()
        super.onCreate()
        ProxyState.instance.onChange = { _ ->
            try {
                TileService.requestListeningState(
                    applicationContext,
                    ComponentName(applicationContext, UpdaterTileService::class.java)
                )
            } catch (ex: Throwable) {
                Log.w(TAG, "requestListeningState failed: $ex")
            }
        }
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ChafenqiProxy-Lifecycle").apply { isDaemon = true }
        }
        workerDispatcher = executor.asCoroutineDispatcher()
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        controller = ProxyLifecycleController(
            proxyState = ProxyState.instance,
            scope = serviceScope,
            workerDispatcher = workerDispatcher,
            mainDispatcher = Dispatchers.Main.immediate,
            hasVpnPermission = { VpnService.prepare(this) == null },
            establishVpn = {
                try {
                    startVPN(getBuilder())
                } catch (ex: SecurityException) {
                    Log.w(TAG, "establish denied: $ex")
                    null
                }
            },
            startNative = { pfd -> startNative(pfd) },
            stopNative = { pfd -> stopNative(pfd) },
            closeVpn = { pfd -> stopVPN(pfd) },
            stopServiceUi = {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        )
    }

    private fun buildNotification(): Notification {
        val channelId = createNotificationChannel(this)
        return NotificationCompat.Builder(this, channelId)
            .setOngoing(true)
            .setSmallIcon(R.drawable.app_icon)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentTitle("查分器代理")
            .setContentText("代理正在运行中")
            .build()
    }

    private fun createNotificationChannel(
        context: Context,
    ): String {
        val chan = NotificationChannel(
            "chafenqi-proxy",
            "vpn-service", NotificationManager.IMPORTANCE_NONE
        )
        chan.lightColor = Color.BLUE
        chan.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        val service = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        service.createNotificationChannel(chan)
        return "chafenqi-proxy"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "Received $intent")
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_START -> {
                // Must be called promptly after startForegroundService.
                startForeground(NOTIFICATION_ID, buildNotification())
                controller.requestStart()
            }
            ACTION_STOP -> controller.requestStop()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Log.i(TAG, "Destroy")
        serviceActive = false
        try {
            controller.onDestroyBlocking()
        } catch (ex: Throwable) {
            Log.e(TAG, "cleanup failed: $ex\n${Log.getStackTraceString(ex)}")
        } finally {
            serviceScope.cancel()
            workerDispatcher.close()
            ProxyState.instance.onChange = {}
            jni_done()
            super.onDestroy()
        }
    }
}
