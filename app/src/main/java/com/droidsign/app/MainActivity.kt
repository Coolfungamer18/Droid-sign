package com.droidsign.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droidsign.app.app_refresh.AppRefreshWorker
import com.droidsign.app.authentication.AppleAuthManager
import com.droidsign.app.authentication.AuthResult
import com.droidsign.app.certificates.CertificateManager
import com.droidsign.app.database.DroidSignDatabase
import com.droidsign.app.database.InstalledAppRecord
import com.droidsign.app.database.IpaRecord
import com.droidsign.app.installation.InstallationManager
import com.droidsign.app.ipa_manager.IpaInspector
import com.droidsign.app.ipa_signer.IpaSignerEngine
import com.droidsign.app.security.SecureVaultManager
import com.droidsign.app.ui.DroidSignTheme
import com.droidsign.app.ui.ElectricBlue
import com.droidsign.app.ui.NavyBackground
import com.droidsign.app.ui.NavyCard
import com.droidsign.app.ui.NavySurface
import com.droidsign.app.ui.TextSecondary
import com.droidsign.app.usb_connection.UsbDeviceManager
import com.droidsign.app.wireless_connection.WirelessDeviceManager
import kotlinx.coroutines.launch

enum class DroidTab(val label: String, val icon: ImageVector) {
    Dashboard("Home", Icons.Default.Dashboard),
    Library("IPAs", Icons.Default.FolderOpen),
    Connect("Connect", Icons.Default.Cable),
    Certificates("Certs", Icons.Default.VerifiedUser),
    Installed("Apps", Icons.Default.Apps),
    Settings("Settings", Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        AppRefreshWorker.scheduleDailyCheck(this)

        val db = DroidSignDatabase.getInstance(this)
        val vault = SecureVaultManager(this)
        val authManager = AppleAuthManager(vault)
        val certManager = CertificateManager(vault)
        val ipaInspector = IpaInspector(this)
        val signerEngine = IpaSignerEngine(this)
        val usbManager = UsbDeviceManager(this)
        val wirelessManager = WirelessDeviceManager(this)
        val installManager = InstallationManager(db.dao(), signerEngine, certManager)

        setContent {
            DroidSignTheme {
                DroidSignApp(
                    dao = db.dao(),
                    vault = vault,
                    authManager = authManager,
                    certManager = certManager,
                    ipaInspector = ipaInspector,
                    usbManager = usbManager,
                    wirelessManager = wirelessManager,
                    installManager = installManager
                )
            }
        }
    }
}

