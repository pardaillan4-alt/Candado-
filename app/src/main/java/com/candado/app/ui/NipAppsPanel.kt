package com.candado.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.candado.app.core.NipLock
import com.candado.app.data.Store

/** Apps con NIP (para los hijos): tú las abres con tu NIP; no usan candado. */
@Composable
fun NipAppsPanel(apps: List<AppItem>?) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val rev = Store.rev.intValue
    var sesion by remember { mutableStateOf(false) }
    var cambiando by remember { mutableStateOf(false) }

    if (!NipLock.tieneNip() || cambiando) {
        NuevoNip(cambiando, onListo = { cambiando = false; sesion = true })
        return
    }

    if (!sesion) {
        var nip by remember { mutableStateOf("") }
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Hint("Escribe tu NIP para ver y cambiar las apps protegidas con NIP.")
            NipField(nip, { nip = it }, "Tu NIP")
            Button(onClick = {
                val espera = NipLock.esperaMs()
                when {
                    espera > 0 -> toast(ctx, "Demasiados intentos. Espera ${fmtRemaining(espera)}.")
                    NipLock.verificar(nip) -> sesion = true
                    else -> { toast(ctx, "NIP incorrecto."); nip = "" }
                }
            }, enabled = nip.length >= 4) { Text("Entrar") }
        }
        return
    }

    var query by remember { mutableStateOf("") }
    val elegidas = NipLock.apps
    Column(Modifier.fillMaxSize()) {
        Hint("Marca las apps que tus hijos no deben abrir. Tú las abres escribiendo tu NIP; se vuelven a cerrar al salir de la app o apagar la pantalla.")
        Hint("Consejo: marca también Ajustes y Play Store, para que no puedan apagar Candado ni instalar apps nuevas.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { cambiando = true }) { Text("Cambiar NIP") }
            TextButton(onClick = { sesion = false }) { Text("Cerrar") }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Buscar app") })
        Text("Protegidas con NIP: ${elegidas.size}", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 6.dp))
        if (apps == null) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            val shown = apps.filter { !it.label.endsWith("no instalada") && (query.isBlank() || it.label.contains(query, true)) }
                .sortedByDescending { it.pkg in elegidas }
            LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it.pkg }) { app ->
                    val on = app.pkg in elegidas
                    fun toggle() { NipLock.apps = if (on) NipLock.apps - app.pkg else NipLock.apps + app.pkg }
                    Row(
                        Modifier.fillMaxWidth().clickable { toggle() }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (app.icon != null) Image(app.icon, null, Modifier.size(36.dp)) else Spacer(Modifier.size(36.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(app.label, Modifier.weight(1f))
                        Checkbox(checked = on, onCheckedChange = { toggle() })
                    }
                }
            }
        }
    }
}

@Composable
private fun NuevoNip(cambiando: Boolean, onListo: () -> Unit) {
    val ctx = LocalContext.current
    var actual by remember { mutableStateOf("") }
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(if (cambiando) "Cambiar NIP" else "Crea tu NIP para las apps de tus hijos", fontWeight = FontWeight.Bold)
        Hint("Es distinto a los candados: este NIP lo usas tú para abrir las apps cuando quieras. Que tus hijos no lo vean.")
        if (cambiando) NipField(actual, { actual = it }, "NIP actual")
        NipField(a, { a = it }, "NIP nuevo (4 a 8 dígitos)")
        NipField(b, { b = it }, "Repite el NIP nuevo")
        Button(onClick = {
            when {
                cambiando && !NipLock.verificar(actual) -> toast(ctx, "El NIP actual no es correcto.")
                a.length < 4 || a != b -> toast(ctx, "El NIP debe tener 4 a 8 dígitos y coincidir.")
                else -> { NipLock.ponerNip(a); toast(ctx, "NIP guardado"); onListo() }
            }
        }) { Text("Guardar NIP") }
        if (cambiando) TextButton(onClick = onListo) { Text("Cancelar") }
    }
}

@Composable
private fun NipField(v: String, on: (String) -> Unit, label: String) {
    OutlinedTextField(
        v, { x -> on(x.filter(Char::isDigit).take(8)) }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(label) }, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
    )
}
