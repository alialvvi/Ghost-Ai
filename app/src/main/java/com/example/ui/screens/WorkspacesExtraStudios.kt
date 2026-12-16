package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MarketingStudioView(viewModel: GhostViewModel) {
    val campaign by viewModel.marketingCampaign.collectAsStateWithLifecycle()
    val busy by viewModel.marketingBusy.collectAsStateWithLifecycle()

    var product by remember { mutableStateOf("") }
    var goal by remember { mutableStateOf("Launch awareness & conversions") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GhostCard(accentBorder = true) {
            Text("Campaign Builder", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = product,
                onValueChange = { product = it },
                label = { Text("Product, Brand or Offer") },
                modifier = Modifier.fillMaxWidth(),
                colors = ghostTextFieldColors()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = goal,
                onValueChange = { goal = it },
                label = { Text("Campaign Goal & Audience") },
                modifier = Modifier.fillMaxWidth(),
                colors = ghostTextFieldColors()
            )
            Spacer(modifier = Modifier.height(10.dp))
            GhostPrimaryButton(
                text = if (busy) "Generating Campaign..." else "Build Campaign Kit",
                icon = Icons.Outlined.Campaign,
                enabled = !busy && product.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = { viewModel.generateMarketingCampaign(product, goal) }
            )
        }

        if (busy) {
            GhostLoadingBanner(message = "Generating hooks, captions & campaign calendar...")
        }

        campaign?.let { c ->
            GhostCard(accentBorder = true) {
                Text(c.campaignName, style = MaterialTheme.typography.titleLarge, color = GhostCrimsonBright)
                Text("Audience: ${c.targetAudience}", style = MaterialTheme.typography.labelMedium, color = GhostSilver)
                Spacer(modifier = Modifier.height(8.dp))
                Text("Hooks", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                c.hooks.forEach { h -> Text("• $h", style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite) }
                Spacer(modifier = Modifier.height(10.dp))
                Text("Social Captions", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                c.captions.forEach { cap -> Text("— $cap", style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite) }
            }

            GhostCard {
                Text("Content Calendar", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(8.dp))
                c.calendarDays.forEach { day ->
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        Text("${day.day} • ${day.channel}", style = MaterialTheme.typography.labelLarge, color = GhostCrimsonBright)
                        Text(day.deliverable, style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Executive Report", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Text(c.reportSummary, style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
            }
        }
    }
}

@Composable
fun VisualScanStudioView(viewModel: GhostViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val output by viewModel.visualScanOutput.collectAsStateWithLifecycle()
    val busy by viewModel.visualScanBusy.collectAsStateWithLifecycle()

    var selectedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var customPrompt by remember { mutableStateOf("") }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                }
                selectedBitmap = bmp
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
            Text("Android Photo Picker Visual Scan", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Select any photo privately using Android's system Photo Picker (no broad media storage permission required).",
                style = MaterialTheme.typography.bodyMedium,
                color = GhostSilver
            )
            Spacer(modifier = Modifier.height(10.dp))
            GhostPrimaryButton(
                text = "Pick Image from Gallery",
                icon = Icons.Outlined.PhotoLibrary,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            )
        }

        if (selectedBitmap == null) {
            GhostEmptyState(
                icon = Icons.Outlined.ImageSearch,
                title = "No Image Selected",
                message = "Pick an image above to run OCR extraction, object recognition, or visual Q&A."
            )
        }

        selectedBitmap?.let { bmp ->
            GhostCard {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Selected image for visual scan",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Fit
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton(
                        "Extract OCR",
                        { viewModel.analyzeVisualScanBitmap(bmp, "Extract all visible text verbatim (OCR).") },
                        Modifier.weight(1f),
                        enabled = !busy
                    )
                    GhostOutlinedButton(
                        "Identify Objects",
                        { viewModel.analyzeVisualScanBitmap(bmp, "Identify all objects, brands, and scene details.") },
                        Modifier.weight(1f),
                        enabled = !busy
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = customPrompt,
                    onValueChange = { customPrompt = it },
                    placeholder = { Text("Ask a custom question about this photo...", color = GhostSilver) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ghostTextFieldColors(),
                    trailingIcon = {
                        IconButton(
                            enabled = !busy && customPrompt.isNotBlank(),
                            onClick = { viewModel.analyzeVisualScanBitmap(bmp, customPrompt) }
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Analyze", tint = GhostCrimsonBright)
                        }
                    }
                )
            }
        }

        if (busy) {
            GhostLoadingBanner(message = "Analyzing selected image...")
        }

        if (output.isNotBlank()) {
            GhostCard(accentBorder = true) {
                Text("Visual Scan Output", style = MaterialTheme.typography.titleMedium, color = GhostCrimsonBright)
                Spacer(modifier = Modifier.height(6.dp))
                Text(output, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
            }
        }
    }
}

@Composable
fun LivingWikiStudioView(viewModel: GhostViewModel) {
    val entries by viewModel.wikiEntries.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            containerColor = GhostCharcoal,
            title = { Text("New Living Wiki Article", color = GhostWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, colors = ghostTextFieldColors())
                    OutlinedTextField(value = topic, onValueChange = { topic = it }, label = { Text("Topic") }, colors = ghostTextFieldColors())
                    OutlinedTextField(value = summary, onValueChange = { summary = it }, label = { Text("Short Summary") }, colors = ghostTextFieldColors())
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Knowledge Body") }, colors = ghostTextFieldColors())
                }
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank() && body.isNotBlank(),
                    onClick = {
                        viewModel.saveWikiEntry(title, topic, summary, body)
                        title = ""; topic = ""; summary = ""; body = ""
                        showAdd = false
                    }
                ) { Text("Save", color = GhostCrimsonBright) }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text("Cancel", color = GhostSilver) }
            }
        )
    }

    val filtered = remember(entries, query) {
        if (query.isBlank()) entries
        else entries.filter {
            it.title.contains(query, true) || it.topic.contains(query, true) || it.body.contains(query, true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search Living Wiki...", color = GhostSilver) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                colors = ghostTextFieldColors()
            )
            GhostPrimaryButton(text = "Add", icon = Icons.Outlined.Add, onClick = { showAdd = true })
        }

        if (filtered.isEmpty()) {
            GhostEmptyState(
                icon = Icons.Outlined.MenuBook,
                title = "Living Wiki Empty",
                message = "Store architecture notes, SOPs, research briefs, and reference guides here.",
                actionLabel = "Create Article",
                onAction = { showAdd = true }
            )
        } else {
            filtered.forEach { entry ->
                GhostCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.topic.uppercase(), style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
                            Text(entry.title, style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                        }
                        IconButton(onClick = { viewModel.deleteWikiEntry(entry.id) }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete wiki entry", tint = GhostSilver)
                        }
                    }
                    if (entry.summary.isNotBlank()) {
                        Text(entry.summary, style = MaterialTheme.typography.labelMedium, color = GhostSilver)
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                    Text(entry.body, style = MaterialTheme.typography.bodyMedium, color = GhostOffWhite)
                }
            }
        }
    }
}
