package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MemoryScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val cloudSyncState by viewModel.cloudSyncState.collectAsStateWithLifecycle()

    var selectedCategory by remember { mutableStateOf<MemoryCategory?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var editingFact by remember { mutableStateOf<MemoryFactEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    val filtered = remember(memories, selectedCategory, searchQuery) {
        memories.filter { fact ->
            (selectedCategory == null || fact.category == selectedCategory!!.name) &&
                (searchQuery.isBlank() || fact.title.contains(searchQuery, true) || fact.content.contains(searchQuery, true) || fact.tagsCsv.contains(searchQuery, true))
        }
    }

    if (showAddDialog || editingFact != null) {
        MemoryEditorDialog(
            initial = editingFact,
            onDismiss = {
                showAddDialog = false
                editingFact = null
            },
            onSave = { fact ->
                viewModel.saveMemoryFact(fact)
                showAddDialog = false
                editingFact = null
            }
        )
    }

    Scaffold(
        containerColor = GhostPureBlack,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = GhostCrimson,
                contentColor = GhostWhite,
                modifier = Modifier.testTag("add_memory_fab")
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Remember Fact")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            GhostTopBar(
                title = "Personal Memory",
                subtitle = "Long-Term Assistant Vault • $cloudSyncState",
                onBack = onBack
            )

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search personal facts, preferences, vehicle, work...", color = GhostSilver) },
                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = GhostCrimsonBright) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                singleLine = true,
                colors = ghostTextFieldColors()
            )

            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("All (${memories.size})") }
                    )
                }
                items(MemoryCategory.entries) { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.label) }
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (filtered.isEmpty()) {
                    item {
                        GhostEmptyState(
                            icon = Icons.Outlined.Psychology,
                            title = "No Memory Facts Found",
                            message = "Tap + or say \"Remember this...\" in AI Chat / Ghost Voice to store personal facts.",
                            actionLabel = "Add Memory Fact",
                            onAction = { showAddDialog = true }
                        )
                    }
                }
                items(filtered, key = { it.id }) { fact ->
                    GhostCard(onClick = { editingFact = fact }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusBadge(label = fact.category, active = true, activeColor = GhostCrimsonBright)
                            IconButton(onClick = { viewModel.deleteMemoryFact(fact.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Forget Fact", tint = GhostSilver)
                            }
                        }
                        Text(fact.title, style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(fact.content, style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite)
                        if (fact.tagsCsv.isNotBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text("#${fact.tagsCsv}", style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryEditorDialog(
    initial: MemoryFactEntity?,
    onDismiss: () -> Unit,
    onSave: (MemoryFactEntity) -> Unit
) {
    var category by remember {
        mutableStateOf(MemoryCategory.entries.firstOrNull { it.name == initial?.category } ?: MemoryCategory.PERSONAL)
    }
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var content by remember { mutableStateOf(initial?.content.orEmpty()) }
    var tags by remember { mutableStateOf(initial?.tagsCsv.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GhostCharcoal,
        title = { Text(if (initial == null) "Remember Fact" else "Update Memory", color = GhostWhite) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(MemoryCategory.entries) { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.label) }
                        )
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, colors = ghostTextFieldColors())
                OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("Fact Details") }, minLines = 3, colors = ghostTextFieldColors())
                OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("Tags (comma separated)") }, colors = ghostTextFieldColors())
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && content.isNotBlank(),
                onClick = {
                    val fact = initial?.copy(
                        category = category.name,
                        title = title.trim(),
                        content = content.trim(),
                        tagsCsv = tags.trim()
                    ) ?: MemoryFactEntity(
                        category = category.name,
                        title = title.trim(),
                        content = content.trim(),
                        tagsCsv = tags.trim()
                    )
                    onSave(fact)
                }
            ) {
                Text("Save", color = GhostCrimsonBright)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = GhostSilver) }
        }
    )
}

