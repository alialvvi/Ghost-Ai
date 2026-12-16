package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel
import java.text.NumberFormat
import java.util.Locale

enum class WorkspaceModule(
    val title: String,
    val subtitle: String,
    val icon: ImageVector
) {
    CODING("Coding Studio", "Generate, debug, explain & save", Icons.Outlined.Code),
    STUDY("Study Workspace", "Flashcards, quiz & whiteboard", Icons.Outlined.School),
    DOCUMENTS("Documents Vault", "PDF, DOCX, XLSX & export PDF", Icons.Outlined.Description),
    MARKETS("Markets Workspace", "Spot tickers & AI research", Icons.Outlined.ShowChart),
    MARKETING("Marketing Studio", "Hooks, captions & calendar", Icons.Outlined.Campaign),
    VISUAL_SCAN("Visual Scan", "Photo Picker OCR & object ID", Icons.Outlined.ImageSearch),
    WIKI("Living Wiki", "Local & synced knowledge base", Icons.Outlined.MenuBook),
    CAMERA_ACTION("Camera Action", "Launch Camera Intelligence", Icons.Outlined.PhotoCamera)
}

@Composable
fun WorkspacesScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit,
    onOpenCamera: () -> Unit
) {
    var activeModule by remember { mutableStateOf<WorkspaceModule?>(null) }

    if (activeModule != null) {
        BackHandler { activeModule = null }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .navigationBarsPadding()
    ) {
        GhostTopBar(
            title = activeModule?.title ?: "AI Workspaces",
            subtitle = activeModule?.subtitle ?: "8 Specialized Productivity Studios",
            onBack = {
                if (activeModule != null) activeModule = null else onBack()
            }
        )

        when (activeModule) {
            null -> WorkspacesHubGrid(
                onSelect = { mod ->
                    if (mod == WorkspaceModule.CAMERA_ACTION) {
                        onOpenCamera()
                    } else {
                        activeModule = mod
                    }
                }
            )
            WorkspaceModule.CODING -> CodingStudioView(viewModel)
            WorkspaceModule.STUDY -> StudyWorkspaceView(viewModel)
            WorkspaceModule.DOCUMENTS -> DocumentsVaultView(viewModel)
            WorkspaceModule.MARKETS -> MarketsWorkspaceView(viewModel)
            WorkspaceModule.MARKETING -> MarketingStudioView(viewModel)
            WorkspaceModule.VISUAL_SCAN -> VisualScanStudioView(viewModel)
            WorkspaceModule.WIKI -> LivingWikiStudioView(viewModel)
            WorkspaceModule.CAMERA_ACTION -> {}
        }
    }
}

