package net.nexus.vless

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.nexus.vless.model.*
import net.nexus.vless.network.LatencyTester
import net.nexus.vless.ui.components.KotokrolOverlay
import net.nexus.vless.ui.components.ScallopedPowerButton
import net.nexus.vless.ui.theme.NexusPalette
import net.nexus.vless.ui.theme.NexusTheme
import net.nexus.vless.ui.theme.rememberNexusPalette
import net.nexus.vless.vless.VlessUriParser
import net.nexus.vless.vpn.NexusVpnService
import org.json.JSONObject
import kotlin.math.sqrt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NexusVlessApp()
        }
    }
}

private enum class MainTab { HOME, SERVERS, SETTINGS }
private enum class SettingsSubScreen {
    ROOT, CONNECTION, APPEARANCE, MEMES, KOTOKROLS, CREDITS
}

fun Modifier.bounceClick(onClick: () -> Unit): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.965f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "bounce"
    )
    this
        .scale(scale)
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
}

@Composable
fun NexusVlessApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("nexus_vless_prefs", Context.MODE_PRIVATE) }

    var settings by remember { mutableStateOf(AppSettings()) }
    var currentTab by remember { mutableStateOf(MainTab.HOME) }
    var settingsSub by remember { mutableStateOf(SettingsSubScreen.ROOT) }
    var isScattered by remember { mutableStateOf(false) }

    // Load saved real VLESS nodes from SharedPreferences (NO fake demo servers, NO fake pings)
    var nodes by remember {
        mutableStateOf(
            VlessNode.listFromJsonString(prefs.getString("saved_nodes_json", "[]").orEmpty())
        )
    }

    var selectedNodeId by remember {
        mutableStateOf(prefs.getString("selected_node_id", "").orEmpty())
    }
    val selectedNode = nodes.firstOrNull { it.id == selectedNodeId } ?: nodes.firstOrNull()

    var subscription by remember {
        mutableStateOf(
            SubscriptionInfo(
                title = prefs.getString("sub_title", "Нет подписки") ?: "Нет подписки",
                url = prefs.getString("sub_url", "").orEmpty(),
                isActive = prefs.getBoolean("sub_active", false),
                expireDateText = prefs.getString("sub_expire", "Нажмите «Подписка» и вставьте VLESS")
                    ?: "Нажмите «Подписка» и вставьте VLESS"
            )
        )
    }

    var showSubBanner by remember { mutableStateOf(true) }
    var showImportDialog by remember { mutableStateOf(false) }

    val isConnected by NexusVpnService.isConnected.collectAsState()
    val isConnecting by NexusVpnService.isConnecting.collectAsState()
    val liveSpeedText by NexusVpnService.liveSpeedText.collectAsState()
    val vpnError by NexusVpnService.lastError.collectAsState()

    fun persistNodes(updatedNodes: List<VlessNode>, activeId: String? = selectedNode?.id) {
        nodes = updatedNodes
        prefs.edit()
            .putString("saved_nodes_json", VlessNode.listToJsonString(updatedNodes))
            .putString("selected_node_id", activeId.orEmpty())
            .apply()
    }

    fun persistSubscription(info: SubscriptionInfo) {
        subscription = info
        prefs.edit()
            .putString("sub_title", info.title)
            .putString("sub_url", info.url)
            .putBoolean("sub_active", info.isActive)
            .putString("sub_expire", info.expireDateText)
            .apply()
    }

    DisposableEffect(isScattered) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
                if (g > 2.2f && isScattered) {
                    isScattered = false
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (isScattered && accel != null) {
            sensorManager.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
        }
        onDispose { sensorManager.unregisterListener(listener) }
    }

    fun triggerHaptic() {
        val ms = settings.vibrationLevel.durationMs
        if (ms <= 0L) return
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val node = selectedNode
        if (result.resultCode == Activity.RESULT_OK && node != null) {
            startVpnService(context, node, settings)
        }
    }

    fun toggleConnection() {
        scope.launch {
            if (settings.lagMode) delay(420L)
            triggerHaptic()
            if (isConnected || isConnecting) {
                val stopIntent = Intent(context, NexusVpnService::class.java).apply {
                    action = NexusVpnService.ACTION_STOP
                }
                context.startService(stopIntent)
            } else {
                val node = selectedNode
                if (node == null) {
                    showImportDialog = true
                    return@launch
                }
                val prepareIntent = VpnService.prepare(context)
                if (prepareIntent != null) {
                    vpnPermissionLauncher.launch(prepareIntent)
                } else {
                    startVpnService(context, node, settings)
                }
            }
        }
    }

    fun pingAllServers() {
        if (nodes.isEmpty()) return
        scope.launch {
            triggerHaptic()
            nodes = nodes.map { it.copy(isPinging = true) }
            val updated = nodes.map { node ->
                async {
                    val socksPort = if (isConnected && node.id == selectedNode?.id) {
                        NexusVpnService.LOCAL_SOCKS_PORT
                    } else null
                    val ms = LatencyTester.measureNodePingMs(node, activeSocksPort = socksPort)
                    node.copy(pingMs = ms, isPinging = false)
                }
            }.awaitAll()
            nodes = updated
        }
    }

    fun pingSingleServer(target: VlessNode?) {
        if (target == null) return
        scope.launch {
            triggerHaptic()
            nodes = nodes.map { if (it.id == target.id) it.copy(isPinging = true) else it }
            val socksPort = if (isConnected && target.id == selectedNode?.id) {
                NexusVpnService.LOCAL_SOCKS_PORT
            } else null
            val ms = LatencyTester.measureNodePingMs(target, activeSocksPort = socksPort)
            nodes = nodes.map { if (it.id == target.id) it.copy(pingMs = ms, isPinging = false) else it }
        }
    }

    LaunchedEffect(subscription.url) {
        if (nodes.isNotEmpty() && nodes.all { it.pingMs == null && !it.isPinging }) {
            pingAllServers()
        }
    }

    NexusTheme(settings = settings) {
        val palette = rememberNexusPalette(settings)
        val scatterOffsetY by animateFloatAsState(
            targetValue = if (isScattered) 260f else 0f,
            animationSpec = spring(dampingRatio = 0.55f, stiffness = 220f),
            label = "scatter"
        )
        val australiaAngle by animateFloatAsState(
            targetValue = if (settings.australiaMode) 180f else 0f,
            animationSpec = spring(dampingRatio = 0.8f, stiffness = 260f),
            label = "australia"
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .rotate(australiaAngle)
                .background(
                    if (settings.slopDesign) {
                        Brush.verticalGradient(
                            listOf(Color(0xFF1E103C), Color(0xFF121218), Color(0xFF2B1038))
                        )
                    } else {
                        Brush.verticalGradient(listOf(palette.background, palette.background))
                    }
                )
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = scatterOffsetY
                        rotationZ = if (isScattered) 7f else 0f
                    }
            ) {
                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        (fadeIn(tween(240)) + scaleIn(initialScale = 0.97f, animationSpec = spring(dampingRatio = 0.85f, stiffness = 360f)))
                            .togetherWith(fadeOut(tween(180)))
                    },
                    label = "main_tab_transition"
                ) { tab ->
                    when (tab) {
                        MainTab.HOME -> HomeScreen(
                            palette = palette,
                            settings = settings,
                            subscription = subscription,
                            showSubBanner = showSubBanner,
                            onDismissBanner = { showSubBanner = false },
                            onOpenSubscription = { showImportDialog = true },
                            selectedNode = selectedNode,
                            isConnected = isConnected,
                            isConnecting = isConnecting,
                            speedText = liveSpeedText,
                            vpnError = vpnError,
                            onToggleConnect = { toggleConnection() },
                            onOpenServers = { currentTab = MainTab.SERVERS },
                            onMeasurePing = { pingSingleServer(selectedNode) }
                        )
                        MainTab.SERVERS -> ServersScreen(
                            palette = palette,
                            settings = settings,
                            nodes = nodes,
                            selectedNodeId = selectedNode?.id.orEmpty(),
                            onSelectNode = { node ->
                                triggerHaptic()
                                selectedNodeId = node.id
                                prefs.edit().putString("selected_node_id", node.id).apply()
                            },
                            onAutoSelect = {
                                triggerHaptic()
                                val best = nodes.filter { it.pingMs != null }.minByOrNull { it.pingMs!! }
                                if (best != null) {
                                    selectedNodeId = best.id
                                    prefs.edit().putString("selected_node_id", best.id).apply()
                                } else {
                                    pingAllServers()
                                }
                            },
                            onPingAll = { pingAllServers() },
                            onOpenAddVless = { showImportDialog = true }
                        )
                        MainTab.SETTINGS -> SettingsFlow(
                            palette = palette,
                            settings = settings,
                            subScreen = settingsSub,
                            subscription = subscription,
                            onNavigateSub = {
                                triggerHaptic()
                                settingsSub = it
                            },
                            onUpdateSettings = {
                                triggerHaptic()
                                settings = it
                            },
                            onOpenSubscriptionDialog = { showImportDialog = true },
                            onClearSubscription = {
                                triggerHaptic()
                                persistSubscription(SubscriptionInfo())
                                persistNodes(emptyList(), "")
                            },
                            onRefreshSubscription = {
                                if (subscription.url.isNotBlank()) {
                                    scope.launch {
                                        VlessUriParser.fetchAndParseSubscription(subscription.url)
                                            .onSuccess { res ->
                                                persistSubscription(res.info)
                                                val firstId = res.nodes.firstOrNull()?.id.orEmpty()
                                                selectedNodeId = firstId
                                                persistNodes(res.nodes, firstId)
                                                pingAllServers()
                                            }
                                            .onFailure { err ->
                                                Toast.makeText(context, err.message ?: "Ошибка обновления", Toast.LENGTH_SHORT).show()
                                            }
                                    }
                                } else {
                                    showImportDialog = true
                                }
                            },
                            onScatterUi = { isScattered = !isScattered },
                            onChangeLauncherIcon = { iconStyle ->
                                applyAppIcon(context, iconStyle)
                                settings = settings.copy(appIcon = iconStyle)
                            },
                            onExportJson = {
                                val json = JSONObject().apply {
                                    put("version", "5.1.1")
                                    put("subUrl", subscription.url)
                                    put("amoled", settings.amoledMode)
                                    put("theme", settings.themePreset.id)
                                    put("bypassRu", settings.bypassRussianApps)
                                    put("adGuardDns", settings.adGuardDns)
                                }.toString(2)
                                Toast.makeText(context, "Конфиг сформирован (${json.length} байт)", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
            }

            if (isScattered) {
                Button(
                    onClick = { isScattered = false },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 24.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                ) {
                    Text("Потрясите телефон или нажмите, чтобы собрать")
                }
            }

            FloatingBottomNav(
                palette = palette,
                currentTab = currentTab,
                onSelectTab = { tab ->
                    triggerHaptic()
                    currentTab = tab
                    if (tab == MainTab.SETTINGS) settingsSub = SettingsSubScreen.ROOT
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 24.dp, vertical = 14.dp)
            )

            KotokrolOverlay(settings = settings)

            if (showImportDialog) {
                var inputUrl by remember { mutableStateOf(subscription.url) }
                var loading by remember { mutableStateOf(false) }
                var errorMsg by remember { mutableStateOf<String?>(null) }

                AlertDialog(
                    onDismissRequest = { if (!loading) showImportDialog = false },
                    containerColor = palette.surface,
                    title = { Text("VLESS Подписка или ключ", color = palette.textPrimary) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Вставьте ссылку на подписку (https://...) или ключ vless://... (можно несколько с новой строки)",
                                color = palette.textSecondary,
                                fontSize = 13.sp
                            )
                            OutlinedTextField(
                                value = inputUrl,
                                onValueChange = { inputUrl = it },
                                placeholder = { Text("https://... или vless://...") },
                                singleLine = false,
                                maxLines = 5
                            )
                            if (errorMsg != null) {
                                Text(errorMsg!!, color = Color(0xFFFF453A), fontSize = 12.sp)
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            enabled = !loading && inputUrl.isNotBlank(),
                            onClick = {
                                loading = true
                                errorMsg = null
                                scope.launch {
                                    VlessUriParser.fetchAndParseSubscription(inputUrl)
                                        .onSuccess { res ->
                                            persistSubscription(res.info)
                                            val firstId = res.nodes.first().id
                                            selectedNodeId = firstId
                                            persistNodes(res.nodes, firstId)
                                            loading = false
                                            showImportDialog = false
                                            pingAllServers()
                                        }
                                        .onFailure { err ->
                                            loading = false
                                            errorMsg = err.message ?: "Ошибка загрузки подписки"
                                        }
                                }
                            }
                        ) {
                            Text(if (loading) "Загрузка..." else "Импортировать")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showImportDialog = false }) {
                            Text("Отмена", color = palette.textSecondary)
                        }
                    }
                )
            }
        }
    }
}

