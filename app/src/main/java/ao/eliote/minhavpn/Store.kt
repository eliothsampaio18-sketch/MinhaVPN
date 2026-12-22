package ao.eliote.minhavpn

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Server(var name: String, var config: String)

/** Guarda os servidores e as opções no telemóvel. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("vpn", Context.MODE_PRIVATE)

    fun servers(): MutableList<Server> {
        val array = JSONArray(prefs.getString("servers", "[]"))
        return MutableList(array.length()) {
            val o = array.getJSONObject(it)
            Server(o.getString("name"), o.getString("config"))
        }
    }

    fun save(servers: List<Server>) {
        val array = JSONArray()
        servers.forEach { array.put(JSONObject().put("name", it.name).put("config", it.config)) }
        prefs.edit().putString("servers", array.toString()).apply()
    }

    var selected: Int
        get() = prefs.getInt("selected", 0)
        set(v) = prefs.edit().putInt("selected", v).apply()

    var dns: Int
        get() = prefs.getInt("dns", 0)
        set(v) = prefs.edit().putInt("dns", v).apply()

    var customDns: String
        get() = prefs.getString("customDns", "") ?: ""
        set(v) = prefs.edit().putString("customDns", v).apply()

    var whatsapp: Boolean
        get() = prefs.getBoolean("whatsapp", false)
        set(v) = prefs.edit().putBoolean("whatsapp", v).apply()

    var telegram: Boolean
        get() = prefs.getBoolean("telegram", false)
        set(v) = prefs.edit().putBoolean("telegram", v).apply()
}
