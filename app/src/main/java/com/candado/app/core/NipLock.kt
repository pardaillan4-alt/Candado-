package com.candado.app.core

import com.candado.app.data.Store

/**
 * Bloqueo con NIP (para los hijos): independiente de los candados.
 * Tú las abres con tu NIP cuando quieras; se vuelven a cerrar al salir de la app o apagar la pantalla.
 */
object NipLock {
    private val abiertas = HashSet<String>()

    var apps: Set<String>
        get() = Store.prefs.getStringSet("nip_apps", emptySet())!!.toSet()
        set(v) { Store.prefs.edit().putStringSet("nip_apps", HashSet(v)).apply(); Store.rev.intValue = Store.rev.intValue + 1 }

    fun tieneNip() = Store.prefs.getString("nip_hash", null) != null

    fun ponerNip(nip: String) {
        val salt = Crypto.newSalt()
        Store.prefs.edit().putString("nip_salt", salt).putString("nip_hash", Crypto.hash(nip, salt))
            .putInt("nip_fails", 0).apply()
        Store.rev.intValue = Store.rev.intValue + 1
    }

    /** Espera obligatoria tras 5 intentos fallidos (sube con cada error, hasta 30 min). */
    fun esperaMs(): Long {
        val f = Store.prefs.getInt("nip_fails", 0)
        if (f < 5) return 0
        val wait = (30_000L shl (f - 5).coerceAtMost(6)).coerceAtMost(30 * 60_000L)
        return (Store.prefs.getLong("nip_last_fail", 0) + wait - Guard.now()).coerceAtLeast(0)
    }

    fun verificar(nip: String): Boolean {
        if (esperaMs() > 0) return false
        val ok = Crypto.verify(nip, Store.prefs.getString("nip_salt", "") ?: "", Store.prefs.getString("nip_hash", null))
        val e = Store.prefs.edit()
        if (ok) e.putInt("nip_fails", 0) else e.putInt("nip_fails", Store.prefs.getInt("nip_fails", 0) + 1).putLong("nip_last_fail", Guard.now())
        e.apply()
        return ok
    }

    // ---- Código de recuperación (se manda por correo a uno mismo) ----
    private const val ALFABETO = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    private fun normalizar(c: String) = c.uppercase().filter { it.isLetterOrDigit() }

    fun tieneRecuperacion() = Store.prefs.getString("nip_rec_hash", null) != null

    var correo: String
        get() = Store.prefs.getString("nip_correo", "") ?: ""
        set(v) { Store.prefs.edit().putString("nip_correo", v).apply() }

    /** Genera un código nuevo (el anterior deja de servir) y lo devuelve para mandarlo por correo. */
    fun nuevoCodigoRecuperacion(): String {
        val rnd = java.security.SecureRandom()
        val raw = (1..12).map { ALFABETO[rnd.nextInt(ALFABETO.length)] }.joinToString("")
        val salt = Crypto.newSalt()
        Store.prefs.edit().putString("nip_rec_salt", salt).putString("nip_rec_hash", Crypto.hash(raw, salt)).apply()
        return raw.chunked(4).joinToString("-")
    }

    /** Usa las mismas esperas que el NIP para que no se pueda adivinar. */
    fun verificarRecuperacion(codigo: String): Boolean {
        if (esperaMs() > 0) return false
        val ok = Crypto.verify(normalizar(codigo), Store.prefs.getString("nip_rec_salt", "") ?: "", Store.prefs.getString("nip_rec_hash", null))
        val e = Store.prefs.edit()
        if (ok) e.putInt("nip_fails", 0).remove("nip_rec_hash") // un solo uso
        else e.putInt("nip_fails", Store.prefs.getInt("nip_fails", 0) + 1).putLong("nip_last_fail", Guard.now())
        e.apply()
        return ok
    }

    @Volatile private var ultimaApertura = 0L

    @Synchronized fun abrir(pkg: String) { abiertas += pkg; ultimaApertura = android.os.SystemClock.uptimeMillis() }
    @Synchronized fun cerrarTodas() { abiertas.clear() }

    /** Al cambiar de app. Se ignora unos segundos después de abrir, mientras la app termina de aparecer. */
    @Synchronized fun cerrarPorCambio() {
        if (android.os.SystemClock.uptimeMillis() - ultimaApertura > 3000) abiertas.clear()
    }
    @Synchronized fun bloqueada(pkg: String) = tieneNip() && pkg in apps && pkg !in abiertas
}
