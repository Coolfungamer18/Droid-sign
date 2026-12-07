package com.droidsign.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.droidsign.app.app_refresh.AppRefreshWorker
import com.droidsign.app.authentication.AppleAuthManager
import com.droidsign.app.authentication.AnisetteProvider
import com.droidsign.app.authentication.AuthResult
import com.droidsign.app.authentication.GsaClient
import com.droidsign.app.certificates.CertServerClient
import com.droidsign.app.certificates.ImportedCertStore
import com.droidsign.app.certificates.PublicCert
import com.droidsign.app.settings.AppSettings
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import com.droidsign.app.certificates.CertificateManager
import com.droidsign.app.database.DroidSignDao
import com.droidsign.app.database.DroidSignDatabase
import com.droidsign.app.database.InstalledAppRecord
import com.droidsign.app.database.IpaRecord
import com.droidsign.app.installation.InstallationManager
import com.droidsign.app.ipa_manager.IpaInspector
import com.droidsign.app.ipa_signer.IpaSignerEngine
import com.droidsign.app.security.SecureVaultManager
import com.droidsign.app.ui.DroidCard
import com.droidsign.app.ui.DroidSignTheme
import com.droidsign.app.ui.Button
import com.droidsign.app.ui.DroidSplash
import com.droidsign.app.ui.GlassTabBar
import com.droidsign.app.ui.GlassTabItem
import com.droidsign.app.ui.OutlinedButton
import com.droidsign.app.ui.TapSound
import com.droidsign.app.ui.TextButton
import com.droidsign.app.ui.ElectricBlue
import com.droidsign.app.ui.NavyBackground
import com.droidsign.app.ui.NavySurface
import com.droidsign.app.ui.SectionTitle
import com.droidsign.app.ui.StatusAmber
import com.droidsign.app.ui.StatusChip
import com.droidsign.app.ui.StatusGreen
import com.droidsign.app.ui.StepRow
import com.droidsign.app.ui.TextPrimary
import com.droidsign.app.ui.TextSecondary
import com.droidsign.app.ui.NavyCard
import com.droidsign.app.ui.settingsContent
import com.droidsign.app.usb_connection.UsbDeviceManager
import com.droidsign.app.wireless_connection.WirelessDeviceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class DroidTab(val label: String, val icon: ImageVector) {
    Dashboard("Home", Icons.Default.Dashboard),
    Library("IPAs", Icons.Default.FolderOpen),
    Connect("Connect", Icons.Default.Cable),
    Certificates("Certs", Icons.Default.VerifiedUser),
    Installed("Apps", Icons.Default.Apps),
    Settings("Settings", Icons.Default.Settings)
}

private enum class AuthStage { Credentials, Code }

private const val GITHUB_URL = "https://github.com/Coolfungamer18/Droid-sign"

class MainActivity : ComponentActivity() {

    private lateinit var wirelessManager: WirelessDeviceManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        AppRefreshWorker.scheduleDailyCheck(this)

        val db = DroidSignDatabase.getInstance(this)
        val vault = SecureVaultManager(this)
        val http = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        val settings = AppSettings(this)
        TapSound.enabled = settings.tapSoundEnabled
        TapSound.init(this)
        val anisette = AnisetteProvider(http) { vault.getAnisetteServer() }
        val authManager = AppleAuthManager(vault, GsaClient(http, anisette))
        val certClient = CertServerClient(http)
        val importedStore = ImportedCertStore(filesDir)
        val certManager = CertificateManager(vault)
        val ipaInspector = IpaInspector(this)
        val signerEngine = IpaSignerEngine(this)
        val usbManager = UsbDeviceManager(this)
        wirelessManager = WirelessDeviceManager(this)
        val installManager = InstallationManager(signerEngine)