@Composable
fun NotesTasksScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showNoteDialog by remember { mutableStateOf(false) }
    var showTaskDialog by remember { mutableStateOf(false) }

    if (showNoteDialog) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNoteDialog = false },
            containerColor = GhostCharcoal,
            title = { Text("New Note", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, colors = ghostTextFieldColors())
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Content") }, minLines = 4, colors = ghostTextFieldColors())
                }
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank(),
                    onClick = {
                        viewModel.saveNote(NoteEntity(title = title.trim(), content = body.trim()))
                        showNoteDialog = false
                    }
                ) { Text("Save", color = GhostCrimsonBright) }
            },
            dismissButton = { TextButton(onClick = { showNoteDialog = false }) { Text("Cancel", color = GhostSilver) } }
        )
    }

    if (showTaskDialog) {
        var title by remember { mutableStateOf("") }
        var notesText by remember { mutableStateOf("") }
        var priority by remember { mutableStateOf(TaskPriority.MEDIUM) }
        AlertDialog(
            onDismissRequest = { showTaskDialog = false },
            containerColor = GhostCharcoal,
            title = { Text("New Task", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Task Title") }, colors = ghostTextFieldColors())
                    OutlinedTextField(value = notesText, onValueChange = { notesText = it }, label = { Text("Notes") }, colors = ghostTextFieldColors())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TaskPriority.entries.forEach { p ->
                            FilterChip(selected = priority == p, onClick = { priority = p }, label = { Text(p.label) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank(),
                    onClick = {
                        viewModel.saveTask(TaskEntity(title = title.trim(), notes = notesText.trim(), priority = priority.name))
                        showTaskDialog = false
                    }
                ) { Text("Create", color = GhostCrimsonBright) }
            },
            dismissButton = { TextButton(onClick = { showTaskDialog = false }) { Text("Cancel", color = GhostSilver) } }
        )
    }

    Scaffold(
        containerColor = GhostPureBlack,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { if (selectedTab == 0) showTaskDialog = true else showNoteDialog = true },
                containerColor = GhostCrimson,
                contentColor = GhostWhite
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Add Item")
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            GhostTopBar(title = "Notes & Tasks", subtitle = "Offline-First + Cloud Synced", onBack = onBack)

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = GhostObsidian,
                contentColor = GhostWhite
            ) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Tasks (${tasks.size})") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Notes (${notes.size})") })
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (selectedTab == 0) {
                    if (tasks.isEmpty()) {
                        item {
                            GhostEmptyState(
                                icon = Icons.Outlined.Checklist,
                                title = "No Tasks Yet",
                                message = "Tap + to create a prioritized task.",
                                actionLabel = "Add Task",
                                onAction = { showTaskDialog = true }
                            )
                        }
                    }
                    items(tasks, key = { it.id }) { task ->
                        GhostCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = task.completed,
                                    onCheckedChange = { checked -> viewModel.saveTask(task.copy(completed = checked)) },
                                    colors = CheckboxDefaults.colors(checkedColor = GhostCrimson)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(task.title, style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                                    if (task.notes.isNotBlank()) {
                                        Text(task.notes, style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
                                    }
                                    Text("Priority: ${task.priority}", style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
                                }
                                IconButton(onClick = { viewModel.deleteTask(task.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete Task", tint = GhostSilver)
                                }
                            }
                        }
                    }
                } else {
                    if (notes.isEmpty()) {
                        item {
                            GhostEmptyState(
                                icon = Icons.Outlined.EditNote,
                                title = "No Notes Yet",
                                message = "Tap + to capture a quick note or briefing memo.",
                                actionLabel = "New Note",
                                onAction = { showNoteDialog = true }
                            )
                        }
                    }
                    items(notes, key = { it.id }) { note ->
                        GhostCard(accentBorder = note.pinned) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(note.title, style = MaterialTheme.typography.titleMedium, color = GhostWhite, modifier = Modifier.weight(1f))
                                Row {
                                    IconButton(onClick = { viewModel.saveNote(note.copy(pinned = !note.pinned)) }) {
                                        Icon(
                                            Icons.Outlined.PushPin,
                                            contentDescription = "Pin Note",
                                            tint = if (note.pinned) GhostCrimsonBright else GhostSilver
                                        )
                                    }
                                    IconButton(onClick = { viewModel.deleteNote(note.id) }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete Note", tint = GhostSilver)
                                    }
                                }
                            }
                            if (note.content.isNotBlank()) {
                                Text(note.content, style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RemindersScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    val events = remember { viewModel.comms.getUpcomingCalendarEvents() }
    val fmt = remember { SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()) }

    if (showCreate) {
        var title by remember { mutableStateOf("") }
        var minutesAhead by remember { mutableStateOf("15") }
        var repeat by remember { mutableStateOf(RepeatRule.ONCE) }
        AlertDialog(
            onDismissRequest = { showCreate = false },
            containerColor = GhostCharcoal,
            title = { Text("Schedule Reminder", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Reminder Title") }, colors = ghostTextFieldColors())
                    OutlinedTextField(value = minutesAhead, onValueChange = { minutesAhead = it }, label = { Text("Trigger in (minutes)") }, colors = ghostTextFieldColors())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RepeatRule.entries.forEach { r ->
                            FilterChip(selected = repeat == r, onClick = { repeat = r }, label = { Text(r.label) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank(),
                    onClick = {
                        val mins = minutesAhead.toLongOrNull()?.coerceAtLeast(1L) ?: 15L
                        viewModel.saveReminder(
                            ReminderEntity(
                                title = title.trim(),
                                triggerAtMillis = System.currentTimeMillis() + mins * 60_000L,
                                repeatRule = repeat.name
                            )
                        )
                        showCreate = false
                    }
                ) { Text("Schedule", color = GhostCrimsonBright) }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel", color = GhostSilver) } }
        )
    }

    Scaffold(
        containerColor = GhostPureBlack,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreate = true },
                containerColor = GhostCrimson,
                contentColor = GhostWhite
            ) {
                Icon(Icons.Outlined.AlarmAdd, contentDescription = "Add Reminder")
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            GhostTopBar(
                title = "Reminders & Calendar",
                subtitle = "Exact Alarm Scheduling & Agenda",
                onBack = onBack,
                actions = {
                    IconButton(onClick = {
                        viewModel.comms.openCalendarInsertIntent("GHOST Scheduled Event", System.currentTimeMillis() + 3600_000L)
                    }) {
                        Icon(Icons.Outlined.Event, contentDescription = "Add Calendar Event", tint = GhostCrimsonBright)
                    }
                }
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (reminders.isEmpty()) {
                    item {
                        GhostEmptyState(
                            icon = Icons.Outlined.Alarm,
                            title = "No Reminders Scheduled",
                            message = "Tap + to schedule an exact AlarmManager reminder.",
                            actionLabel = "Schedule Reminder",
                            onAction = { showCreate = true }
                        )
                    }
                }
                items(reminders, key = { it.id }) { rem ->
                    GhostCard(accentBorder = rem.enabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rem.title, style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                                Text(
                                    "${fmt.format(Date(rem.triggerAtMillis))} • ${rem.repeatRule}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = GhostCrimsonBright
                                )
                            }
                            Switch(
                                checked = rem.enabled,
                                onCheckedChange = { enabled -> viewModel.saveReminder(rem.copy(enabled = enabled)) },
                                colors = SwitchDefaults.colors(checkedThumbColor = GhostWhite, checkedTrackColor = GhostCrimson)
                            )
                            IconButton(onClick = { viewModel.deleteReminder(rem.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete Reminder", tint = GhostSilver)
                            }
                        }
                    }
                }

                item {
                    GhostCard {
                        Text("Device Calendar Agenda (${events.size})", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        Spacer(modifier = Modifier.height(6.dp))
                        if (events.isEmpty()) {
                            Text(
                                "No upcoming calendar events or Calendar permission not granted.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = GhostSilver
                            )
                        } else {
                            events.forEach { ev ->
                                Text(
                                    "• ${ev.title} (${fmt.format(Date(ev.startMillis))})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = GhostOffWhite,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
