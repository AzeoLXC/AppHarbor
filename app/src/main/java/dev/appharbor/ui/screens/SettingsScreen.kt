package dev.appharbor.ui.screens

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.appharbor.AppSettings
import dev.appharbor.BuildConfig
import dev.appharbor.ThemeMode
import dev.appharbor.ui.components.AppIcons
import dev.appharbor.ui.components.ScreenHeader
import dev.appharbor.ui.components.SectionCard

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ScreenHeader(
            title = "Settings",
            subtitle = "Choose what appears in the app inventory."
        )

        SectionCard(title = "Inventory") {
            SettingSwitchRow(
                title = "Include system apps",
                subtitle = "Show built-in and updated system packages.",
                checked = settings.includeSystem,
                onCheckedChange = {
                    onSettingsChange(settings.copy(includeSystem = it))
                }
            )
            SettingSwitchRow(
                title = "Include disabled apps",
                subtitle = "Keep disabled packages visible in the inventory.",
                checked = settings.includeDisabled,
                onCheckedChange = {
                    onSettingsChange(settings.copy(includeDisabled = it))
                }
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Default sort",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Choose how Apps orders the inventory.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SegmentedOptions(
                    options = listOf(false to "Name", true to "Recent"),
                    selected = settings.sortByRecent,
                    onSelect = {
                        onSettingsChange(settings.copy(sortByRecent = it))
                    }
                )
            }
        }

        SectionCard(title = "Appearance") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Theme",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Follow the system or keep AppHarbor light or dark.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SegmentedOptions(
                    options = listOf(
                        ThemeMode.SYSTEM to "System",
                        ThemeMode.LIGHT to "Light",
                        ThemeMode.DARK to "Dark"
                    ),
                    selected = settings.themeMode,
                    onSelect = {
                        onSettingsChange(settings.copy(themeMode = it))
                    }
                )
            }
            val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            SettingSwitchRow(
                title = "Dynamic color",
                subtitle = if (dynamicSupported) {
                    "Use colors from the device wallpaper."
                } else {
                    "Requires Android 12 or newer. AppHarbor colors are used."
                },
                checked = settings.dynamicColor && dynamicSupported,
                enabled = dynamicSupported,
                onCheckedChange = {
                    onSettingsChange(settings.copy(dynamicColor = it))
                }
            )
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            )
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    AppIcons.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = "AppHarbor ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Android app inventory and package utility.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.55f)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .semantics { contentDescription = title }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(3.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled
        )
    }
}

@Composable
private fun <T> SegmentedOptions(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    ButtonGroup(
        overflowIndicator = { menuState ->
            ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        options.forEachIndexed { index, (value, label) ->
            customItem(
                buttonGroupContent = {
                    ToggleButton(
                        checked = selected == value,
                        onCheckedChange = { onSelect(value) },
                        shapes = when (index) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            options.lastIndex ->
                                ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .semantics {
                                role = Role.RadioButton
                                this.selected = selected == value
                                contentDescription = label
                            }
                    ) {
                        Text(label, maxLines = 1)
                    }
                },
                menuContent = {
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = { onSelect(value) }
                    )
                }
            )
        }
    }
}
