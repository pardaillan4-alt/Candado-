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
    var olvidado by remember { mutableStateOf(false) }
    var recuperado by remember { mutableStateOf(false) }
    var mostrarRecuperacion by remember { mutableStateOf(false) }

    if (mostrarRecuperacion) {
        CodigoRecuperacion(onListo = { mostrarRecuperacion = false; sesion = true })
        return
    }
    if (!NipLock.tieneNip() || cambiando || recuperado) {
        val primera = !NipLock.tieneNip() || recuperado
        NuevoNip(cambiando && !recuperado, onListo = {
            cambiando = false; recuperado = false
            if (primera) mostrarRecuperacion = true else sesion = true
        })
        return
    }
    if (olvidado) {
        var cod by remember { mutableStateOf("") }
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text("Olvidé mi NIP", fontWeight = FontWeight.Bold)
            Hint("Busca en tu correo el mensaje \"Candado: código de recuperación\" y escribe el código (ej. ABCD-EFGH-JKLM).")
            OutlinedTextField(cod, { cod = it.take(20) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Código de recuperación") })
            Row {
                Button(onClick = {
                    val espera = NipLock.esperaMs()
                    when {
                        espera > 0 -> toast(ctx, "Demasiados intentos. Espera ${fmtRemaining(espera)}.")
                        NipLock.verificarRecuperacion(cod) -> { olvidado = false; recuperado = true; toast(ctx, "Código correcto: crea tu NIP nuevo.") }
                        else -> toast(ctx, "Código incorrecto.")
                    }
                }) { Text("Verificar") }
                TextButton(onClick = { olvidado = false }) { Text("Cancelar") }
            }
            if (!NipLock.tieneRecuperacion()) Hint("Este celular no tiene código de recuperación guardado. Si no lo tienes, no hay forma de cambiar el NIP.", Danger)
        }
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
            TextButton(onClick = { olvidado = true }) { Text("Olvidé mi NIP") }
        }
        return
    }

    var query by remember { mutableStateOf("") }
    val elegidas = NipLock.apps
    Column(Modifier.fillMaxSize()) {
        Hint("Marca las apps que tus hijos no deben abrir. Tú las abres escribiendo tu NIP; se vuelven a cerrar al salir de la app o apagar la pantalla.")
        if (!NipLock.tieneRecuperacion()) Hint("⚠️ No tienes código de recuperación: si olvidas el NIP no podrás cambiarlo. Toca \"Código de recuperación\".", Danger)
        Hint("Consejo: marca también Ajustes y Play Store, para que no puedan apagar Candado ni instalar apps nuevas.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { cambiando = true }) { Text("Cambiar NIP") }
            TextButton(onClick = { mostrarRecuperacion = true }) { Text("Código de recuperación") }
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


@Composable
private fun CodigoRecuperacion(onListo: () -> Unit) {
    val ctx = LocalContext.current
    var correo by remember { mutableStateOf(NipLock.correo) }
    var codigo by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text("Código de recuperación", fontWeight = FontWeight.Bold)
        Hint("Sirve para poner un NIP nuevo si olvidas el tuyo. Mándatelo a tu correo y guárdalo. Cada vez que generas uno nuevo, el anterior deja de servir, y solo se puede usar una vez.")
        OutlinedTextField(
            correo, { correo = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Tu correo") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
        )
        Button(onClick = {
            if (!correo.contains('@') || !correo.contains('.')) toast(ctx, "Escribe un correo válido.")
            else {
            NipLock.correo = correo
            val c = NipLock.nuevoCodigoRecuperacion()
            codigo = c
            val i = android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:"))
                .putExtra(android.content.Intent.EXTRA_EMAIL, arrayOf(correo))
                .putExtra(android.content.Intent.EXTRA_SUBJECT, "Candado: código de recuperación")
                .putExtra(android.content.Intent.EXTRA_TEXT,
                    "Tu código de recuperación del NIP de Candado es:\n\n$c\n\n" +
                    "Si olvidas tu NIP: abre Candado > Apps > Con NIP > Olvidé mi NIP y escribe este código.\n" +
                    "Solo sirve una vez. No lo compartas.")
            try { ctx.startActivity(android.content.Intent.createChooser(i, "Enviar con…")) }
            catch (e: Exception) { toast(ctx, "No hay app de correo. Anota el código en papel.") }
            }
        }) { Text("Generar y enviar a mi correo") }
        codigo?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall)
            Hint("En tu app de correo toca ENVIAR. Si no se abrió, anota este código en papel. Después borra el correo de \"Enviados\" si tus hijos usan este celular.", Danger)
        }
        TextButton(onClick = onListo) { Text(if (codigo == null) "Ahora no" else "Listo, ya lo envié") }
    }
}
