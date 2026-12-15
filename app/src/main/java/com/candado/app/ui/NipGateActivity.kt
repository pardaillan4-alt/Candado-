package com.candado.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.candado.app.core.NipLock
import com.candado.app.data.Store

/** Pide el NIP para abrir una app bloqueada con NIP. */
class NipGateActivity : ComponentActivity() {
    private var pkg by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        pkg = intent.getStringExtra("pkg") ?: ""
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { home() }
        })
        setContent { CandadoTheme { Gate() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pkg = intent.getStringExtra("pkg") ?: pkg
    }

    private fun home() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    @Composable
    private fun Gate() {
        val label = remember(pkg) {
            try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg }
        }
        var nip by remember(pkg) { mutableStateOf("") }
        var msg by remember(pkg) { mutableStateOf<String?>(null) }

        fun intentar() {
            val espera = NipLock.esperaMs()
            when {
                espera > 0 -> msg = "Demasiados intentos. Espera ${fmtRemaining(espera)}."
                NipLock.verificar(nip) -> {
                    NipLock.abrir(pkg)
                    packageManager.getLaunchIntentForPackage(pkg)?.let {
                        startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    finish()
                }
                else -> { msg = "NIP incorrecto."; nip = "" }
            }
        }

        Column(
            Modifier.fillMaxSize().background(Teal).systemBarsPadding().imePadding().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("🔐", fontSize = 64.sp)
            Spacer(Modifier.height(8.dp))
            Text("$label necesita NIP", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(
                nip, { v -> nip = v.filter(Char::isDigit).take(8) },
                label = { Text("NIP", color = Color.White.copy(alpha = 0.8f)) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = Gold, unfocusedBorderColor = Color.White.copy(alpha = 0.6f), cursorColor = Gold
                ),
                modifier = Modifier.fillMaxWidth()
            )
            msg?.let { Text(it, color = Gold, modifier = Modifier.padding(top = 8.dp)) }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { intentar() }, enabled = nip.length >= 4, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Teal)
            ) { Text("Abrir") }
            TextButton(onClick = { home() }) { Text("Cancelar", color = Color.White) }
        }
    }
}
