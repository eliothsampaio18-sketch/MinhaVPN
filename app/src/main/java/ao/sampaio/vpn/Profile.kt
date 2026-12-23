package ao.sampaio.vpn

import org.json.JSONObject
import java.util.UUID

enum class Type(val label: String) {
    SSH("SSH"), SSH_SSL("SSH + SSL"), VLESS("V2Ray VLESS"), VMESS("V2Ray VMess"),
    TROJAN("Trojan (SSL)"), SHADOWSOCKS("Shadowsocks"),
    HYSTERIA2("Hysteria2 (UDP)"), WIREGUARD("WireGuard (UDP)")
}

data class Profile(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var type: Type = Type.VLESS,
    var host: String = "",
    var port: Int = 443,
    var user: String = "",
    /** Palavra-passe, UUID ou chave de autenticação, conforme o tipo. */
    var secret: String = "",
    var method: String = "aes-256-gcm",
    var tls: Boolean = true,
    var wsPath: String = "",
    var wireguard: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("type", type.name).put("host", host)
        .put("port", port).put("user", user).put("secret", secret).put("method", method)
        .put("tls", tls).put("wsPath", wsPath).put("wireguard", wireguard)

    /** Devolve uma mensagem de erro, ou null se o servidor estiver completo. */
    fun problem(): String? = when {
        name.isBlank() -> "Falta o nome"
        type == Type.WIREGUARD -> runCatching { WireGuardConf.parse(wireguard) }.exceptionOrNull()?.message
        host.isBlank() -> "Falta o endereço do servidor"
        port !in 1..65535 -> "Porta inválida"
        secret.isBlank() -> "Falta a palavra-passe ou UUID"
        (type == Type.SSH || type == Type.SSH_SSL) && user.isBlank() -> "Falta o utilizador"
        else -> null
    }

    companion object {
        fun fromJson(o: JSONObject) = Profile(
            o.getString("id"), o.optString("name"), Type.valueOf(o.getString("type")),
            o.optString("host"), o.optInt("port", 443), o.optString("user"), o.optString("secret"),
            o.optString("method", "aes-256-gcm"), o.optBoolean("tls", true),
            o.optString("wsPath"), o.optString("wireguard")
        )
    }
}

data class WireGuardConf(
    val privateKey: String, val addresses: List<String>, val publicKey: String,
    val presharedKey: String, val endpoint: String, val allowedIps: List<String>,
    val keepAlive: Int, val mtu: Int
) {
    val fullTunnel get() = allowedIps.any { it.endsWith("/0") }

    companion object {
        fun parse(text: String): WireGuardConf {
            val values = HashMap<String, String>()
            var section = ""
            for (raw in text.lines()) {
                val line = raw.substringBefore('#').trim()
                if (line.startsWith("[")) section = line.lowercase()
                else if ('=' in line) {
                    values[section + line.substringBefore('=').trim().lowercase()] =
                        line.substringAfter('=').trim()
                }
            }
            fun need(key: String, name: String) =
                requireNotNull(values[key]?.takeIf { it.isNotEmpty() }) { "Falta $name na configuração" }
            fun list(value: String) = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            return WireGuardConf(
                need("[interface]privatekey", "PrivateKey"),
                list(need("[interface]address", "Address")),
                need("[peer]publickey", "PublicKey"),
                values["[peer]presharedkey"].orEmpty(),
                need("[peer]endpoint", "Endpoint"),
                list(values["[peer]allowedips"] ?: "0.0.0.0/0"),
                values["[peer]persistentkeepalive"]?.toIntOrNull() ?: 25,
                values["[interface]mtu"]?.toIntOrNull() ?: 1420
            )
        }
    }
}
