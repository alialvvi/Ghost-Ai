package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel

@Composable
fun MacroAutomationScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val macros by viewModel.macros.collectAsStateWithLifecycle()
    val logs by viewModel.automationLogs.collectAsStateWithLifecycle()
    val lastReport by viewModel.lastMacroReport.collectAsStateWithLifecycle()

    var showCreator by remember { mutableStateOf(false) }

    if (showCreator) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        var stepType by remember { mutableStateOf("SPEAK") }
        var stepArg by remember { mutableStateOf("Systems online.") }
        var confirm by remember { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { showCreator = false },
            containerColor = GhostCharcoal,
            title = { Text("Create Custom Macro", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Macro Name") }, colors = ghostTextFieldColors())
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Description") }, colors = ghostTextFieldColors())
                    Text("Action Step", style = MaterialTheme.typography.labelMedium, color = GhostWhite)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("SPEAK", "DND_ON", "FLASHLIGHT_ON", "OPEN_APP").forEach { type ->
                            FilterChip(selected = stepType == type, onClick = { stepType = type }, label = { Text(type) })
                        }
                    }
                    OutlinedTextField(value = stepArg, onValueChange = { stepArg = it }, label = { Text("Step Argument (Text / App Name)") }, colors = ghostTextFieldColors())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = confirm, onCheckedChange = { confirm = it })
                        Text("Require confirmation before running", color = GhostWhite)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        viewModel.saveCustomMacro(name, desc, stepType, stepArg, confirm)
                        showCreator = false
                    }
                ) { Text("Save Macro", color = GhostCrimsonBright) }
            },
            dismissButton = { TextButton(onClick = { showCreator = false }) { Text("Cancel", color = GhostSilver) } }
        )
    }

    Scaffold(
        containerColor = GhostPureBlack,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreator = true },
                containerColor = GhostCrimson,
                contentColor = GhostWhite
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Create Custom Macro")
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            GhostTopBar(
                title = "Macro Automation",
                subtitle = "Briefing Presets, Focus Routines & History",
                onBack = onBack,
                actions = {
                    IconButton(onClick = { viewModel.stopMacro() }) {
                        Icon(Icons.Outlined.StopCircle, contentDescription = "Stop Active Macro", tint = GhostCrimsonBright)
                    }
                }
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (lastReport != null) {
                    item {
                        GhostCard(accentBorder = true) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Last Run: ${lastReport!!.macroName}", style = MaterialTheme.typography.titleMedium, color = GhostCrimsonBright)
                                TextButton(onClick = { viewModel.clearMacroReport() }) { Text("Dismiss") }
                            }
                            Text(lastReport!!.summary, style = MaterialTheme.typography.bodyMedium, color = GhostWhite)
                        }
                    }
                }

                items(macros, key = { it.id }) { macro ->
                    GhostCard(accentBorder = macro.isBuiltIn) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusBadge(
                                label = if (macro.isBuiltIn) "PRESET • ${macro.category}" else "CUSTOM",
                                active = true,
                                activeColor = if (macro.isBuiltIn) GhostCrimsonBright else GhostSilver
                            )
                            if (!macro.isBuiltIn) {
                                IconButton(onClick = { viewModel.deleteMacro(macro.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete Macro", tint = GhostSilver)
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(macro.name, style = MaterialTheme.typography.titleLarge, color = GhostWhite)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(macro.description, style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GhostPrimaryButton(
                                text = "Run Macro",
                                icon = Icons.Outlined.PlayArrow,
                                modifier = Modifier.weight(1f),
                                onClick = { viewModel.triggerMacro(macro) }
                            )
                            GhostOutlinedButton(
                                text = "Stop",
                                icon = Icons.Outlined.Stop,
                                onClick = { viewModel.stopMacro() }
                            )
                        }
                    }
                }

                item {
                    if (logs.isEmpty()) {
                        GhostEmptyState(
                            icon = Icons.Outlined.History,
                            title = "No Macro Runs Logged Yet",
                            message = "Execute a preset or custom routine above to log activity."
                        )
                    } else {
                        GhostCard {
                            Text("Automation History (${logs.size})", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                            Spacer(modifier = Modifier.height(6.dp))
                            logs.take(10).forEach { log ->
                                Text(
                                    "[${log.source} • ${log.status}] ${log.summary}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = GhostOffWhite,
                                    modifier = Modifier.padding(vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
