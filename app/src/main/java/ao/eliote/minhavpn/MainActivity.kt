package ao.eliote.minhavpn

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Patterns
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.util.Locale
import java.util.concurrent.Executors

/** Mantém o túnel vivo mesmo que o ecrã seja recriado. */
object Vpn : Tunnel {
    private var backend: GoBackend? = null
    val worker = Executors.newSingleThreadExecutor()
    @Volatile var state = Tunnel.State.DOWN
    var since = 0L

    override fun getName() = "sampaiovpn"
    override fun onStateChange(newState: Tunnel.State) { state = newState }

    fun backend(context: Context): GoBackend =
        backend ?: GoBackend(context.applicationContext).also { backend = it }
}

private const val GREEN = "#22C55E"
private const val RED = "#EF4444"
private const val BACKGROUND = "#0F172A"
private const val CARD = "#1E293B"
private const val MUTED = "#94A3B8"

private val DNS_NAMES = listOf(
    "Do servidor", "Cloudflare (1.1.1.1)", "Google (8.8.8.8)",
    "AdGuard (bloqueia anúncios)", "Quad9 (9.9.9.9)", "Personalizado"
)
private val DNS_VALUES = listOf(
    "", "1.1.1.1, 1.0.0.1", "8.8.8.8, 8.8.4.4", "94.140.14.14, 94.140.15.15", "9.9.9.9"
)

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var servers: MutableList<Server>
    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var connectButton: Button
    private lateinit var serverSpinner: Spinner
    private lateinit var dnsSpinner: Spinner
    private lateinit var customDns: EditText
    private lateinit var whatsapp: CheckBox
    private lateinit var telegram: CheckBox
    private val options = mutableListOf<View>()
    private var importTarget: EditText? = null
    private var busy = false

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateStats()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        servers = store.servers()

        val page = column().apply { setPadding(dp(16), dp(16), dp(16), dp(24)) }

        page.addView(label("Sampaio VPN", 26f, Color.WHITE).apply { gravity = Gravity.CENTER })
        status = label("", 18f, Color.WHITE).apply { gravity = Gravity.CENTER }
        info = label("", 13f, Color.parseColor(MUTED)).apply { gravity = Gravity.CENTER }

        connectButton = Button(this).apply {
            textSize = 18f
            setTextColor(Color.WHITE)
            isAllCaps = false
            setOnClickListener { toggle() }
        }
        page.addView(connectButton, LinearLayout.LayoutParams(dp(150), dp(150)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setMargins(0, dp(20), 0, dp(12))
        })
        page.addView(status)
        page.addView(info)

        // Servidores
        val serverCard = card(page, "Servidores")
        serverSpinner = Spinner(this)
        serverCard.addView(serverSpinner)
        val row = LinearLayout(this)
        listOf<Pair<String, () -> Unit>>(
            "Novo" to { editServer(null) },
            "Editar" to { selectedServer()?.let { editServer(it) } ?: toast("Não há servidor") },
            "Apagar" to { deleteServer() }
        ).forEach { (text, action) ->
            val b = Button(this).apply { this.text = text; isAllCaps = false; setOnClickListener { action() } }
            options.add(b)
            row.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        serverCard.addView(row)

        // Aplicações
        val appCard = card(page, "Passar pela VPN")
        whatsapp = CheckBox(this).apply { text = "WhatsApp"; isChecked = store.whatsapp }
        telegram = CheckBox(this).apply { text = "Telegram"; isChecked = store.telegram }
        whatsapp.setOnCheckedChangeListener { _, v -> store.whatsapp = v }
        telegram.setOnCheckedChangeListener { _, v -> store.telegram = v }
        appCard.addView(whatsapp)
        appCard.addView(telegram)
        appCard.addView(label("Sem nenhuma marcada, todas as apps usam a VPN.", 12f, Color.parseColor(MUTED)))

        // DNS
        val dnsCard = card(page, "DNS personalizado")
        dnsSpinner = Spinner(this)
        dnsSpinner.adapter = adapter(DNS_NAMES)
        customDns = EditText(this).apply {
            hint = "Endereço IP do DNS"
            setText(store.customDns)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        dnsSpinner.setSelection(store.dns)
        dnsSpinner.onItemSelectedListener = onSelect {
            store.dns = it
            customDns.visibility = if (it == DNS_VALUES.size) View.VISIBLE else View.GONE
        }
        dnsCard.addView(dnsSpinner)
        dnsCard.addView(customDns)

        options.addAll(listOf(serverSpinner, dnsSpinner, customDns, whatsapp, telegram))

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(BACKGROUND))
            fitsSystemWindows = true
            addView(page)
        })
        showServers()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        store.customDns = customDns.text.toString().trim()
        super.onPause()
    }

    // ---------- Interface ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun card(parent: LinearLayout, title: String): LinearLayout {
        val box = column().apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(CARD))
                cornerRadius = dp(14).toFloat()
            }
        }
        box.addView(label(title, 16f, Color.parseColor(GREEN)))
        parent.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        return box
    }

    private fun adapter(items: List<String>) =
        ArrayAdapter(this, android.R.layout.simple_spinner_item, items).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

    private fun onSelect(action: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, position: Int, id: Long) = action(position)
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun refresh() {
        val up = Vpn.state == Tunnel.State.UP
        status.text = if (busy) "Aguarda..." else if (up) "Ligado" else "Desligado"
        connectButton.text = if (up) "Desligar" else "Ligar"
        connectButton.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(if (up) RED else GREEN))
        }
        connectButton.isEnabled = !busy
        options.forEach { it.isEnabled = !up && !busy }
        if (!up) info.text = if (servers.isEmpty()) "Toca em Novo para adicionar um servidor" else ""
    }

    private fun updateStats() {
        if (Vpn.state != Tunnel.State.UP) return
        val app = applicationContext
        Vpn.worker.execute {
            val stats = runCatching { Vpn.backend(app).getStatistics(Vpn) }.getOrNull() ?: return@execute
            val rx = stats.totalRx()
            val tx = stats.totalTx()
            runOnUiThread {
                if (Vpn.state != Tunnel.State.UP) return@runOnUiThread
                val s = (SystemClock.elapsedRealtime() - Vpn.since) / 1000
                val time = String.format(Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                val warning = if (rx == 0L) "\nAinda sem resposta do servidor" else ""
                info.text = "$time   ↓ ${size(rx)}   ↑ ${size(tx)}$warning"
            }
        }
    }

    private fun size(bytes: Long) =
        if (bytes < 1024 * 1024) String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else String.format(Locale.US, "%.1f MB", bytes / 1048576.0)

    // ---------- Servidores ----------

    private fun selectedServer(): Server? = servers.getOrNull(serverSpinner.selectedItemPosition)

    private fun showServers() {
        serverSpinner.onItemSelectedListener = null
        serverSpinner.adapter = adapter(servers.map { it.name })
        if (servers.isNotEmpty()) serverSpinner.setSelection(store.selected.coerceIn(0, servers.size - 1))
        serverSpinner.onItemSelectedListener = onSelect { store.selected = it }
    }

    private fun editServer(server: Server?) {
        val name = EditText(this).apply { hint = "Nome do servidor"; setText(server?.name ?: "") }
        val config = EditText(this).apply {
            hint = "Configuração WireGuard"
            gravity = Gravity.TOP
            minLines = 8
            maxLines = 12
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(server?.config ?: "")
        }
        val import = Button(this).apply {
            text = "Importar ficheiro .conf"
            isAllCaps = false
            setOnClickListener {
                importTarget = config
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                startActivityForResult(intent, 2)
            }
        }
        val form = column().apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(name)
            addView(config)
            addView(import)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (server == null) "Novo servidor" else "Editar servidor")
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar", null)
            .show()
        // Só fecha a janela se a configuração for válida
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = config.text.toString().trim()
            try {
                Config.parse(text.byteInputStream())
            } catch (e: Exception) {
                toast("Configuração inválida: ${e.message ?: e.javaClass.simpleName}")
                return@setOnClickListener
            }
            val title = name.text.toString().trim().ifEmpty { "Servidor ${servers.size + 1}" }
            if (server == null) {
                servers.add(Server(title, text))
                store.selected = servers.size - 1
            } else {
                server.name = title
                server.config = text
            }
            store.save(servers)
            showServers()
            refresh()
            dialog.dismiss()
        }
    }

    private fun deleteServer() {
        val server = selectedServer() ?: return toast("Não há servidor")
        AlertDialog.Builder(this)
            .setMessage("Apagar \"${server.name}\"?")
            .setPositiveButton("Apagar") { _, _ ->
                servers.remove(server)
                store.selected = 0
                store.save(servers)
                showServers()
                refresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- Ligação ----------

    private fun toggle() {
        if (Vpn.state == Tunnel.State.UP) {
            change(Tunnel.State.DOWN, null)
            return
        }
        // O Android pede autorização na primeira vez
        val permission = VpnService.prepare(this)
        if (permission != null) startActivityForResult(permission, 1) else connect()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == 1) connect()
        if (requestCode == 2) {
            val uri = data?.data ?: return
            runCatching {
                contentResolver.openInputStream(uri)!!.use { stream ->
                    val buffer = CharArray(20000)
                    val count = stream.reader().read(buffer)
                    importTarget?.setText(String(buffer, 0, maxOf(count, 0)))
                }
            }.onFailure { toast("Não foi possível ler o ficheiro") }
        }
    }

    private fun installed(packageName: String) =
        runCatching { packageManager.getPackageInfo(packageName, 0) }.isSuccess

    /** Junta o DNS e as apps escolhidas à secção [Interface]. */
    private fun buildConfig(base: String): Config {
        val dns = if (store.dns < DNS_VALUES.size) DNS_VALUES[store.dns] else {
            val ip = customDns.text.toString().trim()
            require(Patterns.IP_ADDRESS.matcher(ip).matches()) { "DNS inválido" }
            ip
        }
        val apps = mutableListOf<String>()
        if (whatsapp.isChecked) apps += listOf("com.whatsapp", "com.whatsapp.w4b")
        if (telegram.isChecked) apps += listOf("org.telegram.messenger", "org.telegram.messenger.web")
        val present = apps.filter { installed(it) }
        require(apps.isEmpty() || present.isNotEmpty()) { "A app escolhida não está instalada" }

        val lines = base.lines().filterNot {
            val key = it.substringBefore('=').trim().lowercase(Locale.US)
            (dns.isNotEmpty() && key == "dns") ||
                (present.isNotEmpty() && (key == "includedapplications" || key == "excludedapplications"))
        }.toMutableList()
        val start = lines.indexOfFirst { it.trim().equals("[Interface]", ignoreCase = true) }
        require(start >= 0) { "Falta a secção [Interface]" }
        if (dns.isNotEmpty()) lines.add(start + 1, "DNS = $dns")
        if (present.isNotEmpty()) lines.add(start + 1, "IncludedApplications = ${present.joinToString(", ")}")
        return Config.parse(lines.joinToString("\n").byteInputStream())
    }

    private fun connect() {
        val server = selectedServer() ?: return toast("Adiciona primeiro um servidor")
        val config = try {
            buildConfig(server.config)
        } catch (e: Exception) {
            toast(e.message ?: "Configuração inválida")
            return
        }
        store.customDns = customDns.text.toString().trim()
        change(Tunnel.State.UP, config)
    }

    private fun change(target: Tunnel.State, config: Config?) {
        busy = true
        refresh()
        val app = applicationContext
        Vpn.worker.execute {
            val error = try {
                Vpn.state = Vpn.backend(app).setState(Vpn, target, config)
                if (Vpn.state == Tunnel.State.UP) Vpn.since = SystemClock.elapsedRealtime()
                null
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            runOnUiThread {
                busy = false
                refresh()
                if (error != null) toast("Erro: $error")
            }
        }
    }
}
