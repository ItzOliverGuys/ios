package com.tml.pockethoster.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.compat.CompatStatus
import com.tml.pockethoster.compat.ComponentState
import com.tml.pockethoster.compat.Recommendation
import com.tml.pockethoster.compat.RequiredComponent
import com.tml.pockethoster.compat.RuntimeType
import com.tml.pockethoster.install.Bytes
import com.tml.pockethoster.install.component

/**
 * The Recommendation card of the Create wizard: the recommended version, runtime, Linux
 * environment and architecture check for the current choice, what it needs (installed or not),
 * the status chip, warnings and why. Nothing here installs on its own: Install opens a
 * confirmation, and "Use recommended" only changes the wizard's selection.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecommendationSection(
    recommendation: Recommendation?,
    installsLoaded: Boolean,
    /** Null when the recommendation is already what the wizard has selected. */
    onUseRecommended: (() -> Unit)?,
    onInstall: (RequiredComponent) -> Unit,
    onOpenInstallations: () -> Unit,
    message: String?,
) {
    Text(
        text = stringResource(R.string.recommendation_section),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("recommendation"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        if (recommendation == null || !installsLoaded) {
            Text(
                text = stringResource(R.string.recommendation_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            return@Surface
        }
        val r = recommendation
        var showWhy by rememberSaveable { mutableStateOf(false) }
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lightbulb, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.recommendation_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                CompatStatusChip(r.status)
            }

            RecRow(
                stringResource(R.string.recommendation_version),
                r.recommendedVersion?.let {
                    it + if (r.recommendedVersionInstalled) " · " + stringResource(R.string.recommendation_installed) else ""
                } ?: stringResource(R.string.recommendation_none),
            )
            if (r.selectedVersion != null && r.selectedVersion != r.recommendedVersion) {
                RecRow(
                    stringResource(R.string.recommendation_selected),
                    r.selectedVersion + (r.selectedStatus?.let { " · ${it.label}" } ?: ""),
                )
            }
            RecRow(
                stringResource(R.string.recommendation_runtime),
                when (r.runtimeType) {
                    null -> stringResource(R.string.recommendation_unknown)
                    RuntimeType.DOTNET -> ".NET ${r.runtimeVersion}"
                    else -> "${r.runtimeType.label} · ${r.runtimeVersion}"
                },
            )
            RecRow(
                stringResource(R.string.recommendation_linux),
                "${r.distro.component.displayName} · ${r.distroStatus.label}",
            )
            RecRow(
                stringResource(R.string.recommendation_architecture),
                "${r.architecture.deviceArch ?: "?"} · ${r.architecture.status.label}",
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = stringResource(R.string.recommendation_components),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            r.components.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = c.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = componentLine(c),
                            style = MaterialTheme.typography.bodySmall,
                            color = when (c.state) {
                                ComponentState.INSTALLED -> MaterialTheme.colorScheme.primary
                                ComponentState.CANNOT_INSTALL, ComponentState.NOT_AVAILABLE -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    if (c.canInstall) {
                        TextButton(onClick = { onInstall(c) }) {
                            Text(
                                if (c.dependencySet != null) {
                                    stringResource(R.string.deps_install)
                                } else {
                                    stringResource(R.string.recommendation_install, c.artifact?.version.orEmpty())
                                },
                            )
                        }
                    }
                }
            }

            if (r.warnings.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                r.warnings.forEach { w ->
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(
                            Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp).padding(top = 2.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(w, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            if (showWhy) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    stringResource(R.string.recommendation_why),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                r.why.forEach { SmallText(it) }
                if (r.dependencies.isNotEmpty()) {
                    Text(
                        stringResource(R.string.recommendation_dependencies),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    r.dependencies.forEach { SmallText("• $it") }
                }
                r.memoryNote?.let { SmallText(it) }
                Text(
                    stringResource(R.string.recommendation_sources, r.researchedOn),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                r.sources.forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            message?.let { SmallText(it) }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onUseRecommended != null) {
                    OutlinedButton(onClick = onUseRecommended) { Text(stringResource(R.string.recommendation_use)) }
                }
                TextButton(onClick = { showWhy = !showWhy }) {
                    Text(stringResource(if (showWhy) R.string.recommendation_hide_why else R.string.recommendation_show_why))
                }
                TextButton(onClick = onOpenInstallations) { Text(stringResource(R.string.create_open_installations)) }
            }
        }
    }
}

/** Asks before anything is downloaded; the install itself goes through InstallationManager. */
@Composable
internal fun RecommendationInstallDialog(
    component: RequiredComponent,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val artifact = component.artifact ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.recommendation_install_title, artifact.component.displayName, artifact.version)) },
        text = {
            Text(
                stringResource(
                    R.string.recommendation_install_message,
                    artifact.sizeBytes?.let { Bytes.format(it) } ?: stringResource(R.string.recommendation_size_unknown),
                    artifact.sourceName,
                ),
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.recommendation_install_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Confirms an apt install of distribution packages from the Recommendation card. */
@Composable
internal fun RecommendationPackagesDialog(
    component: RequiredComponent,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val distro = component.component?.displayName.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.deps_confirm_title, component.dependencySet?.title.orEmpty(), distro)) },
        text = { Text(stringResource(R.string.deps_confirm_message, component.missingPackages.joinToString(), distro)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.deps_install)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun componentLine(c: RequiredComponent): String {
    val base = when (c.state) {
        ComponentState.INSTALLED -> stringResource(R.string.recommendation_state_installed, c.installedVersion.orEmpty())
        ComponentState.MISSING -> c.recommendedVersion?.let { stringResource(R.string.recommendation_state_missing, it) }
            ?: c.state.label
        else -> c.state.label
    }
    return listOfNotNull(base, c.note).joinToString(" · ")
}

@Composable
private fun RecRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1.6f),
        )
    }
}

@Composable
private fun SmallText(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun CompatStatusChip(status: CompatStatus) {
    val (container, content) = when (status) {
        CompatStatus.VERIFIED, CompatStatus.SUPPORTED -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        CompatStatus.UNSUPPORTED -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        CompatStatus.UNVERIFIED -> Color.Transparent to MaterialTheme.colorScheme.tertiary
        CompatStatus.UNKNOWN -> Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = container,
        border = if (container == Color.Transparent) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
    ) {
        Text(
            text = status.label,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
