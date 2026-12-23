package ao.sampaio.vpn

import org.json.JSONArray
import org.json.JSONObject

/** Constrói a configuração do motor Xray para um servidor. */
object XrayConfig {
    data class Socks(val port: Int, val user: String, val pass: String)

    private fun obj(vararg pairs: Pair<String, Any>) = JSONObject().apply { pairs.forEach { put(it.first, it.second) } }
    private fun arr(vararg items: Any) = JSONArray().apply { items.forEach { put(it) } }

    fun build(p: Profile, dns: String, socks: Socks? = null): String {
        val ssh = p.type == Type.SSH || p.type == Type.SSH_SSL
        // O SSH só transporta TCP, por isso o DNS também tem de ir por TCP
        val dnsAddress = if (ssh && "://" !in dns) "tcp://$dns" else dns

        val rules = arr(
            obj("type" to "field", "inboundTag" to arr("dns-in"), "outboundTag" to "proxy"),
            obj("type" to "field", "inboundTag" to arr("tun"), "port" to "53", "outboundTag" to "dns-out")
        )
        if (ssh) rules.put(obj("type" to "field", "inboundTag" to arr("tun"), "network" to "udp", "outboundTag" to "block"))

        return obj(
            "log" to obj("loglevel" to "warning"),
            "stats" to JSONObject(),
            "policy" to obj("system" to obj("statsOutboundUplink" to true, "statsOutboundDownlink" to true)),
            "dns" to obj("servers" to arr(dnsAddress), "tag" to "dns-in", "queryStrategy" to "UseIP"),
            "inbounds" to arr(obj(
                "tag" to "tun", "protocol" to "tun",
                "settings" to obj("name" to "xray0", "mtu" to 1500),
                "sniffing" to obj("enabled" to true, "destOverride" to arr("http", "tls", "quic"), "routeOnly" to true)
            )),
            "outbounds" to arr(
                outbound(p, socks).put("tag", "proxy"),
                obj("tag" to "dns-out", "protocol" to "dns"),
                obj("tag" to "block", "protocol" to "blackhole")
            ),
            "routing" to obj("domainStrategy" to "AsIs", "rules" to rules)
        ).toString()
    }

    private fun outbound(p: Profile, socks: Socks?): JSONObject = when (p.type) {
        Type.SSH, Type.SSH_SSL -> {
            val s = requireNotNull(socks)
            obj("protocol" to "socks", "settings" to obj("servers" to arr(obj(
                "address" to "127.0.0.1", "port" to s.port,
                "users" to arr(obj("user" to s.user, "pass" to s.pass))
            ))))
        }
        Type.VLESS, Type.VMESS -> {
            val user = obj("id" to p.secret)
            if (p.type == Type.VLESS) user.put("encryption", "none") else user.put("security", "auto")
            stream(p, obj(
                "protocol" to p.type.name.lowercase(),
                "settings" to obj("vnext" to arr(obj("address" to p.host, "port" to p.port, "users" to arr(user))))
            ))
        }
        Type.TROJAN -> stream(p, obj("protocol" to "trojan", "settings" to obj("servers" to arr(
            obj("address" to p.host, "port" to p.port, "password" to p.secret)
        ))))
        Type.SHADOWSOCKS -> obj("protocol" to "shadowsocks", "settings" to obj("servers" to arr(
            obj("address" to p.host, "port" to p.port, "method" to p.method, "password" to p.secret)
        )))
        Type.HYSTERIA2 -> obj(
            "protocol" to "hysteria",
            "settings" to obj("version" to 2, "address" to p.host, "port" to p.port),
            "streamSettings" to obj(
                "network" to "hysteria", "security" to "tls",
                "tlsSettings" to obj("serverName" to p.host, "alpn" to arr("h3")),
                "hysteriaSettings" to obj("version" to 2, "auth" to p.secret)
            )
        )
        Type.WIREGUARD -> {
            val w = WireGuardConf.parse(p.wireguard)
            val peer = obj(
                "publicKey" to w.publicKey, "endpoint" to w.endpoint,
                "keepAlive" to w.keepAlive, "allowedIPs" to JSONArray(w.allowedIps)
            )
            if (w.presharedKey.isNotEmpty()) peer.put("preSharedKey", w.presharedKey)
            obj("protocol" to "wireguard", "settings" to obj(
                "secretKey" to w.privateKey, "address" to JSONArray(w.addresses),
                "peers" to arr(peer), "mtu" to w.mtu, "noKernelTun" to true
            ))
        }
    }

    private fun stream(p: Profile, out: JSONObject): JSONObject {
        val s = obj("network" to if (p.wsPath.isEmpty()) "tcp" else "ws", "security" to if (p.tls) "tls" else "none")
        if (p.tls) s.put("tlsSettings", obj("serverName" to p.host))
        if (p.wsPath.isNotEmpty()) s.put("wsSettings", obj("path" to p.wsPath))
        return out.put("streamSettings", s)
    }
}
