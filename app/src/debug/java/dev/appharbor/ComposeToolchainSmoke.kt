package dev.appharbor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

@Preview(showBackground = true)
@Composable
internal fun ComposeToolchainSmoke() {
    val options = listOf("All", "User", "System")
    var selectedIndex by rememberSaveable { mutableIntStateOf(0) }

    MaterialExpressiveTheme(
        colorScheme = darkColorScheme(),
        motionScheme = MotionScheme.expressive()
    ) {
        Surface {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                ButtonGroup(
                    overflowIndicator = { menuState ->
                        ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
                    }
                ) {
                    options.forEachIndexed { index, label ->
                        customItem(
                            buttonGroupContent = {
                                ToggleButton(
                                    checked = selectedIndex == index,
                                    onCheckedChange = { selectedIndex = index },
                                    shapes = when (index) {
                                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        options.lastIndex ->
                                            ButtonGroupDefaults.connectedTrailingButtonShapes()
                                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                    },
                                    modifier = Modifier.semantics { role = Role.RadioButton }
                                ) {
                                    Text(label)
                                }
                            },
                            menuContent = {
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = { selectedIndex = index }
                                )
                            }
                        )
                    }
                }

                ExtendedFloatingActionButton(
                    onClick = {},
                    icon = { Text("+") },
                    text = { Text("Import APK") }
                )
            }
        }
    }
}
