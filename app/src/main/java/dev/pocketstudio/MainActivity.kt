package dev.pocketstudio

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.BufferedReader
import java.io.InputStreamReader

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PocketStudioApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PocketStudioApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var code by remember { mutableStateOf("// Pocket Dev Studio\n// Open a file or start writing here.\n\nfun main() {\n    println(\"Hello, Pocket!\")\n}\n") }
    var fileName by remember { mutableStateOf("untitled.kt") }
    var status by remember { mutableStateOf("Offline workspace ready") }
    var activeTab by remember { mutableStateOf("Editor") }

    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    code = BufferedReader(InputStreamReader(input)).readText()
                } ?: error("Cannot open file")
                fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "opened-file"
                status = "Opened: $fileName"
            }.onFailure { status = "Open failed: ${it.message}" }
        }
    }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { it.write(code) }
                    ?: error("Cannot write file")
                fileName = uri.lastPathSegment?.substringAfterLast('/') ?: fileName
                status = "Saved: $fileName"
            }.onFailure { status = "Save failed: ${it.message}" }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("Pocket Dev Studio", style = MaterialTheme.typography.titleMedium)
                            Text(fileName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    actions = {
                        IconButton(onClick = { openFile.launch(arrayOf("*/*")) }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "Open file")
                        }
                        IconButton(onClick = { saveFile.launch(fileName) }) {
                            Icon(Icons.Default.Save, contentDescription = "Save file")
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar {
                    listOf("Editor", "Terminal", "Local AI").forEach { tab ->
                        NavigationBarItem(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            icon = { Text(when (tab) { "Editor" -> "⌘"; "Terminal" -> ">_"; else -> "✦" }) },
                            label = { Text(tab) }
                        )
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(12.dp)) {
                when (activeTab) {
                    "Editor" -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(onClick = { openFile.launch(arrayOf("*/*")) }, label = { Text("Open") })
                            AssistChip(onClick = { saveFile.launch(fileName) }, label = { Text("Save as") })
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it; status = "Unsaved changes" },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            textStyle = MaterialTheme.typography.bodyMedium,
                            placeholder = { Text("Write code...") },
                            supportingText = { Text("Plain-text editor · Local file access · Offline") }
                        )
                    }
                    "Terminal" -> FeaturePlaceholder(
                        "Terminal",
                        "Terminal integration is not enabled yet. The planned bridge will use Termux with explicit user-approved commands."
                    )
                    else -> FeaturePlaceholder(
                        "Local AI",
                        "On-device AI is not bundled in this app. A compatible quantized model will be loaded separately after device memory and storage checks."
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun FeaturePlaceholder(title: String, message: String) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(message, style = MaterialTheme.typography.bodyMedium)
        Text("This screen is intentionally marked as a placeholder; it does not pretend to execute commands or run an AI model.", style = MaterialTheme.typography.bodySmall)
    }
}