private fun startVpnService(context: Context, node: VlessNode, settings: AppSettings) {
    val xrayConfig = VlessUriParser.buildXrayConfigJson(
        node = node,
        socksPort = NexusVpnService.LOCAL_SOCKS_PORT,
        adGuardDns = settings.adGuardDns
    )
    val intent = Intent(context, NexusVpnService::class.java).apply {
        action = NexusVpnService.ACTION_START
        putExtra(NexusVpnService.EXTRA_CONFIG_JSON, xrayConfig)
        putExtra(NexusVpnService.EXTRA_SERVER_NAME, node.name)
        putExtra(NexusVpnService.EXTRA_BYPASS_RU, settings.bypassRussianApps)
        putExtra(NexusVpnService.EXTRA_ADGUARD_DNS, settings.adGuardDns)
        putExtra(NexusVpnService.EXTRA_SPLIT_MODE, settings.splitTunnelMode.name)
        putStringArrayListExtra(
            NexusVpnService.EXTRA_SELECTED_PACKAGES,
            ArrayList(settings.selectedPackages)
        )
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
    } else {
        context.startService(intent)
    }
}

private fun applyAppIcon(context: Context, chosen: AppIconStyle) {
    val pm = context.packageManager
    AppIconStyle.entries.forEach { style ->
        val state = if (style == chosen) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            pm.setComponentEnabledSetting(
                ComponentName(context.packageName, "${context.packageName}${style.aliasClass}"),
                state,
                PackageManager.DONT_KILL_APP
            )
        }
    }
}

