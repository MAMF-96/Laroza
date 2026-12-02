package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.DomainSyncState
import com.example.model.MirrorCandidate
import com.example.model.MirrorHealth
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonRose
import com.example.ui.theme.EmeraldLinked
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.SubtleBorder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DomainSyncScreen(
    syncState: DomainSyncState,
    onForceAutoLink: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDiscovering = syncState.health == MirrorHealth.DISCOVERING

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBackground),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Laroza Auto-Linker",
                    style = MaterialTheme.typography.headlineMedium
                )
                Text(
                    text = "Automatically follows domain shifts, probes mirror networks, and blocks non-Laroza browsing.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                border = BorderStroke(1.dp, SubtleBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Link,
                                contentDescription = null,
                                tint = CrimsonRose
                            )
                            Text(
                                text = "Active Laroza Endpoint",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = when (syncState.health) {
                                MirrorHealth.LINKED -> EmeraldLinked.copy(alpha = 0.16f)
                                MirrorHealth.REDIRECTED -> ChampagneGold.copy(alpha = 0.16f)
                                MirrorHealth.DISCOVERING -> CrimsonRose.copy(alpha = 0.16f)
                                MirrorHealth.OFFLINE -> MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                            }
                        ) {
                            Text(
                                text = syncState.health.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = when (syncState.health) {
                                    MirrorHealth.LINKED -> EmeraldLinked
                                    MirrorHealth.REDIRECTED -> ChampagneGold
                                    MirrorHealth.DISCOVERING -> CrimsonRose
                                    MirrorHealth.OFFLINE -> MaterialTheme.colorScheme.error
                                },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(
                        text = syncState.activeDomain.ifBlank { "Scanning for active Laroza mirror…" },
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = syncState.discoveryMethod,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = EmeraldLinked
                        )
                        Text(
                            text = "Locked strictly to verified Laroza domains",
                            style = MaterialTheme.typography.labelLarge,
                            color = EmeraldLinked
                        )
                    }

                    Button(
                        onClick = onForceAutoLink,
                        enabled = !isDiscovering,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("auto_link_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = CrimsonRose)
                    ) {
                        if (isDiscovering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Discovering New Address…")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoFixHigh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Auto-Link New Domain Now")
                        }
                    }
                }
            }
        }

        if (syncState.discoveryLogs.isNotEmpty()) {
            item {
                Text(
                    text = "Discovery Telemetry",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = ObsidianSurfaceElevated),
                    border = BorderStroke(1.dp, SubtleBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        syncState.discoveryLogs.forEach { logLine ->
                            Text(
                                text = "> $logLine",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Router,
                    contentDescription = null,
                    tint = ChampagneGold,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Checked Mirror Pool (${syncState.verifiedMirrors.size})",
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }

        items(syncState.verifiedMirrors, key = { it.baseUrl }) { mirror ->
            MirrorRowCard(
                mirror = mirror,
                isActive = mirror.baseUrl == syncState.activeDomain
            )
        }
    }
}

@Composable
private fun MirrorRowCard(
    mirror: MirrorCandidate,
    isActive: Boolean
) {
    val timeText = if (mirror.lastCheckedEpochMs > 0L) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(mirror.lastCheckedEpochMs))
    } else {
        "--"
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) ObsidianSurfaceElevated else ObsidianSurface
        ),
        border = BorderStroke(1.dp, if (isActive) CrimsonRose else SubtleBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (mirror.isReachable) EmeraldLinked
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        )
                )
                Column {
                    Text(
                        text = mirror.baseUrl.removePrefix("https://"),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${mirror.source} • checked $timeText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (mirror.isReachable && mirror.latencyMs > 0) {
                    Text(
                        text = "${mirror.latencyMs}ms",
                        style = MaterialTheme.typography.labelMedium,
                        color = EmeraldLinked
                    )
                } else {
                    Text(
                        text = "Offline",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isActive) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Active mirror",
                        tint = CrimsonRose,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
