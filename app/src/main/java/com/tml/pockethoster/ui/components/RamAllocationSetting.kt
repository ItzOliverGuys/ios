package com.tml.pockethoster.ui.components

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.tml.pockethoster.R
import com.tml.pockethoster.linux.MemoryAllocation
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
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
 * RAM, 768 MB–4 GB) or a chosen value from 512 MB to 16 GB. The phone's RAM is read when the
 * screen opens; values above ~70 % of it, and above all of it, are allowed but warned about.
 */
@Composable
fun RamAllocationSetting(
    automatic: Boolean,
    chosenMb: Int?,
    enabled: Boolean,
    onAutomaticChange: (Boolean) -> Unit,
    onChosenChange: (Int) -> Unit,
) {
    val context = LocalContext.current
    var phone by remember { mutableStateOf<PhoneRam?>(null) }
    LaunchedEffect(Unit) { phone = withContext(Dispatchers.IO) { readPhoneRam(context) } }
    val total = phone?.totalBytes
    val autoMb = MemoryAllocation.automaticMb(total)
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
