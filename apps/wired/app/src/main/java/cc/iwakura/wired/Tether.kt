package cc.iwakura.wired

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

/**
 * The device's hotspot, through Android's system APIs. Switching it on and reading or setting
 * its name and passphrase are reserved for apps the system image installs as privileged
 * (TETHER_PRIVILEGED, OVERRIDE_WIFI_CONFIG and a hidden-API exemption); an ordinary app may
 * only watch. Every call here reports a refusal instead of throwing.
 *
 * The passphrase is never logged.
 */
class Tether(private val context: Context) {
    data class Config(val name: String?, val passphrase: String?, val band: Int)
    data class Client(val name: String?, val address: String?)
    data class State(
        val on: Boolean = false,
        val upstream: String? = null,
        val clients: List<Client> = emptyList(),
    )

    private val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val tethering: Any? = context.getSystemService("tethering")
    private var registered: Any? = null

    @Volatile var state = State()
        private set

    /** True when the image granted what controlling the hotspot takes. */
    val privileged: Boolean
        get() = listOf("TETHER_PRIVILEGED", "OVERRIDE_WIFI_CONFIG").all {
            context.checkSelfPermission("android.permission.$it") == PackageManager.PERMISSION_GRANTED
        }

    /** True when a Wi-Fi client connection is up; switching the hotspot on drops it. */
    val wifiClientInUse: Boolean
        get() = wifi.isWifiEnabled && connectivity.allNetworks.any {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }

    /** Runs a system call; null means it was refused or is missing. */
    private fun <T> attempt(what: String, block: () -> T): T? = try {
        block()
    } catch (e: InvocationTargetException) {
        Log.w(TAG, "$what refused: ${e.targetException.javaClass.simpleName}")
        null
    } catch (e: ReflectiveOperationException) {
        Log.w(TAG, "$what unavailable: ${e.javaClass.simpleName}")
        null
    } catch (e: RuntimeException) {
        Log.w(TAG, "$what failed: ${e.javaClass.simpleName}")
        null
    }

    private fun callback(type: Class<*>, handle: (String, Array<Any?>) -> Unit): Any =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args?.get(0)
                "toString" -> "wired-callback"
                else -> { handle(method.name, args ?: emptyArray()); null }
            }
        }

    /** The stored hotspot settings, or null when this app may not read them. */
    fun config(): Config? = attempt("getSoftApConfiguration") {
        val config = WifiManager::class.java.getMethod("getSoftApConfiguration").invoke(wifi)!!
        val type = config.javaClass
        Config(
            name = type.getMethod("getSsid").invoke(config) as String?,
            passphrase = type.getMethod("getPassphrase").invoke(config) as String?,
            band = type.getMethod("getBand").invoke(config) as Int,
        )
    }

    /** Stores WPA2 settings for the hotspot. False when refused or rejected. */
    fun configure(name: String, passphrase: String, band: Int): Boolean = attempt("setSoftApConfiguration") {
        val builderType = Class.forName("android.net.wifi.SoftApConfiguration\$Builder")
        val builder = builderType.getConstructor().newInstance()
        builderType.getMethod("setSsid", String::class.java).invoke(builder, name)
        builderType.getMethod("setPassphrase", String::class.java, Int::class.javaPrimitiveType)
            .invoke(builder, passphrase, SECURITY_WPA2_PSK)
        builderType.getMethod("setBand", Int::class.javaPrimitiveType).invoke(builder, band)
        val config = builderType.getMethod("build").invoke(builder)
        WifiManager::class.java.getMethod("setSoftApConfiguration", config.javaClass).invoke(wifi, config) as Boolean
    } ?: false

    /** Asks for the hotspot; [done] gets null on success or the reason it did not start. */
    fun start(executor: Executor, done: (String?) -> Unit) {
        val asked = attempt("startTethering") {
            val type = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
            val proxy = callback(type) { name, args ->
                when (name) {
                    "onTetheringStarted" -> done(null)
                    "onTetheringFailed" -> done("error ${args.firstOrNull()}")
                }
            }
            tethering!!.javaClass
                .getMethod("startTethering", Int::class.javaPrimitiveType, Executor::class.java, type)
                .invoke(tethering, TETHERING_WIFI, executor, proxy)
            true // the call itself returns nothing; null must only mean "refused"
        }
        if (asked == null) done("not allowed")
    }

    fun stop(): Boolean = attempt("stopTethering") {
        tethering!!.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType).invoke(tethering, TETHERING_WIFI)
    } != null

    /** Starts reporting changes; [changed] runs on [executor] after [state] is updated. */
    fun watch(executor: Executor, changed: () -> Unit) {
        if (registered != null) return
        registered = attempt("registerTetheringEventCallback") {
            val type = Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            val proxy = callback(type) { name, args ->
                when (name) {
                    "onTetheredInterfacesChanged" -> state = state.copy(on = (args.firstOrNull() as? Collection<*>)?.isNotEmpty() == true)
                    "onUpstreamChanged" -> state = state.copy(upstream = describe(args.firstOrNull() as? Network))
                    "onClientsChanged" -> state = state.copy(clients = (args.firstOrNull() as? Collection<*>).orEmpty().mapNotNull(::client))
                    else -> return@callback
                }
                Log.i(TAG, "state: on=${state.on} upstream=${state.upstream} clients=${state.clients.size}")
                changed()
            }
            tethering!!.javaClass.getMethod("registerTetheringEventCallback", Executor::class.java, type)
                .invoke(tethering, executor, proxy)
            proxy
        }
    }

    fun unwatch() {
        val proxy = registered ?: return
        registered = null
        attempt("unregisterTetheringEventCallback") {
            val type = Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            tethering!!.javaClass.getMethod("unregisterTetheringEventCallback", type).invoke(tethering, proxy)
        }
    }

    /** "SIM (ccmni0)": the kind of network the clients go out through, and its interface. */
    private fun describe(network: Network?): String? {
        network ?: return null
        val capabilities = connectivity.getNetworkCapabilities(network)
        val kind = when {
            capabilities == null -> "?"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "SIM"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_USB) -> "USB"
            else -> "?"
        }
        return "$kind (${connectivity.getLinkProperties(network)?.interfaceName ?: "?"})"
    }

    /** A connected device: the name it announced and its address on the hotspot. */
    private fun client(tethered: Any?): Client? = attempt("TetheredClient") {
        val addresses = tethered!!.javaClass.getMethod("getAddresses").invoke(tethered) as List<*>
        val first = addresses.firstOrNull()
        Client(
            name = first?.let { it.javaClass.getMethod("getHostname").invoke(it) as String? },
            address = first?.let { it.javaClass.getMethod("getAddress").invoke(it)?.toString()?.substringBefore('/') },
        )
    }

    companion object {
        const val TAG = "wired"
        const val BAND_2GHZ = 1
        const val BAND_5GHZ = 2
        private const val TETHERING_WIFI = 0
        private const val SECURITY_WPA2_PSK = 1
    }
}
