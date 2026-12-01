package org.freesilicon.recall.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.freesilicon.recall.ui.theme.LabelRole
import org.freesilicon.recall.ui.theme.LabelText
import org.freesilicon.recall.ui.theme.ThemeChoice

/**
 * Matches RepoGlance's per-app theme chooser dialog (`Light`, `Dark`, `System default`,
 * `Cancel` / `OK`), applying via `UiModeManager.setApplicationNightMode`.
 */
@Composable
fun ChooseThemeDialog(
    current: ThemeChoice,
    onDismiss: () -> Unit,
    onConfirm: (ThemeChoice) -> Unit,
) {
    var pending by remember(current) { mutableStateOf(current) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Choose theme",
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column {
                ThemeChoice.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.RadioButton) { pending = option }
                            .padding(vertical = 8.dp),
                    ) {
                        RadioButton(
                            selected = pending == option,
                            onClick = null,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(pending) }) {
                LabelText("OK", LabelRole.BUTTON)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                LabelText("Cancel", LabelRole.BUTTON)
            }
        },
    )
}
