package ao.sampaio.vpn

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import ao.sampaio.vpn.SampaioVpnService.State

private val TEAL = Color.parseColor("#0F9D8A")
private val DARK = Color.parseColor("#10232B")
private val GREY = Color.parseColor("#8A9AA0")
private val PAGE = Color.parseColor("#F2F5F6")

/** Contacto do criador, mostrado em "Sobre" para quem receber a app. */
private const val DEVELOPER_WHATSAPP = "244940875763"
private const val DEVELOPER_TELEGRAM = ""

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var power: TextView
    private lateinit var status: TextView
    private lateinit var traffic: TextView
    private lateinit var list: LinearLayout
    private var fileTarget: EditText? = null
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            showState()
            handler.postDelayed(this, 500)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun label(text: String, size: Float, color: Int) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        window.statusBarColor = DARK

        val header = column().apply {
            setBackgroundColor(DARK)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(14), dp(20), dp(20))
        }
        val topRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        topRow.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            adjustViewBounds = true
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, outline: android.graphics.Outline) =
                    outline.setRoundRect(0, 0, v.width, v.height, v.height / 4f)
            }
        }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) })
        topRow.addView(label("Sampaio VPN Fast", 21f, Color.WHITE).apply { paint.isFakeBoldText = true })
        topRow.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        topRow.addView(label("ⓘ", 20f, GREY).apply {
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { about() }
            contentDescription = "Sobre"
        })
        header.addView(topRow, LinearLayout.LayoutParams(-1, -2))
        power = label("⏻", 48f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            setOnClickListener { toggle() }
            contentDescription = "Ligar ou desligar"
        }
        header.addView(power, LinearLayout.LayoutParams(dp(112), dp(112)).apply { topMargin = dp(16); bottomMargin = dp(12) })
        status = label("", 18f, Color.WHITE).apply { gravity = Gravity.CENTER }
        traffic = label("", 14f, GREY).apply { gravity = Gravity.CENTER }
        header.addView(status)
        header.addView(traffic)

        val actions = LinearLayout(this).apply { setPadding(dp(8), dp(8), dp(8), 0) }
        fun action(text: String, run: () -> Unit) = actions.addView(
            Button(this).apply { this.text = text; isAllCaps = false; setOnClickListener { run() } },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        action("+ Servidor") { edit(Profile(), true) }
        action("Importar") { importLink() }
        action("Definições") { settingsMenu() }

        list = column().apply { setPadding(dp(12), dp(4), dp(12), dp(12)) }
        setContentView(column().apply {
            setBackgroundColor(PAGE)
            fitsSystemWindows = true
            addView(header)
            addView(actions)
            addView(ScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        showList()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
    }

    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }

    private fun showState() {
        val state = SampaioVpnService.state
        power.background = round(if (state == State.ON) TEAL else if (state == State.CONNECTING) Color.parseColor("#D98E04") else Color.parseColor("#3A4F58"), 56)
        status.text = when (state) {
            State.ON -> "Ligado"
            State.CONNECTING -> "A ligar..."
            State.OFF -> SampaioVpnService.error?.let { "Erro: $it" } ?: "Desligado"
        }
        traffic.text = "↑ ${size(SampaioVpnService.sent)}    ↓ ${size(SampaioVpnService.received)}"
    }

    private fun size(bytes: Long) =
        if (bytes < 1_048_576) "${bytes / 1024} KB" else String.format("%.1f MB", bytes / 1_048_576.0)

    private fun showList() {
        list.removeAllViews()
        val profiles = store.profiles()
        if (profiles.isEmpty()) {
            list.addView(label("Ainda não tens servidores.\nToca em + Servidor ou Importar.", 15f, GREY).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(32), 0, 0)
            })
        }
        for (p in profiles) {
            val chosen = p.id == store.selectedId
            val card = column().apply {
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = round(Color.WHITE, 12).apply { if (chosen) setStroke(dp(2), TEAL) }
                setOnClickListener { select(p) }
                setOnLongClickListener { options(p); true }
            }
            card.addView(label((if (chosen) "● " else "") + p.name, 17f, DARK))
            card.addView(label(if (p.type == Type.WIREGUARD) p.type.label else "${p.type.label} · ${p.host}:${p.port}", 13f, GREY))
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        if (profiles.isNotEmpty()) {
            list.addView(label("Mantém o dedo num servidor para editar ou apagar.", 12f, GREY).apply { setPadding(0, dp(8), 0, 0) })
        }
    }

    private fun select(p: Profile) {
        if (SampaioVpnService.state != State.OFF) {
            AlertDialog.Builder(this).setMessage("Desliga a VPN antes de trocar de servidor.")
                .setPositiveButton("OK", null).show()
            return
        }
        store.selectedId = p.id
        showList()
    }

    private fun options(p: Profile) {
        AlertDialog.Builder(this).setTitle(p.name).setItems(arrayOf("Editar", "Apagar")) { _, which ->
            if (which == 0) edit(p, false) else AlertDialog.Builder(this)
                .setMessage("Apagar ${p.name}?")
                .setPositiveButton("Apagar") { _, _ -> store.delete(p.id); showList() }
                .setNegativeButton("Cancelar", null).show()
        }.show()
    }

    private fun field(hint: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT) = EditText(this).apply {
        this.hint = hint
        inputType = type
        setText(value)
    }

    /** Mostra um diálogo que só fecha quando [save] devolve null (sem erros). */
    private fun dialog(title: String, content: View, save: () -> String?) {
        val d = AlertDialog.Builder(this).setTitle(title)
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar", null)
            .show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val problem = save()
            if (problem == null) d.dismiss()
            else AlertDialog.Builder(this).setMessage(problem).setPositiveButton("OK", null).show()
        }
    }

    private fun edit(p: Profile, isNew: Boolean) {
        val types = Spinner(this)
        types.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, Type.values().map { it.label })
        types.setSelection(p.type.ordinal)
        val name = field("Nome", p.name)
        val host = field("Endereço do servidor (domínio ou IP)", p.host, InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_CLASS_TEXT)
        val port = field("Porta", p.port.toString(), InputType.TYPE_CLASS_NUMBER)
        val user = field("Utilizador", p.user)
        val secret = field("Palavra-passe ou UUID", p.secret, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val method = field("Cifra (ex.: aes-256-gcm)", p.method)
        val tls = CheckBox(this).apply { text = "Usar SSL/TLS"; isChecked = p.tls }
        val path = field("Caminho WebSocket (vazio = TCP)", p.wsPath)
        val wg = field("Cola a configuração WireGuard", p.wireguard,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            .apply { minLines = 6 }

        val form = column().apply { setPadding(dp(20), dp(8), dp(20), 0) }
        listOf(types, name, host, port, user, secret, method, tls, path, wg).forEach { form.addView(it) }

        fun visible(type: Type) {
            fun show(v: View, yes: Boolean) { v.visibility = if (yes) View.VISIBLE else View.GONE }
            val v2 = type == Type.VLESS || type == Type.VMESS || type == Type.TROJAN
            listOf(host, port, secret).forEach { show(it, type != Type.WIREGUARD) }
            show(user, type == Type.SSH || type == Type.SSH_SSL)
            show(method, type == Type.SHADOWSOCKS)
            show(tls, v2)
            show(path, v2)
            show(wg, type == Type.WIREGUARD)
        }
        types.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(a: AdapterView<*>?, v: View?, position: Int, id: Long) = visible(Type.values()[position])
            override fun onNothingSelected(a: AdapterView<*>?) {}
        }
        visible(p.type)

        dialog(if (isNew) "Novo servidor" else "Editar servidor", form) {
            val result = p.copy(
                name = name.text.toString().trim(), type = Type.values()[types.selectedItemPosition],
                host = host.text.toString().trim(), port = port.text.toString().toIntOrNull() ?: 0,
                user = user.text.toString().trim(), secret = secret.text.toString(),
                method = method.text.toString().trim(), tls = tls.isChecked,
                wsPath = path.text.toString().trim(), wireguard = wg.text.toString().trim()
            )
            val problem = result.problem()
            if (problem == null) { store.save(result); showList() }
            problem
        }
    }

    private fun importLink() {
        val input = field("vless://, vmess://, trojan://, ss://, hysteria2:// ou WireGuard", "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        input.minLines = 4
        fileTarget = input
        val pick = Button(this).apply {
            text = "Abrir ficheiro .conf"
            isAllCaps = false
            setOnClickListener {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 3
                )
            }
        }
        val content = column().apply { addView(input); addView(pick) }
        dialog("Importar configuração", content) {
            try {
                val p = Links.parse(input.text.toString())
                store.save(p)
                showList()
                null
            } catch (e: Exception) {
                e.message ?: "Configuração inválida"
            }
        }
    }

    private fun chooseDns() {
        val options = listOf(
            "Cloudflare (cifrado)" to "https://1.1.1.1/dns-query",
            "Google (cifrado)" to "https://8.8.8.8/dns-query",
            "Quad9, bloqueia sites maliciosos" to "https://9.9.9.9/dns-query",
            "AdGuard, bloqueia anúncios" to "https://dns.adguard-dns.com/dns-query"
        )
        val current = options.indexOfFirst { it.second == store.dns }
        val names = options.map { it.first } + "Outro..."
        AlertDialog.Builder(this).setTitle("DNS privado")
            .setSingleChoiceItems(names.toTypedArray(), if (current >= 0) current else options.size) { d, which ->
                d.dismiss()
                if (which < options.size) {
                    store.dns = options[which].second
                } else {
                    val input = field("https://.../dns-query ou um IP", store.dns)
                    dialog("Outro DNS", input) {
                        val value = input.text.toString().trim()
                        if (value.isEmpty() || ' ' in value) "DNS inválido" else { store.dns = value; null }
                    }
                }
            }.show()
    }

    private fun settingsMenu() {
        AlertDialog.Builder(this).setTitle("Definições")
            .setItems(arrayOf("DNS privado", "Aplicações com VPN", "Sobre / Contacto")) { _, which ->
                when (which) { 0 -> chooseDns(); 1 -> chooseApps(); 2 -> about() }
            }.show()
    }

    /** Todas as apps do telemóvel, para restringir a VPN a só algumas (vazio = todo o sistema). */
    private fun installedApps(): List<ApplicationInfo> {
        val manager = packageManager
        return manager.getInstalledApplications(0)
            .filter { it.packageName != packageName && manager.getLaunchIntentForPackage(it.packageName) != null }
            .sortedBy { it.loadLabel(manager).toString().lowercase() }
    }

    private fun chooseApps() {
        val manager = packageManager
        val apps = installedApps()
        val checked = BooleanArray(apps.size) { apps[it].packageName in store.apps }

        val search = field("Procurar app", "")
        val rows = column()
        val entries = apps.mapIndexed { i, info ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                setOnClickListener { check(this, !(getChildAt(2) as CheckBox).isChecked) }
            }
            val box = CheckBox(this).apply { isChecked = checked[i]; setOnCheckedChangeListener { _, on -> checked[i] = on } }
            row.addView(ImageView(this).apply { setImageDrawable(info.loadIcon(manager)) }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(12) })
            row.addView(label(info.loadLabel(manager).toString(), 15f, DARK), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(box)
            Triple(row, info.loadLabel(manager).toString().lowercase(), box)
        }
        entries.forEach { rows.addView(it.first) }
        search.addTextChangedListener(onChange { text ->
            val q = text.lowercase()
            entries.forEach { (row, name, _) -> row.visibility = if (q.isEmpty() || q in name) View.VISIBLE else View.GONE }
        })
        val content = column().apply { setPadding(dp(20), dp(8), dp(20), 0); addView(search); addView(rows) }

        val d = AlertDialog.Builder(this).setTitle("VPN só nestas apps (nenhuma = todo o sistema)")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar", null)
            .show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            store.apps = apps.filterIndexed { i, _ -> checked[i] }.map { it.packageName }.toSet()
            d.dismiss()
        }
    }

    private fun check(row: LinearLayout, on: Boolean) { (row.getChildAt(2) as CheckBox).isChecked = on }

    private fun onChange(run: (String) -> Unit) = object : android.text.TextWatcher {
        override fun afterTextChanged(s: android.text.Editable?) = run(s.toString())
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    }

    private fun open(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Não tens essa app instalada", Toast.LENGTH_LONG).show()
        }
    }

    private fun about() {
        val body = column().apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(label("Sampaio VPN Fast", 17f, DARK).apply { paint.isFakeBoldText = true })
            addView(label("Criado por Eliote Gaspar Sampaio.", 14f, GREY).apply { setPadding(0, dp(4), 0, dp(16)) })
            addView(Button(this@MainActivity).apply {
                text = "Contactar via WhatsApp"; isAllCaps = false
                setOnClickListener { open("https://wa.me/$DEVELOPER_WHATSAPP") }
            })
            if (DEVELOPER_TELEGRAM.isNotEmpty()) addView(Button(this@MainActivity).apply {
                text = "Contactar via Telegram"; isAllCaps = false
                setOnClickListener { open("https://t.me/$DEVELOPER_TELEGRAM") }
            })
        }
        AlertDialog.Builder(this).setTitle("Sobre")
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Fechar", null).show()
    }

    private fun toggle() {
        if (SampaioVpnService.state != State.OFF) {
            startService(Intent(this, SampaioVpnService::class.java).setAction(SampaioVpnService.STOP))
            return
        }
        if (store.selected() == null) {
            SampaioVpnService.error = "escolhe um servidor"
            return
        }
        val permission = VpnService.prepare(this)
        if (permission != null) startActivityForResult(permission, 1) else connect()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1 && resultCode == RESULT_OK) connect()
        val uri = data?.data
        if (requestCode == 3 && resultCode == RESULT_OK && uri != null) {
            runCatching {
                contentResolver.openInputStream(uri)!!.use { stream ->
                    val buffer = CharArray(20_000)
                    val count = stream.reader().read(buffer)
                    fileTarget?.setText(String(buffer, 0, maxOf(count, 0)))
                }
            }.onFailure { SampaioVpnService.error = "não foi possível ler o ficheiro" }
        }
    }

    private fun connect() {
        startForegroundService(Intent(this, SampaioVpnService::class.java))
    }
}
