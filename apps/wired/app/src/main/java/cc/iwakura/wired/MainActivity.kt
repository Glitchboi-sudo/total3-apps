package cc.iwakura.wired

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

/**
 * Probe build: reports what this app, as installed, is allowed to do with the device's hotspot.
 * It only reads, except with `--ez start true` / `--ez stop true`, which try to switch
 * tethering on or off. The hotspot's passphrase is never logged, only its length.
 */
class MainActivity : Activity() {
    private val lines = StringBuilder()

    /** A proxy for a callback interface; [handle] gets the callback's name and arguments. */
    private fun callback(type: Class<*>, handle: (String, Array<Any?>) -> Unit): Any =
        Proxy.newProxyInstance(classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args?.get(0)
                "toString" -> "wired-callback"
                else -> { handle(method.name, args ?: emptyArray()); null }
            }
        }

    private fun note(what: String, outcome: String) {
        Log.i(TAG, "$what: $outcome")
        lines.append(what).append("\n    ").append(outcome).append("\n\n")
    }

    /** Runs [block] and reports its value or the exception that stopped it. */
    private fun probe(what: String, block: () -> Any?) {
        val outcome = try {
            "OK ${block() ?: ""}"
        } catch (e: InvocationTargetException) {
            "DENIED ${e.targetException.javaClass.simpleName}: ${e.targetException.message}"
        } catch (e: Throwable) {
            "FAILED ${e.javaClass.simpleName}: ${e.message}"
        }
        note(what, outcome)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val wifi = getSystemService(Context.WIFI_SERVICE) as WifiManager
        val tethering = getSystemService("tethering")

        for (permission in listOf("TETHER_PRIVILEGED", "OVERRIDE_WIFI_CONFIG", "CHANGE_WIFI_STATE")) {
            note("permission $permission",
                if (checkSelfPermission("android.permission.$permission") == PackageManager.PERMISSION_GRANTED) "granted" else "not granted")
        }
        note("WRITE_SETTINGS (appop)", if (Settings.System.canWrite(this)) "allowed" else "not allowed")
        note("tethering service", tethering?.javaClass?.name ?: "null")

        probe("WifiManager.getSoftApConfiguration") {
            val config = WifiManager::class.java.getMethod("getSoftApConfiguration").invoke(wifi)!!
            val passphrase = config.javaClass.getMethod("getPassphrase").invoke(config) as String?
            "passphrase length ${passphrase?.length}"
        }
        probe("WifiManager.isWifiApEnabled") { WifiManager::class.java.getMethod("isWifiApEnabled").invoke(wifi) }
        probe("WifiManager.registerSoftApCallback") {
            val callback = Class.forName("android.net.wifi.WifiManager\$SoftApCallback")
            // Client counts only: addresses identify people's devices.
            val proxy = callback(callback) { name, args ->
                if (name == "onConnectedClientsChanged") Log.i(TAG, "soft AP clients: ${(args.lastOrNull() as? List<*>)?.size}")
                else if (name == "onStateChanged") Log.i(TAG, "soft AP state changed")
            }
            WifiManager::class.java.getMethod("registerSoftApCallback", Executor::class.java, callback).invoke(wifi, mainExecutor, proxy)
            "registered"
        }
        probe("TetheringManager.registerTetheringEventCallback") {
            val callback = Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            val proxy = callback(callback) { name, args ->
                when (name) {
                    "onTetheredInterfacesChanged" -> Log.i(TAG, "tethered interfaces: ${args.firstOrNull()}")
                    "onUpstreamChanged" -> Log.i(TAG, "upstream: ${args.firstOrNull()}")
                    "onClientsChanged" -> Log.i(TAG, "tethering clients: ${(args.firstOrNull() as? Collection<*>)?.size}")
                    "onError" -> Log.i(TAG, "tethering error: ${args.joinToString()}")
                    "onTetheringSupported" -> Log.i(TAG, "tethering supported: ${args.firstOrNull()}")
                }
            }
            tethering!!.javaClass.getMethod("registerTetheringEventCallback", Executor::class.java, callback)
                .invoke(tethering, mainExecutor, proxy)
            "registered"
        }
        if (intent?.getBooleanExtra("start", false) == true) probe("TetheringManager.startTethering(WIFI)") {
            val callback = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
            val proxy = callback(callback) { name, args -> Log.i(TAG, "startTethering callback $name ${args.joinToString()}") }
            tethering!!.javaClass.getMethod("startTethering", Int::class.javaPrimitiveType, Executor::class.java, callback)
                .invoke(tethering, 0, mainExecutor, proxy)
            "requested; see the callback in logcat"
        }
        if (intent?.getBooleanExtra("stop", false) == true) probe("TetheringManager.stopTethering(WIFI)") {
            tethering!!.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType).invoke(tethering, 0)
            "requested"
        }

        setContentView(ScrollView(this).apply {
            addView(TextView(context).apply {
                text = lines
                textSize = 13f
                setPadding(32, 96, 32, 160)
                setTextIsSelectable(true)
            })
        })
    }

    private companion object {
        const val TAG = "wired"
    }
}
