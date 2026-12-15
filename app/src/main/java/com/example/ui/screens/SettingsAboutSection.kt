package com.example.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Copyright
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.telemetry.RootState
import com.example.ui.TelemetryUiState
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Calendar

/**
 * Dedicated About section inside Settings displaying VoltScope's identity,
 * app description, developer attribution (ef1x), build info, and copyright notice.
 */
@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.settingsAboutItems(
    uiState: TelemetryUiState
) {
    val currentYear = Calendar.getInstance().get(Calendar.YEAR).coerceAtLeast(2026)

    // 1. App Identity & Description Card
    item(key = "about_app_card") {
        val sem = LocalTelemetryColors.current
        TelemetryCard(
            accentGlow = sem.pillAccent,
            modifier = Modifier.testTag("about_app_card")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    modifier = Modifier.size(54.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = sem.pillAccent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, sem.pillAccent.copy(alpha = 0.45f))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.ElectricBolt,
                            contentDescription = "VoltScope logo",
                            tint = sem.pillAccent,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "VoltScope",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        StatusPillBadge(
                            label = "v${BuildConfig.VERSION_NAME}",
                            color = sem.emerald
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Hardware Battery Telemetry & Power Lab",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = sem.border.copy(alpha = 0.45f))
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "About VoltScope",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "VoltScope is a precision Android battery telemetry and power diagnostics utility built for enthusiasts and rooted devices. It captures real-time voltage, current, wattage, temperature, and fuel-gauge capacity, tracks per-app consumption and wakelocks, archives interactive charge/discharge session graphs with automatic reboot recovery, and provides smart battery milestone alerts alongside optional root charge-limit controls.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AboutFeatureTag("Live Power Scope")
                AboutFeatureTag("Root Sysfs & Kernel")
                AboutFeatureTag("Session Graphs")
                AboutFeatureTag("Smart Charge Limits")
                AboutFeatureTag("Battery Alerts")
            }
        }
    }

    // 2. Developer & Build Information Card
    item(key = "about_developer_card") {
        val sem = LocalTelemetryColors.current
        val runtimeMode = when (uiState.rootInfo.state) {
            RootState.GRANTED -> "Root (${uiState.rootInfo.suVersion.ifBlank { "Superuser" }})"
            RootState.CHECKING -> "Probing root…"
            RootState.UNAVAILABLE -> "Standard Android API"
        }

        TelemetryCard(modifier = Modifier.testTag("about_developer_card")) {
            SectionHeader(
                title = "Developer & Build Info",
                subtitle = "Authorship and runtime environment",
                icon = Icons.Filled.Code,
                accentColor = sem.cyan
            )

            Spacer(modifier = Modifier.height(14.dp))

            AboutInfoRow(label = "Developer", value = "ef1x", emphasize = true)
            HorizontalDivider(
                color = sem.border.copy(alpha = 0.35f),
                modifier = Modifier.padding(vertical = 8.dp)
            )
            AboutInfoRow(
                label = "Version",
                value = "${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
            )
            HorizontalDivider(
                color = sem.border.copy(alpha = 0.35f),
                modifier = Modifier.padding(vertical = 8.dp)
            )
            AboutInfoRow(label = "Package", value = BuildConfig.APPLICATION_ID)
            HorizontalDivider(
                color = sem.border.copy(alpha = 0.35f),
                modifier = Modifier.padding(vertical = 8.dp)
            )
            AboutInfoRow(
                label = "Platform",
                value = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
            )
            HorizontalDivider(
                color = sem.border.copy(alpha = 0.35f),
                modifier = Modifier.padding(vertical = 8.dp)
            )
            AboutInfoRow(label = "Telemetry Mode", value = runtimeMode)
        }
    }

    // 3. Copyrights & Legal Card
    item(key = "about_copyright_card") {
        val sem = LocalTelemetryColors.current
        TelemetryCard(modifier = Modifier.testTag("about_copyright_card")) {
            SectionHeader(
                title = "Copyright & Notices",
                subtitle = "Ownership and software attribution",
                icon = Icons.Filled.Copyright,
                accentColor = sem.amber
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(sem.surfaceElevated.copy(alpha = 0.7f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = null,
                    tint = sem.amber,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "© $currentYear ef1x. All rights reserved.",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "VoltScope name, UI design, and telemetry architecture are developed and maintained by ef1x.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Built with Kotlin, Jetpack Compose, Material Design 3, AndroidX Room, and DataStore. Hardware readings reflect values reported by your device kernel and fuel-gauge IC; optional root charging controls operate strictly on user-enabled sysfs nodes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AboutFeatureTag(label: String) {
    val sem = LocalTelemetryColors.current
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = sem.surfaceElevated,
        border = BorderStroke(1.dp, sem.border.copy(alpha = 0.65f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
    emphasize: Boolean = false
) {
    val sem = LocalTelemetryColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = if (emphasize) {
                MaterialTheme.typography.titleSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                )
            } else {
                MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily)
            },
            color = if (emphasize) sem.cyan else MaterialTheme.colorScheme.onSurface
        )
    }
}
