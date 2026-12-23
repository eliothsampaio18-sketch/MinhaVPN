package ao.sampaio.vpn

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.Base64

/** Importa ligações vless://, vmess://, trojan://, ss://, hysteria2:// ou um ficheiro WireGuard. */
object Links {
    fun parse(text: String): Profile {
        val t = text.trim()
        return when {
            t.startsWith("[Interface]", true) -> {
                WireGuardConf.parse(t)
                Profile(name = "WireGuard", type = Type.WIREGUARD, wireguard = t)
            }
            t.startsWith("vmess://") -> vmess(t.removePrefix("vmess://"))
            t.startsWith("vless://") -> standard(t, Type.VLESS)
            t.startsWith("trojan://") -> standard(t, Type.TROJAN)
            t.startsWith("hysteria2://") || t.startsWith("hy2://") -> standard(t, Type.HYSTERIA2)
            t.startsWith("ss://") -> shadowsocks(t.removePrefix("ss://"))
            else -> throw IllegalArgumentException("Formato não reconhecido")
        }
    }

    private fun decode(s: String): String {
        val clean = s.trim().replace('-', '+').replace('_', '/').trimEnd('=')
        return String(Base64.getDecoder().decode(clean + "=".repeat((4 - clean.length % 4) % 4)))
    }

    private fun url(s: String) = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")

    // O certificado é sempre verificado contra o endereço do servidor
    private fun checkName(name: String?, host: String) = require(name.isNullOrEmpty() || name.equals(host, true)) {
        "SNI/Host diferente do servidor não é suportado"
    }

    private fun standard(link: String, type: Type): Profile {
        val uri = URI(link.substringBefore('#'))
        val q = (uri.rawQuery ?: "").split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to url(it.substringAfter('=')) }
        val host = requireNotNull(uri.host) { "Ligação sem servidor" }.trim('[', ']')
        val network = q["type"] ?: "tcp"
        require(network == "tcp" || network == "ws") { "Transporte $network não suportado" }
        val security = q["security"] ?: if (type == Type.VLESS) "none" else "tls"
        require(security == "tls" || security == "none") { "Segurança $security não suportada" }
        checkName(q["sni"], host)
        checkName(q["host"], host)
        require(q["flow"].isNullOrEmpty()) { "Ligações com 'flow' não são suportadas" }
        return Profile(
            name = url(link.substringAfter('#', type.label)),
            type = type, host = host, port = if (uri.port > 0) uri.port else 443,
            secret = url(requireNotNull(uri.rawUserInfo) { "Ligação sem UUID ou palavra-passe" }),
            tls = security == "tls",
            wsPath = if (network == "ws") q["path"] ?: "/" else ""
        )
    }

    private fun vmess(data: String): Profile {
        val o = JSONObject(decode(data))
        val host = o.getString("add")
        val network = o.optString("net", "tcp")
        require(network == "tcp" || network == "ws") { "Transporte $network não suportado" }
        checkName(o.optString("sni"), host)
        checkName(o.optString("host"), host)
        return Profile(
            name = o.optString("ps", "VMess"), type = Type.VMESS, host = host,
            port = o.get("port").toString().toInt(), secret = o.getString("id"),
            tls = o.optString("tls") == "tls",
            wsPath = if (network == "ws") o.optString("path", "/").ifEmpty { "/" } else ""
        )
    }

    private fun shadowsocks(data: String): Profile {
        val name = url(data.substringAfter('#', "Shadowsocks"))
        var body = data.substringBefore('#').substringBefore('?').trimEnd('/')
        if ('@' !in body) body = decode(body)
        var info = body.substringBeforeLast('@')
        if (':' !in info) info = decode(url(info))
        val server = body.substringAfterLast('@')
        return Profile(
            name = name, type = Type.SHADOWSOCKS,
            host = server.substringBeforeLast(':').trim('[', ']'),
            port = server.substringAfterLast(':').toInt(),
            method = info.substringBefore(':'), secret = url(info.substringAfter(':'))
        )
    }
}