@Composable
private fun WorkspacesHubGrid(onSelect: (WorkspaceModule) -> Unit) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val cols = if (maxWidth >= 700.dp) 3 else 2
        LazyVerticalGrid(
            columns = GridCells.Fixed(cols),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(WorkspaceModule.entries) { mod ->
                GhostCard(
                    accentBorder = mod == WorkspaceModule.CODING || mod == WorkspaceModule.STUDY,
                    onClick = { onSelect(mod) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("workspace_${mod.name.lowercase()}")
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(GhostCrimsonSubtle)
                            .border(1.dp, GhostCrimson.copy(alpha = 0.5f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(mod.icon, contentDescription = mod.title, tint = GhostCrimsonBright)
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(mod.title, style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(mod.subtitle, style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
                }
            }
        }
    }
}

@Composable
private fun CodingStudioView(viewModel: GhostViewModel) {
    val context = LocalContext.current
    val sessions by viewModel.codingSessions.collectAsStateWithLifecycle()
    val output by viewModel.codingOutput.collectAsStateWithLifecycle()
    val busy by viewModel.codingBusy.collectAsStateWithLifecycle()

    val languages = listOf("Kotlin", "Python", "TypeScript", "SQL", "Bash", "C++")
    val tasks = listOf("Generate", "Debug", "Fix Error", "Explain")

    var selectedLang by remember { mutableStateOf("Kotlin") }
    var selectedTask by remember { mutableStateOf("Generate") }
    var sessionTitle by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    val exportCodeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            val payload = buildString {
                if (code.isNotBlank()) append(code).append("\n\n")
                if (output.isNotBlank()) append("// --- AI Output ---\n").append(output)
            }
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GhostCard(accentBorder = true) {
            Text("Language & Mode", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                languages.forEach { lang ->
                    FilterChip(selected = selectedLang == lang, onClick = { selectedLang = lang }, label = { Text(lang) })
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tasks.forEach { t ->
                    FilterChip(selected = selectedTask == t, onClick = { selectedTask = t }, label = { Text(t) })
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = sessionTitle,
                onValueChange = { sessionTitle = it },
                label = { Text("Session Title") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                colors = ghostTextFieldColors()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text("Instruction / Error Summary") },
                modifier = Modifier.fillMaxWidth(),
                colors = ghostTextFieldColors()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                label = { Text("Code / Stacktrace Editor") },
                textStyle = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily, color = GhostWhite),
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                colors = ghostTextFieldColors()
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostPrimaryButton(
                    text = if (busy) "Running..." else "Run AI",
                    icon = Icons.Outlined.PlayArrow,
                    enabled = !busy && (prompt.isNotBlank() || code.isNotBlank()),
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.runCodingStudioTask(selectedTask, selectedLang, code, prompt) }
                )
                GhostOutlinedButton(
                    text = "Save",
                    icon = Icons.Outlined.Save,
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.saveCodingSession(sessionTitle, selectedLang, code, output) }
                )
            }
            if (code.isNotBlank() || output.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                GhostOutlinedButton(
                    text = "Export Snippet File",
                    icon = Icons.Outlined.Download,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { exportCodeLauncher.launch("${sessionTitle.ifBlank { "ghost_code" }}.txt") }
                )
            }
        }

        if (busy) {
            GhostLoadingBanner(message = "Running $selectedTask in $selectedLang...")
        }

        if (output.isNotBlank()) {
            GhostCard(accentBorder = true) {
                Text("Studio Output", style = MaterialTheme.typography.titleMedium, color = GhostCrimsonBright)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = output,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                    color = GhostWhite
                )
            }
        }

        if (sessions.isNotEmpty()) {
            GhostCard {
                Text("Saved Sessions (${sessions.size})", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(8.dp))
                sessions.take(8).forEach { s ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                sessionTitle = s.title
                                selectedLang = s.language
                                code = s.code
                            }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(s.title, style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                            Text(s.language, style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
                        }
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Load session", tint = GhostSilver)
                    }
                }
            }
        }
    }
}