private fun Modifier.slopCardModifier(settings: AppSettings, radius: Int = 18): Modifier {
    return if (settings.slopDesign) {
        this.border(
            width = 1.5.dp,
            brush = Brush.horizontalGradient(listOf(Color(0xFFA855F7), Color(0xFFEC4899), Color(0xFF38BDF8))),
            shape = RoundedCornerShape(radius.dp)
        )
    } else {
        this
    }
}

@Composable
private fun FloatingBottomNav(
    palette: NexusPalette,
    currentTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(66.dp)
            .clip(RoundedCornerShape(33.dp))
            .background(palette.navBackground)
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(33.dp))
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val items = listOf(
            Triple(MainTab.HOME, "Главная", Icons.Rounded.Home),
            Triple(MainTab.SERVERS, "Сервера", Icons.Rounded.Dns),
            Triple(MainTab.SETTINGS, "Настройки", Icons.Rounded.Settings)
        )
        items.forEach { (tab, label, icon) ->
            val selected = currentTab == tab
            val tint by animateColorAsState(
                targetValue = if (selected) palette.textPrimary else palette.textSecondary,
                animationSpec = tween(220),
                label = "nav_tint"
            )
            val pillBg by animateColorAsState(
                targetValue = if (selected) Color.White.copy(alpha = 0.08f) else Color.Transparent,
                animationSpec = tween(220),
                label = "nav_pill"
            )
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(pillBg)
                    .bounceClick { onSelectTab(tab) }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
                Spacer(Modifier.height(2.dp))
                Text(label, color = tint, fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun HomeScreen(
    palette: NexusPalette,
    settings: AppSettings,
    subscription: SubscriptionInfo,
    showSubBanner: Boolean,
    onDismissBanner: () -> Unit,
    onOpenSubscription: () -> Unit,
    selectedNode: VlessNode?,
    isConnected: Boolean,
    isConnecting: Boolean,
    speedText: String,
    vpnError: String?,
    onToggleConnect: () -> Unit,
    onOpenServers: () -> Unit,
    onMeasurePing: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
            .padding(top = 10.dp, bottom = 94.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        AnimatedVisibility(visible = showSubBanner) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .slopCardModifier(settings, 18)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("⏳", fontSize = 18.sp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (subscription.url.isBlank()) "Добавьте VLESS подписку" else subscription.title,
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        subscription.expireDateText,
                        color = palette.textSecondary,
                        fontSize = 11.sp
                    )
                }
                Button(
                    onClick = onOpenSubscription,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Text("Подписка", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Закрыть",
                    tint = palette.textSecondary,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { onDismissBanner() }
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "NEXUS.net",
                color = palette.textPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "V P N",
                color = palette.textSecondary,
                fontSize = 11.sp,
                letterSpacing = 6.sp
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ScallopedPowerButton(
                isConnected = isConnected,
                isConnecting = isConnecting,
                shapeIndex = settings.buttonShapeIndex,
                idleColor = palette.buttonIdle,
                activeColor = palette.accent,
                iconTint = if (settings.themePreset == ThemePreset.WHITE && (isConnected || isConnecting)) Color.Black else Color.White,
                onClick = onToggleConnect
            )
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.surface)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val dotColor by animateColorAsState(
                    targetValue = when {
                        isConnected -> Color(0xFF34C759)
                        isConnecting -> Color(0xFFFF9F0A)
                        else -> palette.textSecondary
                    },
                    label = "status_dot"
                )
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        isConnected -> "Подключено"
                        isConnecting -> "Подключение..."
                        else -> "Отключено"
                    },
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .slopCardModifier(settings, 18)
                    .bounceClick { onOpenServers() }
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(selectedNode?.flagEmoji ?: "🌐", fontSize = 24.sp)
                Spacer(Modifier.width(12.dp))
                Text(
                    text = selectedNode?.name ?: "Выберите сервер VLESS",
                    color = palette.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = palette.textSecondary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.surface)
                        .slopCardModifier(settings, 18)
                        .padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.BarChart,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Скорость", color = palette.textSecondary, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = speedText,
                        color = palette.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.surface)
                        .slopCardModifier(settings, 18)
                        .bounceClick { onMeasurePing() }
                        .padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Пинг", color = palette.textSecondary, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (selectedNode?.isPinging == true) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = palette.textPrimary
                        )
                    } else {
                        val pingVal = selectedNode?.pingMs
                        val animatedPing by animateIntAsState(
                            targetValue = pingVal ?: 0,
                            animationSpec = tween(350),
                            label = "ping_counter"
                        )
                        Text(
                            text = if (pingVal != null) "$animatedPing мс" else "n/a",
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .slopCardModifier(settings, 18)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2D224C)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = Color(0xFFA78BFA),
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = when {
                        vpnError != null -> vpnError
                        isConnected -> "Трафик защищён • Xray-core VLESS"
                        selectedNode == null -> "Нажмите «Подписка» сверху, чтобы добавить VLESS"
                        else -> "Сначала подключитесь, чтобы измерить скорость"
                    },
                    color = if (vpnError != null) Color(0xFFFF453A) else palette.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 2
                )
            }
        }
    }
}

