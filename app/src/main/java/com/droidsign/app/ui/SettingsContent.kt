package com.droidsign.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droidsign.app.R

fun LazyListScope.settingsContent(
    versionName: String,
    versionCode: Long,
    importedBytes: Long,
    stagedBytes: Long,
    tapSoundEnabled: Boolean,
    onTapSoundChange: (Boolean) -> Unit,
    certServerUrl: String,
    onSaveCertServer: (String) -> Unit,
    onOpenGithub: () -> Unit,
    onClearStaged: () -> Unit,
    onEraseCredentials: () -> Unit
) {
    // ---- About ----
    item {
        DroidCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.droidsign_logo),
                    contentDescription = "DroidSign logo",
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(18.dp))
                )
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("DroidSign", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Version $versionName", color = ElectricBlue, fontWeight = FontWeight.SemiBold)
                    Text("Build $versionCode", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Pre-release software. Some features are unfinished; see Feature status below.",
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onOpenGithub) { Text("Project page on GitHub") }
        }
    }

    // ---- Quick guide ----
    item {
        DroidCard {
            SectionTitle("Quick guide")
            Text("Tap a step to read it.", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(4.dp))
            GuideItem(
                "1. Import an IPA",
                "Open the IPAs tab, tap Select IPA File and pick an .ipa from your phone. " +
                    "DroidSign reads the app name, bundle ID, version and minimum iOS version. " +
                    "Use Save copy to export the file or Delete to remove it."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            GuideItem(
                "2. Connect your iPhone",
                "USB: use an OTG-capable data cable, unlock the iPhone and tap Trust if asked. " +
                    "Then open Connect, tap Refresh USB and Grant USB access. " +
                    "Wi-Fi: put both devices on the same network and tap Scan, or type the iPhone's IP address. " +
                    "Right now devices are only detected; apps are not transferred yet."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            GuideItem(
                "3. Apple account",
                "Open Certs and enter your Apple ID and password. Apple then sends a 6-digit code to your " +
                    "trusted device, which you type in step 2. This uses Apple's real sign-in protocol, " +
                    "reverse-engineered rather than officially supported, so it can break if Apple changes " +
                    "something; try a spare Apple ID first if you have one. The account needs a trusted " +
                    "iPhone or iPad (SMS-only accounts are not supported yet), and repeated wrong " +
                    "passwords can temporarily lock it. " +
                    "A free Apple ID limits apps to 7 days; a paid developer account lasts a year."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            GuideItem(
                "4. Stage and save",
                "In IPAs tap Stage, then use Save staged IPA to device on the Home tab. " +
                    "The copy is unsigned, so an iPhone will not install it yet."
            )
        }
    }

    // ---- Feature status ----
    item {
        DroidCard {
            SectionTitle("Feature status")
            Spacer(Modifier.height(4.dp))
            StatusRow("IPA import and details", "Working", StatusGreen)
            StatusRow("Save IPA copy to device", "Working", StatusGreen)
            StatusRow("USB iPhone detection", "Working", StatusGreen)
            StatusRow("Wi-Fi discovery", "Experimental", StatusAmber)
            StatusRow("Apple ID sign-in", "Experimental", StatusAmber)
            StatusRow("Public certificates", "Beta", StatusAmber)
            StatusRow("Code signing", "Planned", TextSecondary)
            StatusRow("Install to iPhone", "Planned", TextSecondary)
            StatusRow("Auto-refresh before expiry", "Planned", TextSecondary)
        }
    }

    // ---- Sound ----
    item {
        DroidCard {
            SectionTitle("Sound")
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Tap sounds", fontWeight = FontWeight.SemiBold)
                    Text(
                        "A soft click when you tap tabs and buttons. Follows your phone's silent mode.",
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = tapSoundEnabled, onCheckedChange = onTapSoundChange)
            }
        }
    }

    // ---- Certificate server ----
    item {
        var certServer by remember { mutableStateOf(certServerUrl) }
        DroidCard {
            SectionTitle("Certificate server")
            Spacer(Modifier.height(4.dp))
            Text(
                "The address of your DroidSign certificate server (see the backend folder), for example " +
                    "https://certs.example.com. The Certs tab uses it to list and download shared certificates. " +
                    "Leave empty if you do not use one. Plain http:// only works for localhost.",
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = certServer,
                onValueChange = { certServer = it },
                label = { Text("Server address") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { onSaveCertServer(certServer) }) {
                Text("Save")
            }
        }
    }

    // ---- Storage ----
    item {
        DroidCard {
            SectionTitle("Storage")
            Spacer(Modifier.height(4.dp))
            InfoRow("Imported IPAs", formatBytes(importedBytes))
            InfoRow("Staged copies", formatBytes(stagedBytes))
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onClearStaged, enabled = stagedBytes > 0L) {
                Text("Clear staged copies")
            }
        }
    }

    // ---- Privacy ----
    item {
        DroidCard {
            SectionTitle("Privacy and security")
            Spacer(Modifier.height(4.dp))
            Text(
                "Your password is never stored or sent to Apple in the clear: sign-in uses SRP, a " +
                    "protocol that proves you know the password without transmitting it. Session data " +
                    "is kept in Android Keystore-backed encrypted storage. Signing in makes network " +
                    "requests to Apple's servers and to a community anisette server you choose on the " +
                    "Certs tab. The Certs tab also contacts the certificate server you set in Settings, if any. " +
                    "No other screen makes network requests.",
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onEraseCredentials,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusRed)
            ) {
                Text("Erase credentials and keys")
            }
        }
    }

    // ---- Troubleshooting ----
    item {
        DroidCard {
            SectionTitle("Troubleshooting")
            Spacer(Modifier.height(4.dp))
            GuideItem(
                "iPhone not detected over USB",
                "Your phone must support USB host (OTG) mode. Use a data cable, not a charge-only one. " +
                    "Unlock the iPhone, tap Trust, then tap Refresh USB. If nothing appears, try another cable or adapter."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            GuideItem(
                "No iPhone found on Wi-Fi",
                "Both devices must be on the same network and the iPhone awake. Discovery does not always " +
                    "find iPhones; if so, add its IP address under Manual IP. You can find it on the iPhone " +
                    "in Settings, Wi-Fi, then the info button next to your network."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            GuideItem(
                "Saved file ends in .bin",
                "Some file managers add .bin to saved files. Rename the file so it ends in .ipa."
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            GuideItem(
                "IPA import failed",
                "The file must be a real .ipa, a zip containing Payload/YourApp.app. " +
                    "IPAs downloaded from the App Store are usually encrypted and cannot be used for sideloading."
            )
        }
    }
}
