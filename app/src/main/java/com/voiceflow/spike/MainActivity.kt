package com.voiceflow.spike

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

private val Bg = Color(0xFF0B1220)
private val Panel = Color(0xFF111827)
private val Accent = Color(0xFF38BDF8)
private val TextMain = Color(0xFFE2E8F0)
private val TextMuted = Color(0xFF94A3B8)
private val OkColor = Color(0xFF22C55E)
private val ErrColor = Color(0xFFEF4444)
private val WarnColor = Color(0xFFF59E0B)

class MainActivity : ComponentActivity() {

    private val refreshTick = mutableIntStateOf(0)
    private val testHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            VoiceFlowTheme {
                VoiceFlowScreen(tick = refreshTick.intValue)
            }
        }
        handleDebugIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDebugIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshTick.intValue++
    }

    /**
     * Gancho solo para builds debug: permite lanzar benchmark/inserción desde adb
     * sin tocar la UI. En release se ignora.
     */
    private fun handleDebugIntent(intent: Intent?) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val cmd = intent?.getStringExtra("vf_cmd") ?: return
        val text = intent.getStringExtra("vf_text") ?: "Texto insertado por VoiceFlow"
        intent.getStringExtra("vf_mode")?.let {
            Prefs.setInsertMode(this, it)
            SpikeLog.log("vf_mode=$it")
        }
        testHandler.postDelayed({
            val service = VoiceFlowAccessibilityService.instance
            if (service == null) {
                SpikeLog.log("vf_cmd=$cmd: el servicio de accesibilidad no está activo")
                return@postDelayed
            }
            when (cmd) {
                "benchmark" -> {
                    SpikeLog.log("vf_cmd=benchmark")
                    service.runBenchmark()
                }
                "insert" -> {
                    SpikeLog.log("vf_cmd=insert (${text.length} chars)")
                    service.insertTestText(text)
                }
                "dictate" -> {
                    SpikeLog.log("vf_cmd=dictate (WAV simulado)")
                    service.runSimulatedDictation()
                }
                "ai_test" -> {
                    SpikeLog.log("vf_cmd=ai_test")
                    service.runAiTest()
                }
                else -> SpikeLog.log("vf_cmd desconocido: $cmd")
            }
        }, 1_200)
    }
}

@Composable
private fun VoiceFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Color(0xFF04121F),
            background = Bg,
            onBackground = TextMain,
            surface = Panel,
            onSurface = TextMain,
            surfaceVariant = Color(0xFF1E293B),
            onSurfaceVariant = TextMuted,
            error = ErrColor,
        ),
        content = content,
    )
}