@Composable
private fun StudyWorkspaceView(viewModel: GhostViewModel) {
    val pack by viewModel.studyPack.collectAsStateWithLifecycle()
    val busy by viewModel.studyBusy.collectAsStateWithLifecycle()
    val studyError by viewModel.studyError.collectAsStateWithLifecycle()

    var topic by remember { mutableStateOf("") }
    var difficulty by remember { mutableStateOf("Intermediate") }
    var activeCardIdx by remember { mutableIntStateOf(0) }
    var cardFlipped by remember { mutableStateOf(false) }
    var selectedAnswers by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    var strokes by remember { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var boardSize by remember { mutableStateOf(IntSize(600, 360)) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GhostCard(accentBorder = true) {
            Text("Concept Explainer, Flashcards & Quiz", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = topic,
                onValueChange = { topic = it },
                label = { Text("Study Topic (e.g., Quantum Entanglement, Coroutines)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                colors = ghostTextFieldColors()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Beginner", "Intermediate", "Advanced").forEach { lvl ->
                    FilterChip(selected = difficulty == lvl, onClick = { difficulty = lvl }, label = { Text(lvl) })
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            GhostPrimaryButton(
                text = if (busy) "Building Study Pack..." else "Generate Study Pack",
                icon = Icons.Outlined.AutoAwesome,
                enabled = !busy && topic.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    activeCardIdx = 0
                    cardFlipped = false
                    selectedAnswers = emptyMap()
                    viewModel.generateStudyPack(topic, difficulty)
                }
            )
            if (!studyError.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                GhostErrorBanner(message = studyError!!)
            }
        }

        if (busy) {
            GhostLoadingBanner(message = "Synthesizing study guide, flashcards, and quiz...")
        }

        GhostCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Interactive Whiteboard", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                TextButton(onClick = { strokes = emptyList(); currentStroke = emptyList() }) {
                    Text("Clear", color = GhostCrimsonBright)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GhostPureBlack)
                    .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(12.dp))
                    .onSizeChanged { boardSize = it }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { start -> currentStroke = listOf(start) },
                            onDrag = { change, _ ->
                                change.consume()
                                currentStroke = currentStroke + change.position
                            },
                            onDragEnd = {
                                if (currentStroke.isNotEmpty()) {
                                    strokes = strokes + listOf(currentStroke)
                                    currentStroke = emptyList()
                                }
                            }
                        )
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val all = strokes + if (currentStroke.isNotEmpty()) listOf(currentStroke) else emptyList()
                    all.forEach { pts ->
                        if (pts.size > 1) {
                            val path = Path().apply {
                                moveTo(pts.first().x, pts.first().y)
                                pts.drop(1).forEach { lineTo(it.x, it.y) }
                            }
                            drawPath(
                                path = path,
                                color = GhostCrimsonBright,
                                style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                    }
                }
                if (strokes.isEmpty() && currentStroke.isEmpty()) {
                    Text(
                        "Draw equations, diagrams, or notes here...",
                        color = GhostDimGrey,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            GhostOutlinedButton(
                text = "Explain Whiteboard with AI",
                icon = Icons.Outlined.Psychology,
                enabled = !busy && strokes.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val bmp = renderStrokesBitmap(boardSize, strokes)
                    viewModel.explainWhiteboardBitmap(bmp)
                }
            )
        }

        pack?.let { p ->
            GhostCard(accentBorder = true) {
                Text(p.topic, style = MaterialTheme.typography.titleLarge, color = GhostCrimsonBright)
                Spacer(modifier = Modifier.height(6.dp))
                Text(p.summary, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
            }

            if (p.flashcards.isNotEmpty()) {
                val safeIdx = activeCardIdx.coerceIn(0, p.flashcards.lastIndex)
                val card = p.flashcards[safeIdx]
                GhostCard(onClick = { cardFlipped = !cardFlipped }, accentBorder = cardFlipped) {
                    Text(
                        "Flashcard ${safeIdx + 1}/${p.flashcards.size} • ${if (cardFlipped) "ANSWER" else "PROMPT"} (Tap to flip)",
                        style = MaterialTheme.typography.labelSmall,
                        color = GhostCrimsonBright
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (cardFlipped) card.back else card.front,
                        style = MaterialTheme.typography.titleMedium,
                        color = GhostWhite
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(
                            enabled = safeIdx > 0,
                            onClick = { activeCardIdx = safeIdx - 1; cardFlipped = false }
                        ) { Text("Previous", color = GhostOffWhite) }
                        TextButton(
                            enabled = safeIdx < p.flashcards.lastIndex,
                            onClick = { activeCardIdx = safeIdx + 1; cardFlipped = false }
                        ) { Text("Next", color = GhostCrimsonBright) }
                    }
                }
            }

            if (p.quiz.isNotEmpty()) {
                GhostCard {
                    Text("Interactive Quiz", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    Spacer(modifier = Modifier.height(8.dp))
                    p.quiz.forEachIndexed { qIdx, q ->
                        Text("${qIdx + 1}. ${q.question}", style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                        Spacer(modifier = Modifier.height(4.dp))
                        val chosen = selectedAnswers[qIdx]
                        q.options.forEachIndexed { oIdx, opt ->
                            val isCorrect = chosen != null && oIdx == q.correctIndex
                            val isWrongChoice = chosen == oIdx && oIdx != q.correctIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { selectedAnswers = selectedAnswers + (qIdx to oIdx) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = chosen == oIdx, onClick = { selectedAnswers = selectedAnswers + (qIdx to oIdx) })
                                Text(
                                    opt,
                                    color = when {
                                        isCorrect -> GhostSuccess
                                        isWrongChoice -> GhostCrimsonBright
                                        else -> GhostOffWhite
                                    },
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                        if (chosen != null && q.explanation.isNotBlank()) {
                            Text(q.explanation, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }
            }

            if (p.studyPlanSteps.isNotEmpty()) {
                GhostCard {
                    Text("Study Plan", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    Spacer(modifier = Modifier.height(6.dp))
                    p.studyPlanSteps.forEachIndexed { i, step ->
                        Text("${i + 1}. $step", style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite)
                    }
                }
            }
        }
    }
}

private fun renderStrokesBitmap(size: IntSize, strokes: List<List<Offset>>): Bitmap {
    val w = size.width.coerceIn(320, 1200)
    val h = size.height.coerceIn(200, 900)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    canvas.drawColor(android.graphics.Color.WHITE)
    val paint = AndroidPaint().apply {
        color = android.graphics.Color.BLACK
        strokeWidth = 6f
        style = AndroidPaint.Style.STROKE
        strokeCap = AndroidPaint.Cap.ROUND
        isAntiAlias = true
    }
    strokes.forEach { pts ->
        if (pts.size > 1) {
            val path = AndroidPath().apply {
                moveTo(pts.first().x, pts.first().y)
                pts.drop(1).forEach { lineTo(it.x, it.y) }
            }
            canvas.drawPath(path, paint)
        }
    }
    return bmp
}

@Composable
private fun DocumentsVaultView(viewModel: GhostViewModel) {
    val doc by viewModel.importedDocument.collectAsStateWithLifecycle()
    val summary by viewModel.documentSummary.collectAsStateWithLifecycle()
    val busy by viewModel.documentBusy.collectAsStateWithLifecycle()

    var pdfTitle by remember { mutableStateOf("GHOST Brief") }
    var pdfBody by remember { mutableStateOf("") }

    val openDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.inspectDocumentUri(uri)
    }

    val createPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) viewModel.exportTextAsPdf(uri, pdfTitle, pdfBody)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GhostCard(accentBorder = true) {
            Text("Inspect PDF, DOCX, XLSX & Text", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Uses Android Storage Access Framework (zero broad storage permissions).",
                style = MaterialTheme.typography.bodyMedium,
                color = GhostSilver
            )
            Spacer(modifier = Modifier.height(10.dp))
            GhostPrimaryButton(
                text = "Import Document",
                icon = Icons.Outlined.UploadFile,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    openDocLauncher.launch(
                        arrayOf(
                            "application/pdf",
                            "text/*",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "*/*"
                        )
                    )
                }
            )
        }

        if (busy) {
            GhostLoadingBanner(message = "Processing document...")
        }

        doc?.let { d ->
            GhostCard {
                Text(d.fileName, style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Text("${d.mimeType.ifBlank { "Document" }} • ${d.pageCount} page(s)", style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
                Spacer(modifier = Modifier.height(8.dp))
                if (d.pdfPreviewBitmap != null) {
                    Image(
                        bitmap = d.pdfPreviewBitmap.asImageBitmap(),
                        contentDescription = "PDF first page preview",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Fit
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Text(d.extractedText.take(1200), style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite)
                Spacer(modifier = Modifier.height(10.dp))
                GhostPrimaryButton(
                    text = if (busy) "Summarizing..." else "AI Summarize & Extract Actions",
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { viewModel.summarizeImportedDocument() }
                )
            }
        }

        if (summary.isNotBlank()) {
            GhostCard(accentBorder = true) {
                Text("Document AI Summary", style = MaterialTheme.typography.titleMedium, color = GhostCrimsonBright)
                Spacer(modifier = Modifier.height(6.dp))
                Text(summary, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
            }
        }

        GhostCard {
            Text("Create & Export PDF", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = pdfTitle,
                onValueChange = { pdfTitle = it },
                label = { Text("PDF Title") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                colors = ghostTextFieldColors()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = pdfBody,
                onValueChange = { pdfBody = it },
                label = { Text("PDF Body Content") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp),
                colors = ghostTextFieldColors()
            )
            Spacer(modifier = Modifier.height(10.dp))
            GhostOutlinedButton(
                text = "Export as PDF",
                icon = Icons.Outlined.PictureAsPdf,
                enabled = pdfBody.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = { createPdfLauncher.launch("${pdfTitle.ifBlank { "ghost_doc" }}.pdf") }
            )
        }
    }
}

@Composable
private fun MarketsWorkspaceView(viewModel: GhostViewModel) {
    val snapshot by viewModel.marketSnapshot.collectAsStateWithLifecycle()
    val research by viewModel.marketResearch.collectAsStateWithLifecycle()
    val busy by viewModel.marketBusy.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("NVDA & Bitcoin macro outlook") }

    LaunchedEffect(Unit) {
        if (snapshot == null) viewModel.refreshMarkets()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GhostCard(accentBorder = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = GhostWarning)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Market Data Notice", style = MaterialTheme.typography.titleMedium, color = GhostWarning)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                snapshot?.sourceNotice ?: "Quotes come from public feeds and may be delayed or unavailable offline. Educational research only — not financial advice.",
                style = MaterialTheme.typography.bodyMedium,
                color = GhostOffWhite
            )
            Spacer(modifier = Modifier.height(10.dp))
            GhostOutlinedButton(
                text = if (busy) "Refreshing..." else "Refresh Spot Feed",
                icon = Icons.Outlined.Refresh,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                onClick = { viewModel.refreshMarkets() }
            )
        }

        if (snapshot != null && snapshot!!.tickers.isNotEmpty()) {
            val nf = remember { NumberFormat.getCurrencyInstance(Locale.US) }
            GhostCard {
                Text("Spot Crypto Feed", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(8.dp))
                snapshot!!.tickers.forEach { t ->
                    val pos = t.change24h >= 0
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(t.symbol, style = MaterialTheme.typography.titleMedium, color = GhostWhite, fontWeight = FontWeight.Bold)
                            Text(t.id.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelSmall, color = GhostSilver)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(nf.format(t.priceUsd), style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                            Text(
                                "${if (pos) "+" else ""}${String.format(Locale.US, "%.2f", t.change24h)}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (pos) GhostSuccess else GhostCrimsonBright
                            )
                        }
                    }
                }
            }
        }

        GhostCard {
            Text("AI Stock & Crypto Research", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Asset, Ticker or Macro Topic") },
                modifier = Modifier.fillMaxWidth(),
                colors = ghostTextFieldColors()
            )
            Spacer(modifier = Modifier.height(8.dp))
            GhostPrimaryButton(
                text = if (busy) "Researching..." else "Analyze Thesis & Risks",
                enabled = !busy && query.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = { viewModel.researchMarketAsset(query) }
            )
        }

        if (busy) {
            GhostLoadingBanner(message = "Compiling market thesis & risk brief...")
        }

        if (research.isNotBlank()) {
            GhostCard(accentBorder = true) {
                Text("Research Brief", style = MaterialTheme.typography.titleMedium, color = GhostCrimsonBright)
                Spacer(modifier = Modifier.height(6.dp))
                Text(research, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
            }
        }
    }
}