        setContent {
            DroidSignTheme {
                var showSplash by rememberSaveable { mutableStateOf(true) }
                Box(modifier = Modifier.fillMaxSize()) {
                    DroidSignApp(
                        dao = db.dao(),
                        vault = vault,
                        authManager = authManager,
                        certManager = certManager,
                        ipaInspector = ipaInspector,
                        usbManager = usbManager,
                        wirelessManager = wirelessManager,
                        installManager = installManager,
                        settings = settings,
                        certClient = certClient,
                        importedStore = importedStore
                    )
                    if (showSplash) {
                        DroidSplash(onFinished = { showSplash = false })
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        wirelessManager.stopDiscovery()
        if (isFinishing) TapSound.release()
        super.onDestroy()
    }
}

private fun safeFileName(name: String): String =
    name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "app" }

private fun dirSize(dir: File): Long =
    if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

@Suppress("DEPRECATION")
private fun readVersion(context: Context): Pair<String, Long> {
    return try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code: Long = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
        Pair(info.versionName ?: "unknown", code)
    } catch (_: Exception) {
        Pair("unknown", 0L)
    }
}

private fun describeAuth(res: AuthResult): String = when (res) {
    is AuthResult.Authenticated -> "Signed in: ${res.appleId} (${res.teamName})"
    is AuthResult.TwoFactorRequired -> res.message
    is AuthResult.NotAvailable -> res.reason
    is AuthResult.Error -> "Error: ${res.reason}"
}

@Composable
private fun DroidSignApp(
    dao: DroidSignDao,
    vault: SecureVaultManager,
    authManager: AppleAuthManager,
    certManager: CertificateManager,
    ipaInspector: IpaInspector,
    usbManager: UsbDeviceManager,
    wirelessManager: WirelessDeviceManager,
    installManager: InstallationManager,
    settings: AppSettings,
    certClient: CertServerClient,
    importedStore: ImportedCertStore
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val versionInfo = remember { readVersion(context) }
    val versionName = versionInfo.first
    val versionCode = versionInfo.second

    var selectedTab by remember { mutableStateOf(DroidTab.Dashboard) }
    val ipas by dao.observeIpas().collectAsState(initial = emptyList())
    val installedApps by dao.observeInstalledApps().collectAsState(initial = emptyList())
    val wirelessHosts by wirelessManager.hosts.collectAsState()
    val installProgress by installManager.progress.collectAsState()

    var usbRefresh by remember { mutableIntStateOf(0) }
    val usbDevices = remember(selectedTab, usbRefresh) { usbManager.findConnectedAppleUsbDevices() }

    var storageRefresh by remember { mutableIntStateOf(0) }
    val importedBytes = remember(ipas.size, storageRefresh, selectedTab) {
        dirSize(File(context.filesDir, "imported_ipas"))
    }
    val stagedBytes = remember(installProgress.stagedPath, storageRefresh, selectedTab) {
        dirSize(File(context.filesDir, "staged_ipas"))
    }

    var statusMessage by remember { mutableStateOf<String?>(null) }
    var certServerUrl by remember { mutableStateOf(settings.certServerUrl) }
    var publicCerts by remember { mutableStateOf<List<PublicCert>>(emptyList()) }
    var importedCerts by remember { mutableStateOf(importedStore.list()) }
    var certsLoading by remember { mutableStateOf(false) }
    var signedIn by remember { mutableStateOf(authManager.isSessionActive()) }
    var tapSoundOn by remember { mutableStateOf(settings.tapSoundEnabled) }
    var manualIp by remember { mutableStateOf("") }

    var authStage by remember { mutableStateOf(AuthStage.Credentials) }
    var authBusy by remember { mutableStateOf(false) }
    var appleIdInput by remember { mutableStateOf(vault.getAppleId().orEmpty()) }
    var passwordInput by remember { mutableStateOf("") }
    var twoFaInput by remember { mutableStateOf("") }
    var authMessage by remember {
        mutableStateOf(
            if (authManager.isSessionActive()) "Signed in: ${vault.getAppleId()}"
            else "Not signed in."
        )
    }
    var anisetteServer by remember { mutableStateOf(vault.getAnisetteServer()) }

    val ipaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                ipaInspector.importAndInspect(uri)
                    .onSuccess { record ->
                        dao.upsertIpa(record)
                        statusMessage = "Imported ${record.appName} ${record.version}."
                    }
                    .onFailure { err ->
                        statusMessage = "IPA import failed: ${err.message}"
                    }
            }
        }
    }

    var pendingExportPath by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        val source = pendingExportPath
        pendingExportPath = null
        if (uri != null && source != null) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    try {
                        val out = context.contentResolver.openOutputStream(uri)
                        if (out == null) {
                            false
                        } else {
                            out.use { o -> File(source).inputStream().use { it.copyTo(o) } }
                            true
                        }
                    } catch (_: Exception) {
                        false
                    }
                }
                statusMessage = if (saved) {
                    "Saved. If the file ends in .bin, rename it to .ipa."
                } else {
                    "Could not save the file."
                }
            }
        }
    }

    val tabItems = remember { DroidTab.entries.map { GlassTabItem(it.label, it.icon) } }

    Scaffold(
        containerColor = NavyBackground
    ) { innerPadding ->
        val headerGradient = Brush.verticalGradient(
            listOf(Color(0xFF0D1B33), NavyBackground)
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(headerGradient)
                .padding(innerPadding)
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 108.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ---- Header ----
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.droidsign_logo),
                        contentDescription = "DroidSign logo",
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "DroidSign",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = "IPA workspace for Android",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    StatusChip("v$versionName", ElectricBlue)
                }
            }

            val message = statusMessage
            if (message != null) {
                item {
                    DroidCard {
                        Text(message, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { statusMessage = null }) { Text("Dismiss") }
                    }
                }
            }

            when (selectedTab) {
                DroidTab.Dashboard -> {
                    item {
                        DroidCard {
                            SectionTitle("Device")
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = usbDevices.firstOrNull()?.deviceName ?: "No iPhone connected",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (usbDevices.isEmpty()) {
                                            "Plug in an iPhone with an OTG cable"
                                        } else {
                                            "Detected over USB"
                                        },
                                        color = TextSecondary,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                StatusChip(
                                    text = if (usbDevices.isEmpty()) "Not connected" else "Connected",
                                    color = if (usbDevices.isEmpty()) TextSecondary else StatusGreen
                                )
                            }
                        }
                    }
                    item {
                        DroidCard {
                            SectionTitle("Getting started")
                            Spacer(Modifier.height(4.dp))
                            StepRow(
                                number = 1,
                                title = "Import an IPA",
                                description = "${ipas.size} imported",
                                chipText = if (ipas.isEmpty()) "To do" else "Done",
                                chipColor = if (ipas.isEmpty()) StatusAmber else StatusGreen,
                                onClick = { selectedTab = DroidTab.Library }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            StepRow(
                                number = 2,
                                title = "Connect your iPhone",
                                description = "USB or Wi-Fi",
                                chipText = if (usbDevices.isNotEmpty() || wirelessHosts.isNotEmpty()) "Done" else "To do",
                                chipColor = if (usbDevices.isNotEmpty() || wirelessHosts.isNotEmpty()) StatusGreen else StatusAmber,
                                onClick = { selectedTab = DroidTab.Connect }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            StepRow(
                                number = 3,
                                title = "Sign in with Apple ID",
                                description = "Apple sends a code to your device",
                                chipText = if (signedIn) "Done" else "To do",
                                chipColor = if (signedIn) StatusGreen else StatusAmber,
                                onClick = { selectedTab = DroidTab.Certificates }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            StepRow(
                                number = 4,
                                title = "Sign and install",
                                description = "Not built yet",
                                chipText = "Planned",
                                chipColor = TextSecondary
                            )
                        }
                    }
                    if (installProgress.stage != "Idle") {
                        item {
                            DroidCard {
                                SectionTitle("Latest job")
                                Spacer(Modifier.height(4.dp))
                                Text(installProgress.stage, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { installProgress.fraction },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = ElectricBlue
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    installProgress.logMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                val staged = installProgress.stagedPath
                                if (staged != null) {
                                    Spacer(Modifier.height(10.dp))
                                    Button(
                                        onClick = {
                                            pendingExportPath = staged
                                            exportLauncher.launch(installProgress.stagedName ?: "staged.ipa")
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                                    ) {
                                        Text("Save staged IPA to device")
                                    }
                                }
                            }
                        }
                    }
                }

                DroidTab.Library -> {
                    item {
                        Button(
                            onClick = {
                                ipaPicker.launch(arrayOf("application/octet-stream", "application/zip", "*/*"))
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                        ) {
                            Text("Select IPA File")
                        }
                    }
                    if (ipas.isEmpty()) {
                        item {
                            DroidCard {
                                Text("No IPAs yet", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Tap Select IPA File to import one from your phone.",
                                    color = TextSecondary,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    items(ipas, key = { it.id }) { item: IpaRecord ->
                        DroidCard {
                            Text(item.appName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                            Text(
                                item.bundleId,
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusChip("v${item.version}", ElectricBlue)
                                StatusChip(
                                    if (item.minIosVersion == "Unknown") "iOS ?" else "iOS ${item.minIosVersion}+",
                                    TextSecondary
                                )
                                StatusChip("${item.fileSizeBytes / 1024} KB", TextSecondary)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Arch: ${item.architectures} • Frameworks: ${item.frameworksSummary}",
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            installManager.stageIpa(item)
                                            selectedTab = DroidTab.Dashboard
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                                ) {
                                    Text("Stage")
                                }
                                OutlinedButton(
                                    onClick = {
                                        pendingExportPath = item.localPath
                                        exportLauncher.launch("${safeFileName(item.appName)}.ipa")
                                    }
                                ) {
                                    Text("Save copy")
                                }
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            dao.deleteIpa(item.id)
                                            withContext(Dispatchers.IO) { File(item.localPath).delete() }
                                            storageRefresh += 1
                                        }
                                    }
                                ) {
                                    Text("Delete")
                                }
                            }
                        }
                    }
                }

                DroidTab.Connect -> {
                    item {
                        DroidCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("USB", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                StatusChip(
                                    "${usbDevices.size} found",
                                    if (usbDevices.isEmpty()) TextSecondary else StatusGreen
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Use an OTG data cable. Unlock the iPhone and tap Trust if asked. " +
                                    "Devices are detected only; transferring apps is not built yet.",
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = { usbRefresh += 1 }) {
                                Text("Refresh USB")
                            }
                        }
                    }
                    items(usbDevices, key = { it.usbPath }) { device ->
                        DroidCard {
                            Text(device.deviceName, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (device.hasPermission) "USB access granted" else "USB access not granted",
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (!device.hasPermission) {
                                Spacer(Modifier.height(6.dp))
                                Button(
                                    onClick = { usbManager.requestPermissionForPath(device.usbPath) },
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                                ) {
                                    Text("Grant USB access")
                                }
                            }
                        }
                    }
                    item {
                        DroidCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Wi-Fi", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                StatusChip("Experimental", StatusAmber)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Both devices must be on the same network. If scanning finds nothing, add the iPhone's IP address.",
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = { wirelessManager.startDiscovery() },
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                            ) {
                                Text("Scan Local Wi-Fi (mDNS)")
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = manualIp,
                                onValueChange = { manualIp = it },
                                label = { Text("Manual iPhone IP Address") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = {
                                    if (!wirelessManager.addManualHost(manualIp)) {
                                        statusMessage = "Enter a valid IP address."
                                    }
                                }
                            ) {
                                Text("Add Manual IP")
                            }
                        }
                    }
                    items(wirelessHosts, key = { it.hostAddress }) { host ->
                        DroidCard {
                            Text("${host.name} (${host.source})", fontWeight = FontWeight.SemiBold)
                            Text("${host.hostAddress}:${host.port}", color = TextSecondary)
                        }
                    }
                }

                DroidTab.Certificates -> {
                    item {
                        DroidCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Anisette server", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                StatusChip("Experimental", StatusAmber)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Android can't generate Apple's device-provisioning data itself, so sign-in " +
                                    "uses a community-run server for that one piece. It sees device identifiers, " +
                                    "never your Apple ID password.",
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = anisetteServer,
                                onValueChange = {
                                    anisetteServer = it
                                    vault.saveAnisetteServer(it.trim())
                                },
                                label = { Text("Server URL") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                com.droidsign.app.authentication.AnisetteClient.KNOWN_SERVERS.forEach { server ->
                                    OutlinedButton(onClick = {
                                        anisetteServer = server
                                        vault.saveAnisetteServer(server)
                                    }) {
                                        Text(server.removePrefix("https://"), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                    item {
                        DroidCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Apple Account", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                StatusChip("Experimental", StatusAmber)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(authMessage, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(10.dp))

                            if (authStage == AuthStage.Credentials) {
                                Text(
                                    "Step 1 of 2: enter your Apple ID. Apple then shows a code on your trusted iPhone or iPad. Wrong passwords can temporarily lock your Apple ID.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = appleIdInput,
                                    onValueChange = { appleIdInput = it },
                                    label = { Text("Apple ID Email") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = passwordInput,
                                    onValueChange = { passwordInput = it },
                                    label = { Text("Password (never saved)") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(10.dp))
                                Button(
                                    enabled = !authBusy,
                                    onClick = {
                                        scope.launch {
                                            authBusy = true
                                            val res = authManager.beginSignIn(appleIdInput, passwordInput)
                                            passwordInput = ""
                                            authMessage = describeAuth(res)
                                            if (res is AuthResult.TwoFactorRequired) {
                                                authStage = AuthStage.Code
                                            }
                                            if (res is AuthResult.Authenticated) {
                                                signedIn = true
                                            }
                                            authBusy = false
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                                ) {
                                    Text("Sign in")
                                }
                            } else {
                                Text(
                                    "Step 2 of 2: type the 6-digit code shown on your trusted device.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = twoFaInput,
                                    onValueChange = { twoFaInput = it.filter { c -> c.isDigit() }.take(6) },
                                    label = { Text("6-Digit Code") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = !authBusy,
                                        onClick = {
                                            scope.launch {
                                                authBusy = true
                                                val res = authManager.submitVerificationCode(twoFaInput)
                                                authMessage = describeAuth(res)
                                                if (res is AuthResult.Authenticated) {
                                                    twoFaInput = ""
                                                    authStage = AuthStage.Credentials
                                                    signedIn = true
                                                }
                                                authBusy = false
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                                    ) {
                                        Text("Verify")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            authManager.cancelSignIn()
                                            twoFaInput = ""
                                            authStage = AuthStage.Credentials
                                        }
                                    ) {
                                        Text("Back")
                                    }
                                }
                            }
                        }
                    }
                    item {
                        DroidCard {
                            Text("Local signing key", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Creates a key inside Android Keystore. It cannot be exported.",
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { statusMessage = certManager.prepareLocalSigningKey().statusNote }
                            ) {
                                Text("Generate Key")
                            }
                        }
                    }
                    item {
                        DroidCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Public certificates", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                StatusChip("Beta", StatusAmber)
                            }
                            Spacer(Modifier.height(4.dp))
                            if (certServerUrl.isBlank()) {
                                Text(
                                    "No certificate server is set. Add its address in Settings to see shared certificates.",
                                    color = TextSecondary,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(onClick = { selectedTab = DroidTab.Settings }) {
                                    Text("Open Settings")
                                }
                            } else {
                                Text(
                                    "Server: $certServerUrl",
                                    color = TextSecondary,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Spacer(Modifier.height(8.dp))
                                Button(
                                    enabled = !certsLoading,
                                    onClick = {
                                        scope.launch {
                                            certsLoading = true
                                            certClient.list(certServerUrl)
                                                .onSuccess { publicCerts = it }
                                                .onFailure { statusMessage = "Could not load certificates: ${it.message}" }
                                            certsLoading = false
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                                ) {
                                    Text(if (certsLoading) "Loading..." else "Refresh list")
                                }
                            }
                        }
                    }
                    if (certServerUrl.isNotBlank()) {
                        items(publicCerts, key = { it.id }) { cert: PublicCert ->
                            val already = importedCerts.any { it.id == cert.id }
                            DroidCard {
                                Text(cert.name, fontWeight = FontWeight.Bold)
                                Text(
                                    cert.team.ifBlank { "No team listed" },
                                    color = TextSecondary,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusChip(cert.type, ElectricBlue)
                                    StatusChip(
                                        if (cert.expiresAt == null) "No expiry" else "Expires ${cert.expiresAt}",
                                        TextSecondary
                                    )
                                    if (cert.hasProfile) StatusChip("Profile", StatusGreen)
                                }
                                if (cert.notes.isNotBlank()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(cert.notes, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                                }
                                Spacer(Modifier.height(8.dp))
                                Button(
                                    enabled = !already,
                                    onClick = {
                                        scope.launch {
                                            certClient.download(certServerUrl, cert.id, importedStore)
                                                .onSuccess {
                                                    importedCerts = importedStore.list()
                                                    statusMessage = "Imported ${it.name}."
                                                }
                                                .onFailure { statusMessage = "Download failed: ${it.message}" }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                                ) {
                                    Text(if (already) "Imported" else "Import")
                                }
                            }
                        }
                    }
                    if (importedCerts.isNotEmpty()) {
                        item {
                            DroidCard {
                                SectionTitle("On this phone")
                                Text(
                                    "Stored privately in the app. They will be used for signing once signing is built.",
                                    color = TextSecondary,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Spacer(Modifier.height(4.dp))
                                importedCerts.forEach { cert ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(cert.name, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                cert.team.ifBlank { cert.type },
                                                color = TextSecondary,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        TextButton(
                                            onClick = {
                                                importedStore.delete(cert.id)
                                                importedCerts = importedStore.list()
                                            }
                                        ) {
                                            Text("Delete")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                DroidTab.Installed -> {
                    if (installedApps.isEmpty()) {
                        item {
                            DroidCard {
                                Text("Nothing installed yet", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Installing to an iPhone is not built yet. Apps will appear here with their 7-day countdown.",
                                    color = TextSecondary,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    items(installedApps, key = { it.bundleId }) { app: InstalledAppRecord ->
                        DroidCard {
                            Text(app.appName, fontWeight = FontWeight.Bold)
                            Text(
                                "${app.bundleId} • v${app.version} • via ${app.transportUsed}",
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text("Remaining Personal Team lifetime: ${app.remainingDays()} days", color = ElectricBlue)
                        }
                    }
                }

                DroidTab.Settings -> {
                    settingsContent(
                        versionName = versionName,
                        versionCode = versionCode,
                        importedBytes = importedBytes,
                        stagedBytes = stagedBytes,
                        tapSoundEnabled = tapSoundOn,
                        onTapSoundChange = { on ->
                            tapSoundOn = on
                            settings.tapSoundEnabled = on
                            TapSound.enabled = on
                            if (on) TapSound.play()
                        },
                        certServerUrl = certServerUrl,
                        onSaveCertServer = { newUrl ->
                            val c = newUrl.trim()
                            if (c.isNotEmpty() && !AppSettings.isValidUrl(c)) {
                                statusMessage = "The certificate server address must start with https://"
                            } else {
                                settings.certServerUrl = c
                                certServerUrl = settings.certServerUrl
                                publicCerts = emptyList()
                                statusMessage = "Certificate server saved."
                            }
                        },
                        onOpenGithub = {
                            try {
                                uriHandler.openUri(GITHUB_URL)
                            } catch (_: Exception) {
                                statusMessage = "Could not open the browser."
                            }
                        },
                        onClearStaged = {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    File(context.filesDir, "staged_ipas").listFiles()?.forEach { it.delete() }
                                }
                                installManager.reset()
                                storageRefresh += 1
                                statusMessage = "Staged copies cleared."
                            }
                        },
                        onEraseCredentials = {
                            authManager.signOut()
                            signedIn = false
                            appleIdInput = ""
                            twoFaInput = ""
                            authStage = AuthStage.Credentials
                            authMessage = "Not signed in."
                            statusMessage = "All local credentials and Keystore signing keys erased."
                        }
                    )
                }
            }
        }

        GlassTabBar(
            items = tabItems,
            selectedIndex = selectedTab.ordinal,
            onSelect = { selectedTab = DroidTab.entries[it] },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
        }
    }
}