@Composable
private fun VoiceFlowScreen(tick: Int) {
    val context = LocalContext.current
    val logs by SpikeLog.lines.collectAsState()
    var permTick by remember { mutableIntStateOf(0) }

    val accessibilityEnabled = remember(tick) { isAccessibilityEnabled(context) }
    val serviceRunning = remember(tick) { VoiceFlowAccessibilityService.instance != null }

    LaunchedEffect(accessibilityEnabled) {
        if (accessibilityEnabled) AccessibilityReminder.cancel(context)
    }
    val micGranted = remember(tick, permTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    val notificationsGranted = remember(tick, permTick) {
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    var language by remember { mutableStateOf(Prefs.language(context)) }
    var insertMode by remember { mutableStateOf(Prefs.insertMode(context)) }
    var aiEnabled by remember { mutableStateOf(Prefs.aiEnabled(context)) }
    var aiProvider by remember { mutableStateOf(Prefs.aiProvider(context)) }
    var aiModel by remember { mutableStateOf(Prefs.aiModel(context)) }
    var aiEndpoint by remember { mutableStateOf(Prefs.aiEndpoint(context)) }
    var apiKeyInput by remember { mutableStateOf("") }
    var keyVersion by remember { mutableIntStateOf(0) }
    var modelOptions by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelDialogVisible by remember { mutableStateOf(false) }
    var modelDialogError by remember { mutableStateOf<String?>(null) }
    var listingModels by remember { mutableStateOf(false) }
    var providerGuideVisible by remember { mutableStateOf(false) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val providerPreset = AiProviders.byId(aiProvider)
    val hasAiKey = remember(tick, keyVersion, aiProvider) { SecureStore.hasKey(context) }
    var testField by remember {
        mutableStateOf(TextFieldValue("El veloz murciélago hindú comía feliz cardillo y kiwi."))
    }
    var passwordField by remember { mutableStateOf("secreto123") }

    val saveAi = {
        Prefs.setAiProvider(context, aiProvider)
        Prefs.setAiModel(context, aiModel)
        Prefs.setAiEndpoint(context, aiEndpoint)
        if (apiKeyInput.isNotBlank()) {
            if (SecureStore.save(context, apiKeyInput, aiProvider)) {
                apiKeyInput = ""
                keyVersion++
            }
        }
        Unit
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        SpikeLog.log(if (granted) "Permiso de micrófono concedido" else "Permiso de micrófono DENEGADO")
        permTick++
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        SpikeLog.log(if (granted) "Permiso de notificaciones concedido" else "Permiso de notificaciones denegado")
        permTick++
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "VoiceFlow Spike",
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = TextMain,
            )
            Text(
                "Prueba Android: burbuja de accesibilidad, ASR local con Whisper int8 e inserción directa. " +
                    "Sin teclado, sin SYSTEM_ALERT_WINDOW; el audio es local y solo la IA opcional usa red.",
                fontSize = 13.sp,
                color = TextMuted,
            )

            StatusCard(
                title = "Servicio de accesibilidad",
                value = if (accessibilityEnabled) "ACTIVO" else "INACTIVO",
                ok = accessibilityEnabled,
                detail = if (serviceRunning) "Burbuja en pantalla" else "El servicio aún no está conectado",
            )
            StatusCard(
                title = "Micrófono",
                value = if (micGranted) "CONCEDIDO" else "PENDIENTE",
                ok = micGranted,
                detail = "AudioRecord 16 kHz mono PCM16 · parada manual · sin guardar audio",
            )
            StatusCard(
                title = "Notificaciones",
                value = if (notificationsGranted) "CONCEDIDO" else "PENDIENTE",
                ok = notificationsGranted,
                detail = "Necesarias para el aviso de micrófono en primer plano",
            )
            StatusCard(
                title = "Modelo ASR",
                value = "Whisper base int8",
                ok = true,
                detail = "${SherpaAsr.MODEL_MB} MB en assets + Silero VAD · CPU 2 hilos · 100% local",
            )
            StatusCard(
                title = "Dispositivo",
                value = "${Build.MANUFACTURER} ${Build.MODEL}",
                ok = true,
                detail = DeviceInfo.summary(context),
            )

            SectionTitle("Puesta en marcha")
            Step(1, "Activa VoiceFlow en Ajustes → Accesibilidad. La burbuja aparecerá sobre las demás apps.")
            Step(2, "Concede micrófono y notificaciones desde aquí.")
            Step(3, "Abre WhatsApp, Chrome o Notas y toca un campo de texto para darle el foco.")
            Step(4, "Toca la burbuja azul para grabar y otra vez para parar. El texto se inserta solo.")
            Step(5, "Mantén pulsada la burbuja para abrir/cerrar el panel de log sobre la app.")
            Step(6, "Selecciona texto y toca el micro: lo que dictes es una instrucción " +
                "(«traducir al inglés», «mejorar redacción», «acortar»…) y sustituye la selección. " +
                "El micro se tiñe de violeta cuando hay una selección.")

            if (Build.VERSION.SDK_INT >= 33) {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2937))) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Android 13+: Allow restricted settings", fontWeight = FontWeight.SemiBold, color = WarnColor)
                        Text(
                            "Si el interruptor de VoiceFlow aparece en gris, Android está bloqueando el acceso " +
                                "por instalar el APK fuera de la tienda. Ve a Ajustes → Apps → VoiceFlow Spike → " +
                                "menú ⋮ → Permitir ajustes restringidos. Después vuelve a Accesibilidad y actívalo.",
                            fontSize = 12.sp,
                            color = TextMuted,
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure { SpikeLog.log("No se pudo abrir Ajustes: ${it.message}") }
                    },
                    modifier = Modifier.weight(1f).focusProperties { canFocus = false },
                ) { Text("Ajustes accesibilidad") }

                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}"),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure { SpikeLog.log("No se pudo abrir Info de la app: ${it.message}") }
                    },
                    modifier = Modifier.weight(1f).focusProperties { canFocus = false },
                ) { Text("Info de la app") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    enabled = !micGranted,
                    modifier = Modifier.weight(1f).focusProperties { canFocus = false },
                ) { Text(if (micGranted) "Micrófono OK" else "Dar micrófono") }

                if (Build.VERSION.SDK_INT >= 33) {
                    Button(
                        onClick = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        enabled = !notificationsGranted,
                        modifier = Modifier.weight(1f).focusProperties { canFocus = false },
                    ) { Text(if (notificationsGranted) "Avisos OK" else "Dar avisos") }
                }
            }

            SectionTitle("Idioma del ASR")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("es" to "Español", "en" to "Inglés").forEach { (code, label) ->
                    FilterChip(
                        selected = language == code,
                        onClick = {
                            language = code
                            Prefs.setLanguage(context, code)
                            SpikeLog.log("Idioma ASR: $code (se aplica en la próxima transcripción)")
                        },
                        label = { Text(label) },
                    )
                }
            }
            Text(
                "Whisper en este build no acepta autodetección (\"auto\" aborta el decoder). " +
                    "Cambiar de idioma recarga el modelo la próxima vez.",
                fontSize = 11.sp,
                color = TextMuted,
            )

            SectionTitle("Corrección IA (solo texto)")
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${providerPreset.label} · $aiModel", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Solo se envía texto (reconocido o seleccionado); el audio nunca sale.",
                                fontSize = 11.sp,
                                color = TextMuted,
                            )
                        }
                        Switch(
                            checked = aiEnabled,
                            onCheckedChange = {
                                aiEnabled = it
                                Prefs.setAiEnabled(context, it)
                                SpikeLog.log(if (it) "IA activada" else "IA desactivada")
                            },
                        )
                    }
                    if (aiEnabled) {
                        AiProviders.all.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { preset ->
                                    FilterChip(
                                        selected = aiProvider == preset.id,
                                        onClick = {
                                            aiProvider = preset.id
                                            aiModel = preset.model
                                            aiEndpoint = preset.endpoint
                                            apiKeyInput = ""
                                            modelOptions = emptyList()
                                            modelDialogError = null
                                            Prefs.setAiProvider(context, preset.id)
                                            Prefs.setAiModel(context, preset.model)
                                            Prefs.setAiEndpoint(context, preset.endpoint)
                                            keyVersion++
                                            SpikeLog.log("Proveedor IA: ${preset.label} (${preset.endpoint})")
                                        },
                                        label = { Text(preset.shortLabel) },
                                    )
                                }
                            }
                        }
                        Text(providerPreset.help, fontSize = 11.sp, color = TextMuted)
                        TextButton(onClick = { providerGuideVisible = true }) {
                            Text("Guía de configuración y modelos")
                        }
                        OutlinedTextField(
                            value = aiModel,
                            onValueChange = { aiModel = it },
                            label = { Text("Modelo") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = aiEndpoint,
                            onValueChange = { aiEndpoint = it },
                            label = { Text("Endpoint HTTPS") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it },
                            label = {
                                Text(
                                    if (hasAiKey) "Clave guardada para ${providerPreset.label} (escribe para reemplazar)"
                                    else providerPreset.keyHint,
                                )
                            },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    saveAi()
                                    SpikeLog.log("Ajustes de IA guardados")
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Guardar") }
                            OutlinedButton(
                                onClick = {
                                    SecureStore.clear(context, aiProvider)
                                    apiKeyInput = ""
                                    keyVersion++
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Borrar clave") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                onClick = {
                                    saveAi()
                                    val service = VoiceFlowAccessibilityService.instance
                                    if (service == null) {
                                        SpikeLog.log("Activa el servicio de accesibilidad para probar la IA")
                                    } else {
                                        service.runAiTest()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Probar IA") }
                            Text(
                                if (hasAiKey) "Clave cifrada" else "Sin clave",
                                fontSize = 11.sp,
                                color = if (hasAiKey) OkColor else WarnColor,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                saveAi()
                                modelOptions = emptyList()
                                modelDialogError = null
                                modelDialogVisible = true
                                listingModels = true
                                Thread {
                                    val result = AiEnhancer(context).listModels()
                                    mainHandler.post {
                                        listingModels = false
                                        if (result.ok) {
                                            modelOptions = result.models
                                        } else {
                                            modelDialogError = result.error ?: "No se pudieron obtener los modelos"
                                        }
                                    }
                                }.start()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (listingModels) "Consultando modelos…" else "Ver modelos del proveedor") }
                        Text(
                            "Si la IA falla, tarda o devuelve vacío, se inserta el texto sin corregir. " +
                                "La clave se cifra con Android Keystore y no se registra.",
                            fontSize = 11.sp,
                            color = TextMuted,
                        )
                    } else {
                        Text(
                            "Desactivada: se inserta el texto de Whisper sin corregir. " +
                                "Actívala para usar el mismo perfil Clarity que en Windows.",
                            fontSize = 11.sp,
                            color = TextMuted,
                        )
                    }
                }
            }

            if (modelDialogVisible) {
                AlertDialog(
                    onDismissRequest = { modelDialogVisible = false },
                    title = { Text("Modelos de ${providerPreset.label}") },
                    text = {
                        Column(
                            modifier = Modifier
                                .heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            when {
                                listingModels -> Text("Consultando el catálogo…", fontSize = 12.sp)
                                modelDialogError != null -> Text(
                                    modelDialogError!!,
                                    fontSize = 12.sp,
                                    color = ErrColor,
                                )
                                modelOptions.isEmpty() -> Text(
                                    "No hay modelos. Revisa la clave y el endpoint.",
                                    fontSize = 12.sp,
                                    color = TextMuted,
                                )
                                else -> modelOptions.forEach { id ->
                                    TextButton(
                                        onClick = {
                                            aiModel = id
                                            Prefs.setAiModel(context, id)
                                            modelDialogVisible = false
                                            SpikeLog.log("Modelo IA seleccionado: $id")
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(id, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { modelDialogVisible = false }) { Text("Cerrar") }
                    },
                )
            }

            if (providerGuideVisible) {
                AlertDialog(
                    onDismissRequest = { providerGuideVisible = false },
                    title = { Text("Configurar ${providerPreset.label}") },
                    text = {
                        Column(
                            modifier = Modifier
                                .heightIn(max = 460.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("1. Crea una API key en la web del proveedor.", fontSize = 12.sp)
                            Text(
                                "2. En Corrección IA elige ${providerPreset.label}, pega la clave " +
                                    "en «${providerPreset.keyHint}» y pulsa Guardar.",
                                fontSize = 12.sp,
                            )
                            Text(
                                "3. Pulsa «Ver modelos del proveedor» y elige el ID exacto de tu " +
                                    "cuenta. Si no aparece, escríbelo a mano.",
                                fontSize = 12.sp,
                            )
                            Text(
                                "4. Pulsa «Probar IA». Debe devolver una corrección breve sin " +
                                    "preámbulos ni notas.",
                                fontSize = 12.sp,
                            )
                            Text("Endpoint: ${providerPreset.endpoint}", fontSize = 11.sp, color = TextMuted)
                            Text("Modelo de ejemplo: ${providerPreset.model}", fontSize = 11.sp, color = TextMuted)
                            Text(providerPreset.help, fontSize = 11.sp, color = TextMuted)
                            Text(
                                "Solo se envía texto; el audio se queda en el dispositivo. La clave " +
                                    "se guarda cifrada y no se escribe en el log.",
                                fontSize = 11.sp,
                                color = TextMuted,
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(providerPreset.docsUrl)),
                                    )
                                }
                            },
                        ) { Text("Abrir web del proveedor") }
                    },
                    dismissButton = {
                        TextButton(onClick = { providerGuideVisible = false }) { Text("Cerrar") }
                    },
                )
            }

            SectionTitle("Modo seguro")
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1F2937))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Banca, pagos y contraseñas: bloqueados", fontWeight = FontWeight.SemiBold, color = OkColor)
                    Text(
                        "La burbuja se oculta en apps de banca/pagos/seguridad. Los campos de contraseña " +
                            "no se leen, no se escriben y no se copian. La IA no se usa en destinos sensibles.",
                        fontSize = 11.sp,
                        color = TextMuted,
                    )
                    TextButton(
                        onClick = {
                            listOf(
                                "com.bbva.bbvacontigo",
                                "com.paypal.android.p2pmobile",
                                "com.bitwarden.android",
                                "com.whatsapp",
                                "com.android.chrome",
                                "com.miui.notes",
                            ).forEach { pkg ->
                                SpikeLog.log("Seguridad: ${SecurityPolicy.explain(context, pkg)} · $pkg")
                            }
                        },
                        modifier = Modifier.focusProperties { canFocus = false },
                    ) { Text("Probar política de seguridad") }
                }
            }

            SectionTitle("Modo de inserción (pruebas)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "auto" to "Auto",
                    "paste" to "Forzar pegado",
                    "clipboard" to "Solo portapapeles",
                ).forEach { (code, label) ->
                    FilterChip(
                        selected = insertMode == code,
                        onClick = {
                            insertMode = code
                            Prefs.setInsertMode(context, code)
                            SpikeLog.log("Modo de inserción: $code")
                        },
                        label = { Text(label) },
                    )
                }
            }
            Text(
                "Auto: ACTION_SET_TEXT y, si falla, portapapeles + ACTION_PASTE. " +
                    "Los modos forzados sirven para validar los fallbacks sin depender de una app concreta.",
                fontSize = 11.sp,
                color = TextMuted,
            )

            SectionTitle("Campo de prueba")
            OutlinedTextField(
                value = testField,
                onValueChange = { testField = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Texto normal") },
                minLines = 2,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = {
                        val word = "murciélago"
                        val start = testField.text.indexOf(word)
                        if (start >= 0) {
                            testField = testField.copy(selection = TextRange(start, start + word.length))
                            SpikeLog.log("Selección de prueba: $start..${start + word.length} ($word)")
                        }
                    },
                    modifier = Modifier.focusProperties { canFocus = false },
                ) { Text("Seleccionar \"murciélago\"") }
                Text(
                    "sel ${testField.selection.start}..${testField.selection.end}",
                    fontSize = 11.sp,
                    color = TextMuted,
                )
            }

            OutlinedButton(
                onClick = {
                    val service = VoiceFlowAccessibilityService.instance
                    if (service == null) {
                        SpikeLog.log("El servicio no está activo: activa Accesibilidad primero")
                    } else {
                        service.runSelectionEditDemo("murciélago", "traducir al inglés")
                    }
                },
                modifier = Modifier.focusProperties { canFocus = false },
            ) { Text("Probar edición de selección: traducir al inglés") }
            Text(
                "Selecciona texto en cualquier campo editable y toca el micro: el dictado se aplica " +
                    "como instrucción sobre la selección. Si la IA falla o la selección cambia, el " +
                    "texto original no se modifica. La edición necesita la IA activada.",
                fontSize = 11.sp,
                color = TextMuted,
            )

            OutlinedTextField(
                value = passwordField,
                onValueChange = { passwordField = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { password() },
                label = { Text("Campo de contraseña (debe fallar de forma segura)") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val service = VoiceFlowAccessibilityService.instance
                        if (service == null) {
                            SpikeLog.log("El servicio no está activo: activa Accesibilidad primero")
                        } else {
                            service.insertTestText("Prueba VoiceFlow ${System.currentTimeMillis() % 100000}")
                        }
                    },
                    modifier = Modifier.weight(1f).focusProperties { canFocus = false },
                ) { Text("Insertar prueba") }

                Button(
                    onClick = {
                        val service = VoiceFlowAccessibilityService.instance
                        if (service == null) {
                            SpikeLog.log("El servicio no está activo: activa Accesibilidad primero")
                        } else {
                            service.runBenchmark()
                        }
                    },
                    modifier = Modifier.weight(1f).focusProperties { canFocus = false },
                ) { Text("Benchmark 5/10/20 s") }
            }
            Text(
                "El botón de prueba usa el mismo camino que el dictado sobre el campo que tenga el foco. " +
                    "Para probar el bloqueo de contraseña, enfoca antes el campo de contraseña.",
                fontSize = 11.sp,
                color = TextMuted,
            )

            SectionTitle("Log en pantalla (también en logcat: VoiceFlowSpike)")
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                runCatching {
                                    cm?.setPrimaryClip(ClipData.newPlainText("VoiceFlow log", SpikeLog.snapshot()))
                                    SpikeLog.log("Log copiado al portapapeles")
                                }
                            },
                            modifier = Modifier.focusProperties { canFocus = false },
                        ) { Text("Copiar log") }
                        TextButton(
                            onClick = { SpikeLog.clear() },
                            modifier = Modifier.focusProperties { canFocus = false },
                        ) { Text("Limpiar") }
                        Spacer(Modifier.weight(1f))
                        Text("${logs.size} líneas", fontSize = 11.sp, color = TextMuted)
                    }
                    val listState = rememberLazyListState()
                    LaunchedEffect(logs.size) {
                        if (logs.isNotEmpty()) listState.scrollToItem(logs.size - 1)
                    }
                    if (logs.isEmpty()) {
                        Text("Sin eventos todavía.", fontSize = 11.sp, color = TextMuted)
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxWidth().height(230.dp),
                        ) {
                            items(logs) { line ->
                                Text(
                                    line,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                    color = TextMain,
                                    modifier = Modifier.padding(vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
            }

            Text(
                "Privacidad: el audio se procesa en el dispositivo y no se guarda. La app no declara " +
                    "permiso de INTERNET. No hay telemetría.",
                fontSize = 11.sp,
                color = TextMuted,
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Accent)
}

@Composable
private fun Step(number: Int, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .background(Accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("$number", color = Color(0xFF04121F), fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 13.sp, color = TextMain)
    }
}

@Composable
private fun StatusCard(title: String, value: String, ok: Boolean, detail: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(if (ok) OkColor else ErrColor, CircleShape),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 12.sp, color = TextMuted)
                Text(value, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Text(detail, fontSize = 10.sp, color = TextMuted)
            }
        }
    }
}

internal fun isAccessibilityEnabled(context: Context): Boolean {
    val global = Settings.Secure.getInt(
        context.contentResolver,
        Settings.Secure.ACCESSIBILITY_ENABLED,
        0,
    )
    if (global != 1) return false

    val expected = ComponentName(context, VoiceFlowAccessibilityService::class.java)
    val manager = context.getSystemService(AccessibilityManager::class.java)
    val enabled = manager?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .orEmpty()
    if (enabled.any { info ->
            val si = info.resolveInfo?.serviceInfo
            si != null && si.packageName == expected.packageName && si.name == expected.className
        }
    ) {
        return true
    }
    val raw = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ) ?: return false
    return raw.split(':').any { part ->
        part.equals(expected.flattenToString(), ignoreCase = true) ||
            part.equals(expected.flattenToShortString(), ignoreCase = true) ||
            part.equals("${expected.packageName}/${expected.className}", ignoreCase = true)
    }
}
