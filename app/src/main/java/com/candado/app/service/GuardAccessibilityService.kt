package com.candado.app.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.candado.app.core.Guard
import com.candado.app.core.OwnerPolicies
import com.candado.app.core.TrustedClock
import com.candado.app.data.Store
import com.candado.app.ui.BlockedActivity
import com.candado.app.ui.VpnConsentActivity
import java.text.Normalizer

/** El "vigilante": ve qué app/pantalla se abre y cierra lo que esté bloqueado. */
class GuardAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var running = false
            private set

        private val SETTINGS_PKGS = setOf(
            "com.android.settings", "com.samsung.android.settings", "com.android.packageinstaller",
            "com.google.android.packageinstaller", "com.samsung.android.packageinstaller",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.vpndialogs", "com.miui.securitycenter", "com.miui.securitycore",
            "com.coloros.safecenter", "com.oplus.safecenter", "com.huawei.systemmanager",
            "com.samsung.android.lool", "com.samsung.android.sm.devicesecurity",
            "com.motorola.settings", "com.oneplus.security", "com.transsion.phonemaster",
            "com.android.vending", "com.google.android.gms", "com.samsung.android.app.galaxyfinder"
        )

        // Frases sin acentos y en minúsculas (el texto de pantalla se normaliza igual).
        private val DNS_VPN_RULES = listOf(
            "dns privado", "dns privada", "private dns", "proveedor de dns", "dns provider",
            "vpn siempre activa", "always-on vpn", "always on vpn", "bloquear conexiones sin vpn",
            "block connections without vpn", "agregar vpn", "anadir vpn", "add vpn", "perfil de vpn", "vpn profile"
        )
        private val VPN_DIALOG_RULES = listOf(
            "solicitud de conexion", "connection request", "configurar una conexion vpn",
            "set up a vpn connection", "desconectar", "disconnect"
        )
        private val CRITICAL_RULES = listOf(
            "fecha y hora", "date & time", "date and time", "zona horaria", "time zone",
            "restablecer datos de fabrica", "restablecer valores de fabrica", "factory data reset", "factory reset",
            "borrar todos los datos", "erase all data", "opciones de desarrollador", "opciones para desarrolladores",
            "developer options", "depuracion usb", "usb debugging", "depuracion inalambrica", "wireless debugging",
            "agregar usuario", "add user", "espacio privado", "private space", "second space", "segundo espacio",
            "carpeta segura", "secure folder", "app clonada", "dual app", "aplicaciones duales"
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastScan = 0L
    private var lastKick = 0L
    private var lastPkg = ""
    @Volatile private var fgPkg = ""
    @Volatile private var webHost = ""
    private var lastWebTick = 0L
    private var lastUrlScan = 0L

    private val URL_IDS = listOf("url_bar", "url_field", "location_bar_edit_text", "mozac_browser_toolbar_url_view", "url", "search_box_text", "address_bar_edit_text")

    /** Lee la dirección de la barra del navegador y devuelve el dominio (ej. m.youtube.com). */
    /** Dirección completa de la barra del navegador (sin https://), o "". */
    private fun leerUrl(pkg: String): String {
        val root = rootInActiveWindow ?: return ""
        for (id in URL_IDS) {
            val n = try { root.findAccessibilityNodeInfosByViewId("$pkg:id/$id") } catch (e: Exception) { null }
            val t = n?.firstOrNull()?.text?.toString()?.trim()?.lowercase()
            if (!t.isNullOrEmpty() && t.contains('.')) return t.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        }
        return ""
    }

    // ---- Reels de Facebook ----
    private val FB_APPS = setOf("com.facebook.katana", "com.facebook.lite")
    private val REEL_SENALES = listOf("audio original", "original audio", "usar audio", "use audio", "usar este audio", "remix", "crear reel", "create reel")
    private var ultimoReel = 0L
    private var ultimoScanReel = 0L

    /** ¿La pantalla actual de Facebook es el visor o la pestaña de Reels? */
    private fun pantallaDeReels(): Boolean {
        val root = rootInActiveWindow ?: return false
        var reelPalabra = false
        var senal = false
        var pestanaReels = false
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 30 || (pestanaReels) || (reelPalabra && senal)) return
            val t = (n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")
            val low = norm(t)
            if (low.contains("reel")) {
                reelPalabra = true
                // Pestaña "Reels" / "Video" seleccionada en la barra de Facebook.
                if (n.isSelected && low.trim().length < 40) pestanaReels = true
            }
            if (REEL_SENALES.any { low.contains(it) }) senal = true
            for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
        }
        walk(root, 0)
        return pestanaReels || (reelPalabra && senal)
    }

    private fun sacarDeReels(dondeHome: Boolean) {
        val t = SystemClock.uptimeMillis()
        if (t - ultimoReel < 1500) return
        ultimoReel = t
        performGlobalAction(GLOBAL_ACTION_BACK)
        if (dondeHome) performGlobalAction(GLOBAL_ACTION_HOME)
        handler.post { android.widget.Toast.makeText(this, "🔒 Reels bloqueados por Candado", android.widget.Toast.LENGTH_SHORT).show() }
    }

    /** Revisa Facebook (app o web) y saca de los Reels. Devuelve true si actuó. */
    private fun revisarReels(pkg: String): Boolean {
        if (!Store.blockReels || Guard.paused(com.candado.app.data.Target.APPS)) return false
        val t = SystemClock.uptimeMillis()
        if (t - ultimoScanReel < 700) return false
        ultimoScanReel = t
        if (pkg in FB_APPS) {
            if (pantallaDeReels()) { sacarDeReels(false); return true }
        } else if (pkg in com.candado.app.core.Limits.NAVEGADORES) {
            val u = leerUrl(pkg)
            val host = u.substringBefore('/')
            val path = "/" + u.substringAfter('/', "")
            if ((host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch") &&
                (path.startsWith("/reel") || path.startsWith("/watch") || host == "fb.watch")) {
                sacarDeReels(false); return true
            }
        }
        return false
    }

    /** Revisa cada 2 s: Facebook cambia a /reel/ sin recargar y el video no genera eventos. */
    private val reelsTick = object : Runnable {
        override fun run() {
            try {
                val p = fgPkg
                val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
                if (Store.blockReels && pm.isInteractive && (p in FB_APPS || p in com.candado.app.core.Limits.NAVEGADORES)) {
                    ultimoScanReel = 0
                    revisarReels(p)
                }
            } catch (_: Exception) {}
            handler.postDelayed(this, 2_000)
        }
    }

    private fun leerHost(pkg: String): String {
        val root = rootInActiveWindow ?: return ""
        for (id in URL_IDS) {
            val n = try { root.findAccessibilityNodeInfosByViewId("$pkg:id/$id") } catch (e: Exception) { null }
            val t = n?.firstOrNull()?.text?.toString()?.trim()?.lowercase()
            if (!t.isNullOrEmpty()) {
                val h = t.removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore('?').substringBefore(' ')
                if (h.contains('.')) return h.removePrefix("www.")
            }
        }
        return ""
    }

    /** Suma el tiempo que el navegador estuvo en un sitio limitado y lo cierra si ya se agotó. */
    private fun revisarWeb() {
        val now = SystemClock.elapsedRealtime()
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        val host = webHost
        if (host.isNotEmpty() && fgPkg in com.candado.app.core.Limits.NAVEGADORES && pm.isInteractive && lastWebTick > 0) {
            com.candado.app.core.Limits.sumarWeb(host, (now - lastWebTick).coerceAtMost(15_000))
        }
        lastWebTick = now
        if (host.isNotEmpty() && fgPkg in com.candado.app.core.Limits.NAVEGADORES &&
            com.candado.app.core.Limits.sitioExcedido(this, host) != null) {
            kick("limite_web", host, goBack = true)
        }
    }

    /** Revisa cada 10 s si la app abierta ya agotó su tiempo. */
    private val limitTick = object : Runnable {
        override fun run() {
            try {
                revisarWeb()
                val p = fgPkg
                if (p.isNotEmpty() && p != packageName && com.candado.app.core.Limits.excedido(this@GuardAccessibilityService, p) != null) {
                    kick("limite", p, goBack = false)
                }
            } catch (_: Exception) {}
            handler.postDelayed(this, 10_000)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            try {
                Guard.cleanupExpired()
                val antes = com.candado.app.core.Routine.sesion()
                com.candado.app.core.Routine.revisarAutomaticas()
                if (antes == null && com.candado.app.core.Routine.sesion() != null) {
                    startActivity(Intent(this@GuardAccessibilityService, com.candado.app.ui.FocusActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                TrustedClock.syncAsync()
                ensureVpn()
                OwnerPolicies.apply(this@GuardAccessibilityService)
            } catch (_: Exception) {}
            handler.postDelayed(this, 20_000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Store.init(this)
        running = true
        handler.post(tick)
        handler.postDelayed(limitTick, 10_000)
        handler.postDelayed(reelsTick, 2_000)
        try { registerReceiver(screenOff, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF)) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(tick)
        handler.removeCallbacks(limitTick)
        handler.removeCallbacks(reelsTick)
        try { unregisterReceiver(screenOff) } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onInterrupt() {}

    private var lastVpnAsk = 0L
    private fun ensureVpn() {
        if (!Guard.filterActive() || FilterVpnService.running) return
        if (VpnService.prepare(this) == null) {
            FilterVpnService.start(this)
        } else if (SystemClock.elapsedRealtime() - lastVpnAsk > 60_000) {
            lastVpnAsk = SystemClock.elapsedRealtime()
            startActivity(Intent(this, VpnConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        e ?: return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return

        // Rutina: durante una actividad solo se permiten urgencias y las apps elegidas.
        com.candado.app.core.Routine.sesion()?.let { ses ->
            if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !isKeyboard(pkg) &&
                pkg !in com.candado.app.core.Routine.permitidas(this, ses)) {
                val t = SystemClock.uptimeMillis()
                if (t - lastKick > 600) {
                    lastKick = t
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    startActivity(Intent(this, com.candado.app.ui.FocusActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                }
                return
            }
        }

        if (pkg in com.candado.app.core.Limits.NAVEGADORES && com.candado.app.core.Limits.lista().any { it.sitios.isNotEmpty() }) {
            val t = SystemClock.uptimeMillis()
            if (t - lastUrlScan > 1000 || e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                lastUrlScan = t
                fgPkg = pkg
                val h = leerHost(pkg)
                if (h != webHost) { revisarWeb(); webHost = h }
                if (h.isNotEmpty() && com.candado.app.core.Limits.sitioExcedido(this, h) != null) { kick("limite_web", h, goBack = true); return }
            }
        }

        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !isKeyboard(pkg) && pkg != "com.android.systemui") {
            if (pkg !in com.candado.app.core.Limits.NAVEGADORES) webHost = ""
            fgPkg = pkg
            if (com.candado.app.core.Limits.excedido(this, pkg) != null) { kick("limite", pkg, goBack = false); return }
        }

        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && Guard.appBlocked(pkg)) {
            kick("app", pkg, goBack = false)
            return
        }

        if (revisarReels(pkg)) return

        // Apps con NIP (para los hijos).
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (com.candado.app.core.NipLock.bloqueada(pkg)) {
                val t = SystemClock.uptimeMillis()
                if (t - lastKick > 600) {
                    lastKick = t
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    startActivity(Intent(this, com.candado.app.ui.NipGateActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("pkg", pkg))
                }
                return
            }
            // Al pasar a otra app normal (o al inicio), las apps con NIP se vuelven a cerrar.
            if (pkg !in com.candado.app.core.NipLock.apps && esAppDeUsuario(pkg)) com.candado.app.core.NipLock.cerrarPorCambio()
        }

        val isSettings = pkg in SETTINGS_PKGS
        val needSettings = isSettings && (Guard.dnsVpnGuardActive() || Guard.settingsGuardActive())
        val needWords = !isSettings && Guard.keywordsActive() && !isKeyboard(pkg)
        if (!needSettings && !needWords) return

        val t = SystemClock.uptimeMillis()
        val minGap = if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) 0 else if (needSettings) 250 else 700
        if (pkg == lastPkg && t - lastScan < minGap) return
        lastScan = t; lastPkg = pkg

        val root = rootInActiveWindow ?: return
        val text = norm(collect(root))

        if (needSettings) {
            val appName = "candado"
            val hit = when {
                Guard.dnsVpnGuardActive() && pkg == "com.android.vpndialogs" && VPN_DIALOG_RULES.any { it in text } -> "VPN"
                Guard.dnsVpnGuardActive() && DNS_VPN_RULES.any { it in text } -> "DNS / VPN"
                Guard.settingsGuardActive() && (appName in text || CRITICAL_RULES.any { it in text }) -> "Ajustes críticos"
                Guard.dnsVpnGuardActive() && pkg == "com.android.vpndialogs" && appName in text -> "VPN"
                else -> null
            }
            if (hit != null) kick("ajustes", hit, goBack = true)
        } else if (needWords) {
            val kw = Store.keywords.map { norm(it) }.firstOrNull { it.isNotBlank() && containsWord(text, it) }
            if (kw != null) kick("palabra", kw, goBack = true)
        }
    }

    private val launchCache = HashMap<String, Boolean>()
    private var homePkg: String? = null

    /** Apps con ícono o el inicio: las que el usuario abre a propósito (no diálogos del sistema). */
    private fun esAppDeUsuario(pkg: String): Boolean {
        if (homePkg == null) homePkg = try {
            packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        } catch (e: Exception) { null }
        if (pkg == homePkg) return true
        return launchCache.getOrPut(pkg) { packageManager.getLaunchIntentForPackage(pkg) != null }
    }

    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) { com.candado.app.core.NipLock.cerrarTodas() }
    }

    private fun isKeyboard(pkg: String) = pkg.contains("inputmethod") || pkg.contains("keyboard") || pkg.contains("honeyboard")

    private fun containsWord(text: String, w: String): Boolean {
        var idx = text.indexOf(w)
        while (idx >= 0) {
            val before = if (idx == 0) ' ' else text[idx - 1]
            if (!before.isLetterOrDigit()) return true
            idx = text.indexOf(w, idx + 1)
        }
        return false
    }

    private fun kick(tipo: String, detalle: String, goBack: Boolean) {
        val t = SystemClock.uptimeMillis()
        if (t - lastKick < 600) return
        lastKick = t
        if (goBack) performGlobalAction(GLOBAL_ACTION_BACK)
        performGlobalAction(GLOBAL_ACTION_HOME)
        startActivity(
            Intent(this, BlockedActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("tipo", tipo).putExtra("detalle", detalle)
        )
    }

    private fun collect(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 30 || sb.length > 8000) return
            n.text?.let { sb.append(it).append(' ') }
            n.contentDescription?.let { sb.append(it).append(' ') }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return sb.toString()
    }

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
}
