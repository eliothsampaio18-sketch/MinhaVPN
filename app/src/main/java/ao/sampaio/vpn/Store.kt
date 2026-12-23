package ao.sampaio.vpn

import android.content.Context
import org.json.JSONArray

/** Servidores e definições guardados no telemóvel. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("sampaio", Context.MODE_PRIVATE)

    fun profiles(): List<Profile> {
        val a = JSONArray(prefs.getString("profiles", "[]"))
        return (0 until a.length()).map { Profile.fromJson(a.getJSONObject(it)) }
    }

    private fun write(list: List<Profile>) =
        prefs.edit().putString("profiles", JSONArray(list.map { it.toJson() }).toString()).apply()

    fun save(p: Profile) {
        val list = profiles()
        write(if (list.any { it.id == p.id }) list.map { if (it.id == p.id) p else it } else list + p)
        if (selected() == null) selectedId = p.id
    }

    fun delete(id: String) = write(profiles().filter { it.id != id })
    fun selected() = profiles().firstOrNull { it.id == selectedId }

    var selectedId: String
        get() = prefs.getString("selected", "")!!
        set(v) = prefs.edit().putString("selected", v).apply()

    /** Apps escolhidas para usar a VPN; vazio significa todas. */
    var apps: Set<String>
        get() = prefs.getStringSet("apps", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("apps", v).apply()

    var dns: String
        get() = prefs.getString("dns", "https://1.1.1.1/dns-query")!!
        set(v) = prefs.edit().putString("dns", v).apply()
}
