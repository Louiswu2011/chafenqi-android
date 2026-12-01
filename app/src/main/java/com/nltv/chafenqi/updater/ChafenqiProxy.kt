package com.nltv.chafenqi.updater

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.service.quicksettings.TileService
import com.nltv.chafenqi.tile.UpdaterTileService
import android.os.PowerManager
import android.os.PowerManager.WakeLock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.nltv.chafenqi.ChafenqiApplication
import com.nltv.chafenqi.R
import java.io.IOException

class ChafenqiProxy : VpnService() {
    companion object {
        private const val TAG = "ChafenqiProxy.Service"
        private const val ACTION_START = "start"
        private const val ACTION_STOP = "stop"
        private const val NOTIFICATION_ID = 101

        init {
            System.loadLibrary("tun2http")
        }

        fun start(context: Context) {
            val intent = Intent(context, ChafenqiProxy::class.java)
            intent.action = ACTION_START
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            // Only talk to the service when it is running, otherwise startForeground would never be called.
            if (!ProxyState.instance.running.value) return
            val intent = Intent(context, ChafenqiProxy::class.java)
            intent.action = ACTION_STOP
            context.startService(intent)
        }
    }

    @Volatile
    private var wlInstance: WakeLock? = null

    private var lastBuilder: VpnService.Builder? = null
    private var vpn: ParcelFileDescriptor? = null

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
    )

    private external fun jni_stop(tun: Int)

    private external fun jni_get_mtu(): Int

    private external fun jni_done()

    private fun cleanup() {
        val pfd = vpn
        if (pfd != null) {
            stopNative(pfd)
            stopVPN(pfd)
        }
        vpn = null
        ProxyState.instance.onStopped()
    }

    private fun startProxy() {
        if (vpn != null) return
        if (VpnService.prepare(this) != null) {
            Log.w(TAG, "VPN permission not granted, stopping")
            giveUp()
            return
        }
        val pfd = try {
            startVPN(getBuilder())
        } catch (ex: SecurityException) {
            Log.w(TAG, "establish denied: $ex")
            null
        }
        if (pfd == null) {
            Log.w(TAG, "Failed to establish VPN, stopping")
            giveUp()
            return
        }
        vpn = pfd
        startNative(pfd)
        ProxyState.instance.onStarted()
    }

    private fun giveUp() {
        cleanup()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        Log.i(TAG, "Revoke")
        cleanup()
        ProxyState.instance.onRevoked()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onRevoke()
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

    private fun startNative(vpn: ParcelFileDescriptor) {
        val proxyHost = "43.139.107.206"
        val proxyPort = 8999
        jni_start(vpn.fd, false, 3, proxyHost, proxyPort)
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

    // Called from native code, possibly on a native thread: never call jni_stop from here.
    @Suppress("unused")
    private fun nativeExit(reason: String?) {
        Log.w(TAG, "Native exit reason=$reason")
        if (reason != null) {
            ProxyState.instance.onNativeExit(reason)
            Handler(Looper.getMainLooper()).post { giveUp() }
        }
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
                startProxy()
            }
            ACTION_STOP -> giveUp()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Log.i(TAG, "Destroy")
        try {
            cleanup()
        } catch (ex: Throwable) {
            Log.e(TAG, "cleanup failed: $ex\n${Log.getStackTraceString(ex)}")
        }
        ProxyState.instance.onChange = {}
        jni_done()
        super.onDestroy()
    }
}