@Composable
private fun DroidSignApp(
    dao: com.droidsign.app.database.DroidSignDao,
    vault: SecureVaultManager,
    authManager: AppleAuthManager,
    certManager: CertificateManager,
    ipaInspector: IpaInspector,
    usbManager: UsbDeviceManager,
    wirelessManager: WirelessDeviceManager,
    installManager: InstallationManager
) {
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableStateOf(DroidTab.Dashboard) }
    val ipas by dao.observeIpas().collectAsState(initial = emptyList())
    val installedApps by dao.observeInstalledApps().collectAsState(initial = emptyList())
    val wirelessHosts by wirelessManager.hosts.collectAsState()
    val installProgress by installManager.progress.collectAsState()

    val usbDevices = remember(selectedTab) { usbManager.findConnectedAppleUsbDevices() }
    var manualIp by remember { mutableStateOf("") }
    var appleIdInput by remember { mutableStateOf(vault.getAppleId().orEmpty()) }
    var passwordInput by remember { mutableStateOf("") }
    var twoFaInput by remember { mutableStateOf("") }
    var authStatusText by remember {
        mutableStateOf(
            if (authManager.isSessionActive()) "Signed in: ${vault.getAppleId()}"
            else "Not signed in (Personal Team free account)"
        )
    }

    val ipaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                ipaInspector.importAndInspect(uri).onSuccess { record ->
                    dao.upsertIpa(record)
                }.onFailure { err ->
                    authStatusText = "IPA import error: ${err.message}"
                }
            }
        }
    }

    Scaffold(
        containerColor = NavyBackground,
        bottomBar = {
            NavigationBar(containerColor = NavySurface) {
                DroidTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label, maxLines = 1) }
                    )
                }
            }
        }
    ) { innerPadding ->
        val headerGradient = Brush.verticalGradient(
            listOf(Color(0xFF0D1B33), NavyBackground)
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(headerGradient)
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    text = "DroidSign",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = ElectricBlue
                )
                Text(
                    text = "Android-to-iPhone IPA Sideloading Workspace",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }

            when (selectedTab) {
                DroidTab.Dashboard -> {
                    item {
                        DroidCard {
                            Text("Connected iPhone (USB)", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = usbDevices.firstOrNull()?.deviceName ?: "No iPhone detected on USB Host",
                                color = TextSecondary
                            )
                            Spacer(Modifier.height(6.dp))
                            Text("Imported IPAs: ${ipas.size} • Tracked Apps: ${installedApps.size}")
                            Text(
                                text = "Free Personal Team profiles expire after 7 days.",
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (installProgress.stage != "Idle") {
                        item {
                            DroidCard {
                                Text("Pipeline: ${installProgress.stage}", fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { installProgress.fraction },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = ElectricBlue
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(installProgress.logMessage, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                        }
                    }
                }

                DroidTab.Library -> {
                    item {
                        Button(
                            onClick = { ipaPicker.launch(arrayOf("application/octet-stream", "application/zip", "*/*")) },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                        ) {
                            Text("Select IPA File")
                        }
                    }
                    items(ipas, key = { it.id }) { item: IpaRecord ->
                        DroidCard {
                            Text(item.appName, fontWeight = FontWeight.Bold)
                            Text("${item.bundleId} • v${item.version} • min iOS ${item.minIosVersion}", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            Text("Arch: ${item.architectures} • Frameworks: ${item.frameworksSummary}", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    scope.launch {
                                        val targetId = usbDevices.firstOrNull()?.deviceName ?: "target_iphone"
                                        installManager.runInstallPipeline(item, targetId, "USB")
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                            ) {
                                Text("Sign & Stage Install")
                            }
                        }
                    }
                }

                DroidTab.Connect -> {
                    item {
                        DroidCard {
                            Text("USB Host & Wireless Discovery", fontWeight = FontWeight.SemiBold)
                            Text("USB iPhones found: ${usbDevices.size}", color = TextSecondary)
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
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = { wirelessManager.addManualHost(manualIp) }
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
                            Text("Apple Account & Personal Team", fontWeight = FontWeight.SemiBold)
                            Text(authStatusText, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = appleIdInput,
                                onValueChange = { appleIdInput = it },
                                label = { Text("Apple ID Email") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = passwordInput,
                                onValueChange = { passwordInput = it },
                                label = { Text("Password (never saved)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = twoFaInput,
                                onValueChange = { twoFaInput = it },
                                label = { Text("6-Digit 2FA Code") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val res = authManager.signIn(appleIdInput, passwordInput, twoFaInput)
                                            passwordInput = ""
                                            authStatusText = when (res) {
                                                is AuthResult.Authenticated -> "Signed in: ${res.appleId} (${res.teamName})"
                                                is AuthResult.TwoFactorRequired -> res.message
                                                is AuthResult.Error -> "Error: ${res.reason}"
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                                ) {
                                    Text("Authenticate")
                                }
                                Button(
                                    onClick = {
                                        val status = certManager.prepareLocalSigningKey()
                                        authStatusText = status.statusNote
                                    }
                                ) {
                                    Text("Generate Key")
                                }
                            }
                        }
                    }
                }

                DroidTab.Installed -> {
                    items(installedApps, key = { it.bundleId }) { app: InstalledAppRecord ->
                        DroidCard {
                            Text(app.appName, fontWeight = FontWeight.Bold)
                            Text("${app.bundleId} • v${app.version} • via ${app.transportUsed}", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            Text("Remaining Personal Team lifetime: ${app.remainingDays()} days", color = ElectricBlue)
                        }
                    }
                }

                DroidTab.Settings -> {
                    item {
                        DroidCard {
                            Text("Security & Credentials", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Private keys remain in Android Keystore. No credentials are sent to third-party servers.",
                                color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    authManager.signOut()
                                    appleIdInput = ""
                                    twoFaInput = ""
                                    authStatusText = "All local credentials and Keystore signing keys erased."
                                }
                            ) {
                                Text("Erase Local Credentials & Keys")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DroidCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = NavyCard)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            content()
        }
    }
}
