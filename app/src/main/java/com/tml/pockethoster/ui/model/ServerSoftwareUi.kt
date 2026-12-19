package com.tml.pockethoster.ui.model

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeveloperBoard
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.VideogameAsset
import androidx.compose.ui.graphics.vector.ImageVector
import com.tml.pockethoster.R
import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize

fun ServerSoftware.labelRes(): Int = when (this) {
    ServerSoftware.TERRARIA -> R.string.server_type_terraria
    ServerSoftware.TMODLOADER -> R.string.server_type_tmodloader
}

fun ServerSoftware.descriptionRes(): Int = when (this) {
    ServerSoftware.TERRARIA -> R.string.server_type_terraria_description
    ServerSoftware.TMODLOADER -> R.string.server_type_tmodloader_description
}

fun ServerSoftware.icon(): ImageVector = when (this) {
    ServerSoftware.TERRARIA -> Icons.Outlined.VideogameAsset
    ServerSoftware.TMODLOADER -> Icons.Outlined.Extension
}

fun WorldSize.labelRes(): Int = when (this) {
    WorldSize.SMALL -> R.string.world_size_small
    WorldSize.MEDIUM -> R.string.world_size_medium
    WorldSize.LARGE -> R.string.world_size_large
}

fun WorldDifficulty.labelRes(): Int = when (this) {
    WorldDifficulty.NORMAL -> R.string.difficulty_normal
    WorldDifficulty.EXPERT -> R.string.difficulty_expert
    WorldDifficulty.MASTER -> R.string.difficulty_master
    WorldDifficulty.JOURNEY -> R.string.difficulty_journey
}

fun LinuxEnvironment.labelRes(): Int = when (this) {
    LinuxEnvironment.DEBIAN_13 -> R.string.linux_debian_13
    LinuxEnvironment.UBUNTU_24_04 -> R.string.linux_ubuntu_24_04
}

fun LinuxEnvironment.descriptionRes(): Int = when (this) {
    LinuxEnvironment.DEBIAN_13 -> R.string.linux_debian_13_description
    LinuxEnvironment.UBUNTU_24_04 -> R.string.linux_ubuntu_24_04_description
}

fun LinuxEnvironment.icon(): ImageVector = when (this) {
    LinuxEnvironment.DEBIAN_13 -> Icons.Outlined.Terminal
    LinuxEnvironment.UBUNTU_24_04 -> Icons.Outlined.DeveloperBoard
}

/** Short software name for cards and summaries: "tModLoader", "Terraria". */
fun ServerSoftware.shortLabelRes(): Int = when (this) {
    ServerSoftware.TERRARIA -> R.string.card_software_terraria
    ServerSoftware.TMODLOADER -> R.string.card_software_tml
}
