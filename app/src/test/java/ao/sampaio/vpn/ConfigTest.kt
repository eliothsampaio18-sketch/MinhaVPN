package ao.sampaio.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.util.Base64

class ConfigTest {
    private val id = "b831381d-6324-4d53-ad4f-8cda48b30811"
    private val key = "yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk="
    private val wg = "[Interface]\nPrivateKey = $key\nAddress = 10.8.0.2/32\n\n" +
        "[Peer]\nPublicKey = $key\nEndpoint = 192.168.1.2:51820\nAllowedIPs = 10.8.0.1/32\n"

    @Test fun importsLinks() {
        val v = Links.parse("vless://$id@a.example.com:443?security=tls&type=ws&path=%2Fx#Casa")
        assertEquals("Casa", v.name)
        assertEquals("/x", v.wsPath)
        val json = """{"ps":"M","add":"a.example.com","port":"443","id":"$id","net":"tcp","tls":"tls"}"""
        assertEquals(443, Links.parse("vmess://" + Base64.getEncoder().encodeToString(json.toByteArray())).port)
        val ss = Links.parse("ss://" + Base64.getEncoder().encodeToString("aes-256-gcm:p@ss".toByteArray()) + "@1.2.3.4:8388#S")
        assertEquals("p@ss", ss.secret)
        assertEquals(false, WireGuardConf.parse(Links.parse(wg).wireguard).fullTunnel)
    }

    @Test fun refusesDifferentSni() {
        assertThrows(IllegalArgumentException::class.java) {
            Links.parse("trojan://p@a.example.com:443?sni=other.example.org")
        }
    }

    /** Escreve uma configuração por protocolo, para o Xray as validar. */
    @Test fun writesConfigs() {
        val out = File("build/configs").apply { mkdirs() }
        for (type in Type.values()) {
            val p = Profile(name = "t", type = type, host = "a.example.com", user = "u",
                secret = if (type == Type.VLESS || type == Type.VMESS) id else "segredo-longo", wireguard = wg)
            assertEquals(null, p.problem())
            val socks = XrayConfig.Socks(1080, "u", "p")
            File(out, "$type.json").writeText(XrayConfig.build(p, "https://1.1.1.1/dns-query", socks))
            if (type == Type.VMESS) {
                File(out, "VMESS_WS.json").writeText(XrayConfig.build(p.copy(wsPath = "/ws"), "1.1.1.1"))
            }
        }
    }
}
