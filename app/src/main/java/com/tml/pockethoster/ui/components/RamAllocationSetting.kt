package com.tml.pockethoster.ui.components

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.service.LinuxTools
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// Shared by Server settings → Performance and the Create server wizard's Memory step.

/** The phone's RAM as Android reports it now (ActivityManager.MemoryInfo). */
data class PhoneRam(val totalBytes: Long, val availableBytes: Long)

fun readPhoneRam(context: Context): PhoneRam? = runCatching {
    val info = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
    PhoneRam(info.totalMem, info.availMem).takeIf { it.totalBytes > 0 }
}.getOrNull()

/**
 * RAM allocation for this server's .NET runtime (its GC heap limit): automatic (half the phone's
 * RAM, 768 MB–4 GB) or a chosen value from 768 MB to 16 GB. The phone's RAM is read when the
 * screen opens; values above ~70 % of it, and above all of it, are allowed but warned about.
 */
@Composable
fun RamAllocationSetting(
    automatic: Boolean,
    chosenMb: Int?,
    enabled: Boolean,
    onAutomaticChange: (Boolean) -> Unit,
    onChosenChange: (Int) -> Unit,
    /** Hide the slider while Automatic is on (the app picks the value then). */
    hideSliderWhenAutomatic: Boolean = false,
) {
    val context = LocalContext.current
    var phone by remember { mutableStateOf<PhoneRam?>(null) }
    LaunchedEffect(Unit) {
        while (isActive) {
            phone = withContext(Dispatchers.IO) { readPhoneRam(context) }
            delay(2_000L)
        }
    }
    val total = phone?.totalBytes
    val is32Bit = remember(context) { LinuxTools.targetArch(context)?.is64Bit == false }
    // Automatic follows the RAM free right now; the warnings below still compare to total RAM.
    val autoMb = MemoryAllocation.automaticMb(phone?.availableBytes, is32Bit = is32Bit)
    val shownMb = if (automatic) autoMb else MemoryAllocation.clamp(chosenMb ?: autoMb)
    val options = MemoryAllocation.options

    Text(
        text = phone?.let {
            stringResource(R.string.ram_phone_line, MemoryAllocation.gb(it.totalBytes, 1), MemoryAllocation.gb(it.availableBytes, 1))
        } ?: stringResource(R.string.ram_phone_unknown),
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Text(
        text = MemoryAllocation.label(shownMb),
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.ram_automatic_label),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.ram_automatic_hint, MemoryAllocation.label(autoMb)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = automatic,
            enabled = enabled,
            onCheckedChange = { on ->
                onAutomaticChange(on)
                if (!on && chosenMb == null) onChosenChange(autoMb)
            },
        )
    }
    if (!automatic || !hideSliderWhenAutomatic) {
        Slider(
            value = MemoryAllocation.indexOf(shownMb).toFloat(),
            onValueChange = { pos ->
                val i = pos.roundToInt().coerceIn(0, options.lastIndex)
                onChosenChange(options[i])
            },
            valueRange = 0f..options.lastIndex.toFloat(),
            steps = (options.size - 2).coerceAtLeast(0),
            enabled = enabled && !automatic,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = MemoryAllocation.label(MemoryAllocation.MIN_MB),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = MemoryAllocation.label(MemoryAllocation.MAX_MB),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    phone?.let { ram ->
        MemoryUsageBar(ram = ram, serverMb = shownMb)
    }
    when (MemoryAllocation.warning(shownMb, total)) {
        MemoryAllocation.Warning.HIGH -> Text(
            text = stringResource(R.string.ram_warning_high),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary,
        )
        MemoryAllocation.Warning.ABOVE_DEVICE -> Text(
            text = stringResource(R.string.ram_warning_above_device),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.error,
        )
        MemoryAllocation.Warning.NONE -> Unit
    }
    Text(
        text = stringResource(R.string.ram_allocation_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun MemoryUsageBar(ram: PhoneRam, serverMb: Int) {
    val breakdown = MemoryAllocation.breakdown(ram.totalBytes, ram.availableBytes, serverMb)
    val usedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val serverColor = if (breakdown.overAvailableBytes > 0L) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ram_bar_title),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.ram_bar_got, MemoryAllocation.formatBytes(breakdown.totalBytes)),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(trackColor),
            ) {
                if (breakdown.usedFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(breakdown.usedFraction)
                            .fillMaxHeight()
                            .background(usedColor),
                    )
                }
                if (breakdown.serverFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(breakdown.serverFraction)
                            .fillMaxHeight()
                            .background(serverColor),
                    )
                }
                if (breakdown.leftFraction > 0f) {
                    Spacer(modifier = Modifier.weight(breakdown.leftFraction))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LegendItem(
                    color = usedColor,
                    text = stringResource(R.string.ram_bar_using_system, MemoryAllocation.formatBytes(breakdown.usedNowBytes)),
                    modifier = Modifier.weight(1f),
                )
                LegendItem(
                    color = serverColor,
                    text = stringResource(R.string.ram_bar_server, MemoryAllocation.label(serverMb)),
                    modifier = Modifier.weight(1f),
                )
            }
            LegendItem(
                color = trackColor,
                text = if (breakdown.overAvailableBytes > 0L) {
                    stringResource(R.string.ram_bar_over, MemoryAllocation.formatBytes(breakdown.overAvailableBytes))
                } else {
                    stringResource(R.string.ram_bar_left, MemoryAllocation.formatBytes(breakdown.leftBytes))
                },
                textColor = if (breakdown.overAvailableBytes > 0L) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}

@Composable
private fun LegendItem(
    color: Color,
    text: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
        )
    }
}