@Composable
private fun ServersScreen(
    palette: NexusPalette,
    settings: AppSettings,
    nodes: List<VlessNode>,
    selectedNodeId: String,
    onSelectNode: (VlessNode) -> Unit,
    onAutoSelect: () -> Unit,
    onPingAll: () -> Unit,
    onOpenAddVless: () -> Unit
) {
    var activeTag by remember { mutableStateOf(ServerTag.ALL) }

    val filtered = nodes.filter { node ->
        when (activeTag) {
            ServerTag.ALL -> true
            ServerTag.AI -> node.supportsAi
            ServerTag.GAMES -> node.supportsGames
        }
    }
    val wifiNodes = filtered.filter { it.category == ServerCategory.WIFI }
    val bypassNodes = filtered.filter { it.category == ServerCategory.WL_BYPASS }
    val bestServerName = nodes.filter { it.pingMs != null }.minByOrNull { it.pingMs!! }?.name
        ?: nodes.firstOrNull()?.name ?: "Нет серверов"

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Сервера", color = palette.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = onOpenAddVless) {
                    Icon(Icons.Rounded.Add, contentDescription = "Добавить VLESS", tint = palette.textPrimary)
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.surface)
                        .slopCardModifier(settings, 18)
                        .bounceClick { onAutoSelect() }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, tint = palette.textPrimary)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Автовыбор", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(bestServerName, color = palette.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.surface)
                        .slopCardModifier(settings, 18)
                        .bounceClick { onPingAll() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Замерить пинг", tint = palette.textPrimary)
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val chips = listOf(
                    Triple(ServerTag.ALL, "Все", null),
                    Triple(ServerTag.AI, "AI", Icons.Rounded.AutoAwesome),
                    Triple(ServerTag.GAMES, "Игры", Icons.Rounded.SportsEsports)
                )
                chips.forEach { (tag, label, icon) ->
                    val selected = activeTag == tag
                    val bg by animateColorAsState(if (selected) Color.White else palette.surface, label = "chip_bg")
                    val fg by animateColorAsState(if (selected) Color.Black else palette.textPrimary, label = "chip_fg")
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(bg)
                            .bounceClick { activeTag = tag }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (icon != null) {
                            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (nodes.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(palette.surface)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Список VLESS серверов пуст", color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Нажмите кнопку ниже, чтобы вставить ссылку на вашу VLESS-подписку или ключ vless://...",
                        color = palette.textSecondary,
                        fontSize = 13.sp
                    )
                    Button(
                        onClick = onOpenAddVless,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                    ) {
                        Text("Добавить VLESS подписку", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (wifiNodes.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Icon(Icons.Rounded.Wifi, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("WI-FI (домашняя сеть)", color = palette.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
            items(wifiNodes.chunked(2)) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    pair.forEach { node ->
                        ServerGridCard(
                            palette = palette,
                            settings = settings,
                            node = node,
                            isSelected = node.id == selectedNodeId,
                            onClick = { onSelectNode(node) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        if (bypassNodes.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("WL Bypass (мобильная сеть)", color = palette.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
            items(bypassNodes.chunked(2)) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    pair.forEach { node ->
                        ServerGridCard(
                            palette = palette,
                            settings = settings,
                            node = node,
                            isSelected = node.id == selectedNodeId,
                            onClick = { onSelectNode(node) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ServerGridCard(
    palette: NexusPalette,
    settings: AppSettings,
    node: VlessNode,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(palette.surface)
            .slopCardModifier(settings, 18)
            .border(
                width = if (isSelected) 1.5.dp else 0.dp,
                color = if (isSelected) Color.White.copy(alpha = 0.75f) else Color.Transparent,
                shape = RoundedCornerShape(18.dp)
            )
            .bounceClick { onClick() }
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(node.flagEmoji, fontSize = 22.sp)
            Spacer(Modifier.width(8.dp))
            Text(
                node.name,
                color = palette.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (node.lteBadge != null) {
                Text(
                    text = node.lteBadge,
                    color = palette.textSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .background(palette.surfaceElevated, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            if (node.isPinging) {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp, color = palette.textSecondary)
            } else {
                val ping = node.pingMs
                val dotColor = when {
                    ping == null -> palette.textSecondary
                    ping < 160 -> Color(0xFF34C759)
                    ping < 260 -> Color(0xFFFF9F0A)
                    else -> Color(0xFFFF453A)
                }
                if (ping != null) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = ping?.let { "$it ms" } ?: "n/a",
                    color = palette.textSecondary,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun SettingsFlow(
    palette: NexusPalette,
    settings: AppSettings,
    subScreen: SettingsSubScreen,
    subscription: SubscriptionInfo,
    onNavigateSub: (SettingsSubScreen) -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onOpenSubscriptionDialog: () -> Unit,
    onClearSubscription: () -> Unit,
    onRefreshSubscription: () -> Unit,
    onScatterUi: () -> Unit,
    onChangeLauncherIcon: (AppIconStyle) -> Unit,
    onExportJson: () -> Unit
) {
    AnimatedContent(
        targetState = subScreen,
        transitionSpec = {
            if (targetState != SettingsSubScreen.ROOT) {
                (slideInHorizontally { it / 3 } + fadeIn(tween(220)))
                    .togetherWith(slideOutHorizontally { -it / 4 } + fadeOut(tween(180)))
            } else {
                (slideInHorizontally { -it / 3 } + fadeIn(tween(220)))
                    .togetherWith(slideOutHorizontally { it / 4 } + fadeOut(tween(180)))
            }
        },
        label = "settings_sub_transition"
    ) { screen ->
        when (screen) {
            SettingsSubScreen.ROOT -> SettingsRootScreen(
                palette = palette,
                settings = settings,
                subscription = subscription,
                onNavigateSub = onNavigateSub,
                onUpdateSettings = onUpdateSettings,
                onOpenSubscriptionDialog = onOpenSubscriptionDialog,
                onClearSubscription = onClearSubscription,
                onRefreshSubscription = onRefreshSubscription,
                onExportJson = onExportJson
            )
            SettingsSubScreen.CONNECTION -> ConnectionSettingsScreen(
                palette = palette,
                settings = settings,
                onBack = { onNavigateSub(SettingsSubScreen.ROOT) },
                onUpdate = onUpdateSettings
            )
            SettingsSubScreen.APPEARANCE -> AppearanceSettingsScreen(
                palette = palette,
                settings = settings,
                onBack = { onNavigateSub(SettingsSubScreen.ROOT) },
                onUpdate = onUpdateSettings,
                onChangeIcon = onChangeLauncherIcon
            )
            SettingsSubScreen.MEMES -> MemesSettingsScreen(
                palette = palette,
                settings = settings,
                onBack = { onNavigateSub(SettingsSubScreen.ROOT) },
                onOpenKotokrols = { onNavigateSub(SettingsSubScreen.KOTOKROLS) },
                onUpdate = onUpdateSettings,
                onScatterUi = onScatterUi
            )
            SettingsSubScreen.KOTOKROLS -> KotokrolsSettingsScreen(
                palette = palette,
                settings = settings,
                onBack = { onNavigateSub(SettingsSubScreen.MEMES) },
                onUpdate = onUpdateSettings
            )
            SettingsSubScreen.CREDITS -> CreditsScreen(
                palette = palette,
                onBack = { onNavigateSub(SettingsSubScreen.ROOT) }
            )
        }
    }
}

@Composable
private fun SettingsRootScreen(
    palette: NexusPalette,
    settings: AppSettings,
    subscription: SubscriptionInfo,
    onNavigateSub: (SettingsSubScreen) -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onOpenSubscriptionDialog: () -> Unit,
    onClearSubscription: () -> Unit,
    onRefreshSubscription: () -> Unit,
    onExportJson: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Настройки", color = palette.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }

        item {
            Text("Аккаунт и подписка", color = palette.textSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.surface)
                    .slopCardModifier(settings, 20)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenSubscriptionDialog() },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(subscription.title, color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(subscription.expireDateText, color = palette.textSecondary, fontSize = 13.sp)
                    }
                    Text(
                        text = if (subscription.isActive) "Активна" else "Не добавлена",
                        color = if (subscription.isActive) Color(0xFF34C759) else palette.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .background(
                                if (subscription.isActive) Color(0x2634C759) else palette.surfaceElevated,
                                RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.textSecondary)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceElevated)
                            .bounceClick {
                                if (subscription.url.isNotBlank()) onClearSubscription() else onOpenSubscriptionDialog()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (subscription.url.isNotBlank()) "Выйти" else "Добавить VLESS",
                            color = Color(0xFFFF453A),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceElevated)
                            .bounceClick { onRefreshSubscription() },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Обновить", color = palette.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
            }
        }

        item {
            SettingsNavCard(
                palette = palette,
                settings = settings,
                icon = Icons.Rounded.Tune,
                title = "Настройки подключения",
                subtitle = settings.splitTunnelMode.title,
                onClick = { onNavigateSub(SettingsSubScreen.CONNECTION) }
            )
        }
        item {
            SettingsNavCard(
                palette = palette,
                settings = settings,
                icon = Icons.Rounded.Palette,
                title = "Внешний вид и отклик",
                subtitle = "Material You • ${settings.themePreset.label}",
                onClick = { onNavigateSub(SettingsSubScreen.APPEARANCE) }
            )
        }
        item {
            SettingsNavCard(
                palette = palette,
                settings = settings,
                icon = Icons.Rounded.Casino,
                title = "Мемасики",
                subtitle = "Котокролы, лаги, слоп-дизайн",
                onClick = { onNavigateSub(SettingsSubScreen.MEMES) }
            )
        }
        item {
            SettingsNavCard(
                palette = palette,
                settings = settings,
                icon = Icons.Rounded.Favorite,
                title = "Благодарности",
                subtitle = "Кто делал NEXUS.net",
                onClick = { onNavigateSub(SettingsSubScreen.CREDITS) }
            )
        }

        item {
            Text("О приложении", color = palette.textSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.surface)
                    .slopCardModifier(settings, 20)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Версия", color = palette.textSecondary, fontSize = 12.sp)
                        Text("v5.1.1", color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("Последняя версия", color = Color(0xFF34C759), fontSize = 12.sp)
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceElevated)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Проверить", color = palette.textPrimary, fontSize = 13.sp)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Ядро Xray", color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Xray-core v26.11.9", color = palette.textSecondary, fontSize = 14.sp)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Автопроверка при запуске", color = palette.textPrimary, fontSize = 14.sp)
                    Switch(
                        checked = settings.autoCheckUpdates,
                        onCheckedChange = { onUpdateSettings(settings.copy(autoCheckUpdates = it)) }
                    )
                }
                Text("Перенос всех настроек на другой телефон одним файлом", color = palette.textSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceElevated)
                            .bounceClick { onExportJson() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("↑ Экспорт", color = palette.textPrimary, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceElevated)
                            .bounceClick { onOpenSubscriptionDialog() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("↓ Импорт", color = palette.textPrimary, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsNavCard(
    palette: NexusPalette,
    settings: AppSettings,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(palette.surface)
            .slopCardModifier(settings, 18)
            .bounceClick { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = palette.textSecondary, fontSize = 12.sp)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.textSecondary)
    }
}

@Composable
private fun SubHeader(palette: NexusPalette, title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад", tint = palette.textPrimary)
        }
        Text(title, color = palette.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ConnectionSettingsScreen(
    palette: NexusPalette,
    settings: AppSettings,
    onBack: () -> Unit,
    onUpdate: (AppSettings) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { SubHeader(palette, "Настройки подключения", onBack) }
        item { Text("Раздельное туннелирование", color = palette.textSecondary, fontSize = 13.sp) }

        items(SplitTunnelMode.entries.size) { idx ->
            val mode = SplitTunnelMode.entries[idx]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.surface)
                    .bounceClick { onUpdate(settings.copy(splitTunnelMode = mode)) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = settings.splitTunnelMode == mode,
                    onClick = { onUpdate(settings.copy(splitTunnelMode = mode)) }
                )
                Spacer(Modifier.width(10.dp))
                Text(mode.title, color = palette.textPrimary, fontSize = 15.sp)
            }
        }

        item {
            Text("Изменения применяются при следующем подключении.", color = palette.textSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Text("Параметры соединения", color = palette.textSecondary, fontSize = 13.sp)
        }

        item {
            ToggleOptionCard(
                palette = palette,
                title = "Подключаться при запуске",
                subtitle = "Включать VPN сразу при открытии приложения",
                checked = settings.connectOnLaunch,
                onCheckedChange = { onUpdate(settings.copy(connectOnLaunch = it)) }
            )
        }
        item {
            ToggleOptionCard(
                palette = palette,
                title = "Kill Switch",
                subtitle = "Блокировать трафик при обрыве VPN",
                checked = settings.killSwitch,
                onCheckedChange = { onUpdate(settings.copy(killSwitch = it)) }
            )
        }
        item {
            ToggleOptionCard(
                palette = palette,
                title = "Российские приложения без VPN",
                subtitle = "Банки, Госуслуги, УК и маркетплейсы работают напрямую. Найдено: 9",
                checked = settings.bypassRussianApps,
                onCheckedChange = { onUpdate(settings.copy(bypassRussianApps = it)) }
            )
        }
        item {
            ToggleOptionCard(
                palette = palette,
                title = "Блокировка рекламы (AdGuard DNS)",
                subtitle = "Режет баннеры и трекеры через DNS",
                checked = settings.adGuardDns,
                onCheckedChange = { onUpdate(settings.copy(adGuardDns = it)) }
            )
        }
    }
}

@Composable
private fun ToggleOptionCard(
    palette: NexusPalette,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(palette.surface)
            .bounceClick { onCheckedChange(!checked) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = palette.textSecondary, fontSize = 12.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AppearanceSettingsScreen(
    palette: NexusPalette,
    settings: AppSettings,
    onBack: () -> Unit,
    onUpdate: (AppSettings) -> Unit,
    onChangeIcon: (AppIconStyle) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SubHeader(palette, "Внешний вид и отклик", onBack) }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(palette.surface)
                    .bounceClick {
                        onUpdate(settings.copy(buttonShapeIndex = (settings.buttonShapeIndex + 1) % 3))
                    }
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("NEXUS.net", color = palette.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("V P N", color = palette.textSecondary, fontSize = 9.sp, letterSpacing = 4.sp)
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(settings.themePreset.accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text("Нажми, чтобы сменить форму кнопки", color = palette.textSecondary, fontSize = 11.sp)
            }
        }

        item { Text("Цветовая схема", color = palette.textSecondary, fontSize = 13.sp) }

        item {
            ToggleOptionCard(
                palette = palette,
                title = "AMOLED",
                subtitle = "Чисто чёрный фон – экономит заряд на OLED-экранах",
                checked = settings.amoledMode,
                onCheckedChange = { onUpdate(settings.copy(amoledMode = it, lightTheme = if (it) false else settings.lightTheme)) }
            )
        }
        item {
            ToggleOptionCard(
                palette = palette,
                title = "Светлая тема",
                subtitle = "Светлый вариант выбранной цветовой схемы",
                checked = settings.lightTheme,
                onCheckedChange = { onUpdate(settings.copy(lightTheme = it, amoledMode = if (it) false else settings.amoledMode)) }
            )
        }

        items(ThemePreset.entries.chunked(3)) { rowPresets ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                rowPresets.forEach { preset ->
                    val selected = settings.themePreset == preset
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.surface)
                            .border(
                                width = if (selected) 1.5.dp else 0.dp,
                                color = if (selected) Color.White else Color.Transparent,
                                shape = RoundedCornerShape(16.dp)
                            )
                            .bounceClick { onUpdate(settings.copy(themePreset = preset)) }
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(preset.accent),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(preset.label, color = palette.textPrimary, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }

        item { Text("Вибрация", color = palette.textSecondary, fontSize = 13.sp) }
        items(VibrationLevel.entries.size) { idx ->
            val level = VibrationLevel.entries[idx]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.surface)
                    .bounceClick { onUpdate(settings.copy(vibrationLevel = level)) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = settings.vibrationLevel == level,
                    onClick = { onUpdate(settings.copy(vibrationLevel = level)) }
                )
                Spacer(Modifier.width(10.dp))
                Text(level.label, color = palette.textPrimary, fontSize = 14.sp)
            }
        }

        item { Text("Иконка приложения", color = palette.textSecondary, fontSize = 13.sp) }
        items(AppIconStyle.entries.chunked(3)) { rowIcons ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                rowIcons.forEach { style ->
                    val selected = settings.appIcon == style
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.surface)
                            .border(if (selected) 1.5.dp else 0.dp, Color.White, RoundedCornerShape(16.dp))
                            .bounceClick { onChangeIcon(style) }
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1A1A2E)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("N", color = Color(0xFFA78BFA), fontWeight = FontWeight.Black, fontSize = 20.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(style.label, color = palette.textPrimary, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun MemesSettingsScreen(
    palette: NexusPalette,
    settings: AppSettings,
    onBack: () -> Unit,
    onOpenKotokrols: () -> Unit,
    onUpdate: (AppSettings) -> Unit,
    onScatterUi: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SubHeader(palette, "Мемасики", onBack) }
        item { Text("Приколы", color = palette.textSecondary, fontSize = 13.sp) }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .slopCardModifier(settings, 18)
                    .bounceClick { onOpenKotokrols() }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🐰", fontSize = 24.sp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Котокролы", color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Настройки и магазин скинов", color = palette.textSecondary, fontSize = 12.sp)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.textSecondary)
            }
        }

        item {
            ToggleOptionCard(
                palette = palette,
                title = "Лаги",
                subtitle = "Рывки, фризы, задержка касаний",
                checked = settings.lagMode,
                onCheckedChange = { onUpdate(settings.copy(lagMode = it)) }
            )
        }
        item {
            ToggleOptionCard(
                palette = palette,
                title = "Слоп-дизайн",
                subtitle = "Приложение как будто сгенерил ИИ: градиенты, свечение, искорки. Поверх любого стиля и темы",
                checked = settings.slopDesign,
                onCheckedChange = { onUpdate(settings.copy(slopDesign = it)) }
            )
        }
        item {
            ToggleOptionCard(
                palette = palette,
                title = "Австралия",
                subtitle = "Весь интерфейс вверх ногами. Кнопки работают",
                checked = settings.australiaMode,
                onCheckedChange = { onUpdate(settings.copy(australiaMode = it)) }
            )
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .slopCardModifier(settings, 18)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Интерфейс рассыплется по экрану, собрать – потрясти телефон",
                    color = palette.textSecondary,
                    fontSize = 13.sp
                )
                Button(
                    onClick = onScatterUi,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.surfaceElevated,
                        contentColor = palette.textPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Рассыпать интерфейс", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun KotokrolsSettingsScreen(
    palette: NexusPalette,
    settings: AppSettings,
    onBack: () -> Unit,
    onUpdate: (AppSettings) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = palette.textPrimary)
                    }
                    Text("Котокролы", color = palette.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                Switch(
                    checked = settings.kotokrolEnabled,
                    onCheckedChange = { onUpdate(settings.copy(kotokrolEnabled = it)) }
                )
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.surface)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    repeat(3) { Text("🐰", fontSize = 36.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    repeat(3) { Text("🐰", fontSize = 36.sp) }
                }
                Text("✓ ${settings.kotokrolSkin.label}", color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Количество", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconButton(onClick = {
                        onUpdate(settings.copy(kotokrolCount = (settings.kotokrolCount - 1).coerceAtLeast(1)))
                    }) {
                        Text("−", color = palette.textPrimary, fontSize = 20.sp)
                    }
                    Text("${settings.kotokrolCount}", color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = {
                        onUpdate(settings.copy(kotokrolCount = (settings.kotokrolCount + 1).coerceAtMost(12)))
                    }) {
                        Text("+", color = palette.textPrimary, fontSize = 20.sp)
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Размер", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    KotokrolSize.entries.forEach { sz ->
                        val active = settings.kotokrolSize == sz
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) palette.surfaceElevated else Color.Transparent)
                                .bounceClick { onUpdate(settings.copy(kotokrolSize = sz)) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(sz.label, color = if (active) palette.textPrimary else palette.textSecondary, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .padding(16.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Уровень бешенства", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("${settings.kotokrolFrenzy}/5", color = palette.textSecondary, fontSize = 13.sp)
                }
                Text("Тыгыдык", color = palette.textSecondary, fontSize = 12.sp)
                Slider(
                    value = settings.kotokrolFrenzy.toFloat(),
                    onValueChange = { onUpdate(settings.copy(kotokrolFrenzy = it.toInt().coerceIn(1, 5))) },
                    valueRange = 1f..5f,
                    steps = 3
                )
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Болтливость", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    KotokrolChattiness.entries.forEach { chat ->
                        val active = settings.kotokrolChattiness == chat
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) palette.surfaceElevated else Color.Transparent)
                                .bounceClick { onUpdate(settings.copy(kotokrolChattiness = chat)) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(chat.label, color = if (active) palette.textPrimary else palette.textSecondary, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        item {
            Text("Скины котокролов (все открыты)", color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        items(KotokrolSkin.entries.chunked(3)) { rowSkins ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                rowSkins.forEach { skin ->
                    val active = settings.kotokrolSkin == skin
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.surface)
                            .border(if (active) 1.5.dp else 0.dp, Color.White, RoundedCornerShape(16.dp))
                            .bounceClick { onUpdate(settings.copy(kotokrolSkin = skin, kotokrolEnabled = true)) }
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("🐰", fontSize = 28.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(skin.label, color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("Открыт", color = Color(0xFF34C759), fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CreditsScreen(palette: NexusPalette, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SubHeader(palette, "Благодарности", onBack)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(palette.surface)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("NEXUS.net VLESS Edition v5.1.1", color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                "Реплика интерфейса 1-в-1 для Android на базе Kotlin, Jetpack Compose, Xray-core (v26.11.9) и tun2socks с реальным замером пинга через gstatic.com/generate_204.",
                color = palette.textSecondary,
                fontSize = 14.sp
            )
        }
    }
}
