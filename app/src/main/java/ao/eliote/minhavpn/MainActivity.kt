package ao.eliote.minhavpn

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.util.concurrent.Executors

/** Mantém o túnel vivo mesmo que o ecrã seja recriado. */
object Vpn : Tunnel {
    private var backend: GoBackend? = null
    val worker = Executors.newSingleThreadExecutor()
    @Volatile var state = Tunnel.State.DOWN

    override fun getName() = "minhavpn"
    override fun onStateChange(newState: Tunnel.State) { state = newState }

    fun backend(context: Context): GoBackend =
        backend ?: GoBackend(context.applicationContext).also { backend = it }
}

class MainActivity : Activity() {
    private lateinit var configInput: EditText
    private lateinit var button: Button
    private lateinit var status: TextView
    private val prefs by lazy { getSharedPreferences("vpn", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = TextView(this).apply { textSize = 22f; gravity = Gravity.CENTER }
        configInput = EditText(this).apply {
            hint = "Cola aqui a configuração WireGuard"
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(prefs.getString("config", ""))
        }
        button = Button(this).apply { setOnClickListener { toggle() } }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(40, 40, 40, 40)
            addView(status)
            addView(configInput, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(button)
        })
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val up = Vpn.state == Tunnel.State.UP
        status.text = if (up) "Ligado" else "Desligado"
        button.text = if (up) "Desligar" else "Ligar"
        button.isEnabled = true
    }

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
        if (requestCode == 1 && resultCode == RESULT_OK) connect()
    }

    private fun connect() {
        val text = configInput.text.toString().trim()
        val config = try {
            Config.parse(text.byteInputStream())
        } catch (e: Exception) {
            status.text = "Configuração inválida: ${e.message ?: e.javaClass.simpleName}"
            return
        }
        prefs.edit().putString("config", text).apply()
        change(Tunnel.State.UP, config)
    }

    private fun change(target: Tunnel.State, config: Config?) {
        button.isEnabled = false
        status.text = "Aguarda..."
        val app = applicationContext
        Vpn.worker.execute {
            val error = try {
                Vpn.state = Vpn.backend(app).setState(Vpn, target, config)
                null
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            runOnUiThread {
                refresh()
                if (error != null) status.text = "Erro: $error"
            }
        }
    }
}
