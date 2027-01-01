package dev.pocketstudio

import dev.pocketstudio.core.project.ManifestInfo
import dev.pocketstudio.core.project.ProjectIndex
import dev.pocketstudio.core.project.ProjectScanIssue
import dev.pocketstudio.core.project.ProjectScanDirectory
import dev.pocketstudio.core.project.entriesForProjectScan
import dev.pocketstudio.core.project.readDirectorySafely
import dev.pocketstudio.core.project.ProjectScanBudget
import dev.pocketstudio.core.project.SourceSummary
import dev.pocketstudio.core.project.ImportEdge
import dev.pocketstudio.core.project.buildImportRelationships
import dev.pocketstudio.core.project.buildSymbolLookup

import android.net.Uri
import android.content.ContentResolver
import android.provider.DocumentsContract
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private data class EditorDocument(
    val id: String,
    val name: String,
    val value: TextFieldValue,
    val uri: Uri? = null,
    val dirty: Boolean = false
)

private data class ProjectFileEntry(
    val document: DocumentFile,
    val name: String,
    val uri: Uri,
    val isDirectory: Boolean
)

private data class ProjectFolderListing(
    val name: String,
    val canWrite: Boolean,
    val entries: List<ProjectFileEntry>
)

private data class ProjectIndexChild(val name: String, val uri: Uri, val isDirectory: Boolean)

private fun queryProjectDirectory(
    resolver: ContentResolver,
    directoryUri: Uri,
    maxEntries: Int,
    checkCancellation: () -> Unit
): ProjectScanDirectory<ProjectIndexChild> {
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
        directoryUri,
        DocumentsContract.getDocumentId(directoryUri)
    )
    val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE
    )
    val ordering = compareBy<ProjectIndexChild> { !it.isDirectory }
        .thenBy { it.name.lowercase() }
        .thenBy { it.uri.toString() }
    // Keep only the best K entries while consuming the provider cursor. This
    // preserves directories-first ordering without materializing every child.
    val selected = java.util.PriorityQueue<ProjectIndexChild>(
        maxOf(1, minOf(maxEntries, 64)),
        ordering.reversed()
    )
    var truncated = false
    val cursor = resolver.query(childrenUri, projection, null, null, null)
        ?: throw IOException("Storage provider returned no cursor while listing this folder")
    cursor.use { rows ->
        val idColumn = rows.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val nameColumn = rows.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeColumn = rows.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
        while (rows.moveToNext()) {
            checkCancellation()
            val documentId = rows.getString(idColumn)
                ?: throw IOException("Storage provider returned a child without a document ID")
            val name = rows.getString(nameColumn) ?: continue
            val mimeType = rows.getString(mimeColumn)
            val childUri = DocumentsContract.buildDocumentUriUsingTree(directoryUri, documentId)
            val child = ProjectIndexChild(name, childUri, mimeType == DocumentsContract.Document.MIME_TYPE_DIR)
            if (maxEntries == 0) {
                truncated = true
            } else if (selected.size < maxEntries) {
                selected.add(child)
            } else {
                truncated = true
                if (ordering.compare(child, selected.peek()) < 0) {
                    selected.poll()
                    selected.add(child)
                }
            }
        }
    }
    return ProjectScanDirectory(selected.toList().sortedWith(ordering), truncated)
}


/**
 * Captures ordinary suspend-operation failures without converting coroutine cancellation into a failure result.
 */
internal suspend fun <T> runCatchingSuspend(block: suspend () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        Result.failure(failure)
    }
}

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
    val restored = remember { restoreDocuments(context) }
    val documents = remember {
        mutableStateListOf<EditorDocument>().apply {
            addAll(restored.first.ifEmpty {
                listOf(EditorDocument(
                    id = "welcome",
                    name = "welcome.kt",
                    value = TextFieldValue("""
// Pocket Dev Studio v0.3
// Local draft recovery enabled

fun main() {
    println("Hello, Pocket!")
}
""".trimIndent())
                ))
            })
        }
    }
    var selectedId by remember { mutableStateOf(restored.second.ifBlank { documents.first().id }) }
    var pendingCloseId by remember { mutableStateOf<String?>(null) }
    val active = documents.firstOrNull { it.id == selectedId }
    var status by remember { mutableStateOf("Offline workspace ready") }
    var activeTab by remember { mutableStateOf("Editor") }
    var searchText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var showProjectFiles by remember { mutableStateOf(false) }
    var projectRoot by remember { mutableStateOf<DocumentFile?>(null) }
    var projectRootName by remember { mutableStateOf<String?>(null) }
    var currentFolder by remember { mutableStateOf<DocumentFile?>(null) }
    var currentFolderName by remember { mutableStateOf<String?>(null) }
    var currentFolderCanWrite by remember { mutableStateOf(false) }
    val folderStack = remember { mutableStateListOf<DocumentFile>() }
    val projectFiles = remember { mutableStateListOf<ProjectFileEntry>() }
    var pendingSaveId by remember { mutableStateOf<String?>(null) }
    var savingDocumentIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var projectAction by remember { mutableStateOf<String?>(null) }
    var projectName by remember { mutableStateOf("") }
    var projectTarget by remember { mutableStateOf<DocumentFile?>(null) }
    var projectTargetName by remember { mutableStateOf<String?>(null) }
    var terminalCommand by remember { mutableStateOf("pwd") }
    var verificationCommands by remember { mutableStateOf<List<String>>(emptyList()) }
    var gitStagePaths by remember { mutableStateOf("") }
    var gitCommitMessage by remember { mutableStateOf("") }
    var gitBranchName by remember { mutableStateOf("") }
    var terminalWorkdir by remember {
        mutableStateOf(
            context.getSharedPreferences("pocket_studio", 0)
                .getString("terminal_workdir", "/data/data/com.termux/files/home")
                ?: "/data/data/com.termux/files/home"
        )
    }
    var pendingTerminalCommand by remember { mutableStateOf<String?>(null) }
    var terminalOutput by remember { mutableStateOf("") }
    var terminalStderr by remember { mutableStateOf("") }
    var terminalExitCode by remember { mutableStateOf<Int?>(null) }
    var terminalInternalError by remember { mutableStateOf("") }
    var projectIndex by remember { mutableStateOf<ProjectIndex?>(null) }
    var isIndexingProject by remember { mutableStateOf(false) }
    var projectSearch by remember { mutableStateOf("") }
    var symbolSearch by remember { mutableStateOf("") }
    var contextTargetPath by remember { mutableStateOf("") }
    var contextBundle by remember { mutableStateOf("") }
    var isBuildingContext by remember { mutableStateOf(false) }
    var patchTargetPath by remember { mutableStateOf("") }
    var patchReplacement by remember { mutableStateOf("") }
    var patchOriginal by remember { mutableStateOf("") }
    var pendingPatchReview by remember { mutableStateOf(false) }
    var isPreparingPatch by remember { mutableStateOf(false) }
    var batchPatchInput by remember { mutableStateOf("") }
    var pendingBatchPatches by remember { mutableStateOf<List<BatchFilePatch>>(emptyList()) }
    var pendingBatchReview by remember { mutableStateOf(false) }
    var isPreparingBatch by remember { mutableStateOf(false) }
    var agentTaskGoal by remember { mutableStateOf("") }
    var agentTaskPlan by remember { mutableStateOf<AgentTaskPlan?>(null) }
    var agentRequestPrompt by remember { mutableStateOf("") }
    val providerPrefs = remember { context.getSharedPreferences("ai_provider", 0) }
    var aiEndpoint by remember { mutableStateOf(providerPrefs.getString("endpoint", "https://api.openai.com/v1").orEmpty()) }
    var aiModel by remember { mutableStateOf(providerPrefs.getString("model", "").orEmpty()) }
    var aiApiKey by remember { mutableStateOf("") }
    var aiResponse by remember { mutableStateOf("") }
    var isCallingAi by remember { mutableStateOf(false) }
    var aiProviderStatus by remember { mutableStateOf("API key belum dimasukkan") }
    val scope = rememberCoroutineScope()

    suspend fun refreshProjectFolder(folder: DocumentFile) {
        val listing = withContext(Dispatchers.IO) {
            val entries = folder.listFiles().mapNotNull { child ->
                val name = child.name ?: return@mapNotNull null
                ProjectFileEntry(
                    document = child,
                    name = name,
                    uri = child.uri,
                    isDirectory = child.isDirectory
                )
            }.sortedWith(
                compareBy<ProjectFileEntry> { !it.isDirectory }
                    .thenBy { it.name.lowercase() }
            )
            ProjectFolderListing(
                name = folder.name ?: "Project files",
                canWrite = folder.canWrite(),
                entries = entries
            )
        }
        currentFolder = folder
        currentFolderName = listing.name
        currentFolderCanWrite = listing.canWrite
        projectFiles.clear()
        projectFiles.addAll(listing.entries)
    }

    fun updateDocument(id: String, transform: (EditorDocument) -> EditorDocument) {
        val index = documents.indexOfFirst { it.id == id }
        if (index >= 0) documents[index] = transform(documents[index])
    }

    // Persist editor drafts locally. This is a recovery copy, not an automatic
    // overwrite of the user's original files.
    LaunchedEffect(documents.map { listOf(it.id, it.name, it.value.text, it.uri?.toString(), it.dirty) }) {
        delay(450)
        runCatching { persistDocuments(context, documents.toList(), selectedId) }
            .onFailure { status = "Draft backup failed: ${it.message}" }
    }
    LaunchedEffect(activeTab) {
        if (activeTab == "Terminal") {
            while (true) {
                val prefs = context.getSharedPreferences("pocket_studio", 0)
                terminalOutput = prefs.getString("terminal_result_stdout", "").orEmpty()
                terminalStderr = prefs.getString("terminal_result_stderr", "").orEmpty()
                terminalExitCode = if (prefs.contains("terminal_result_exit_code")) {
                    prefs.getInt("terminal_result_exit_code", -1)
                } else null
                val termuxErr = prefs.getInt("terminal_result_err", -1)
                terminalInternalError = if (termuxErr != -1) {
                    prefs.getString("terminal_result_errmsg", "").orEmpty().ifBlank { "Termux internal error: $termuxErr" }
                } else ""
                delay(500)
            }
        }
    }
    LaunchedEffect(selectedId) {
        runCatching { context.getSharedPreferences("pocket_studio", 0).edit().putString("selected_id", selectedId).apply() }
    }

    fun addOrSelectDocument(name: String, text: String, uri: Uri?) {
        val id = uri?.toString() ?: "untitled-${System.nanoTime()}"
        val existing = documents.firstOrNull { it.id == id }
        if (existing != null) {
            selectedId = existing.id
            return
        }
        documents.add(EditorDocument(id, name, TextFieldValue(text), uri))
        selectedId = id
        status = "Opened: $name"
    }

    fun loadUri(uri: Uri) {
        scope.launch {
            status = "Opening document..."
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.use { input ->
                        BufferedReader(InputStreamReader(input)).readText()
                    } ?: error("Cannot read selected file")
                    val permissionError = runCatching {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                    }.exceptionOrNull()
                    val name = DocumentFile.fromSingleUri(context, uri)?.name ?: "opened-file"
                    Triple(name, text, permissionError)
                }
            }
            result.onSuccess { (name, text, permissionError) ->
                addOrSelectDocument(name, text, uri)
                if (permissionError != null) {
                    status = "Opened $name, but access may not persist: ${permissionError.message}"
                }
            }.onFailure { status = "Open failed: ${it.message}" }
        }
    }

    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadUri(uri)
    }

    val openFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            scope.launch {
                status = "Opening project folder..."
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                        val root = DocumentFile.fromTreeUri(context, uri)
                            ?: error("Cannot access selected folder")
                        root to (root.name ?: "Project")
                    }
                }
                result.onSuccess { (root, rootName) ->
                    projectRoot = root
                    projectRootName = rootName
                    folderStack.clear()
                    folderStack.add(root)
                    runCatchingSuspend { refreshProjectFolder(root) }
                        .onSuccess {
                            showProjectFiles = true
                            status = "Project folder opened"
                        }
                        .onFailure { status = "Folder open failed: ${it.message}" }
                }.onFailure { status = "Folder open failed: ${it.message}" }
            }
        }
    }

    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val id = pendingSaveId
        if (uri != null && id != null) {
            val doc = documents.firstOrNull { it.id == id }
            when {
                doc == null -> status = "Save failed: document no longer exists"
                id in savingDocumentIds -> status = "A save is already in progress for this document"
                else -> {
                    val textSnapshot = doc.value.text
                    scope.launch {
                        savingDocumentIds = savingDocumentIds + id
                        try {
                            status = "Saving document..."
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use {
                                        it.write(textSnapshot)
                                    } ?: error("Cannot write file")
                                    DocumentFile.fromSingleUri(context, uri)?.name ?: doc.name
                                }
                            }
                            result.onSuccess { name ->
                                val latest = documents.firstOrNull { it.id == id }
                                if (latest != null) {
                                    updateDocument(id) {
                                        it.copy(name = name, uri = uri, dirty = it.value.text != textSnapshot)
                                    }
                                }
                                status = when {
                                    latest == null -> "Saved: $name (editor tab was closed)"
                                    latest.value.text == textSnapshot -> "Saved: $name"
                                    else -> "Saved previous version; newer edits remain unsaved"
                                }
                            }.onFailure { status = "Save failed: ${it.message}" }
                        } finally {
                            savingDocumentIds = savingDocumentIds - id
                        }
                    }
                }
            }
        }
        pendingSaveId = null
    }

    fun saveActive() {
        val doc = active ?: return
        val uri = doc.uri
        if (uri == null) {
            pendingSaveId = doc.id
            saveAs.launch(doc.name)
            return
        }
        if (doc.id in savingDocumentIds) return
        val textSnapshot = doc.value.text
        scope.launch {
            savingDocumentIds = savingDocumentIds + doc.id
            try {
                status = "Saving ${doc.name}..."
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use {
                            it.write(textSnapshot)
                        } ?: error("Cannot write file")
                    }
                }
                result.onSuccess {
                    val latest = documents.firstOrNull { it.id == doc.id }
                    if (latest != null) {
                        updateDocument(doc.id) {
                            it.copy(dirty = it.value.text != textSnapshot)
                        }
                    }
                    status = when {
                        latest == null -> "Saved file; editor tab was closed"
                        latest.value.text == textSnapshot -> "Saved: ${doc.name}"
                        else -> "Saved previous version; newer edits remain unsaved"
                    }
                }.onFailure {
                    status = "Save failed; use Save As. ${it.message}"
                }
            } finally {
                savingDocumentIds = savingDocumentIds - doc.id
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFF8AB4F8),
        secondary = Color(0xFF80CBC4),
        background = Color(0xFF101318),
        surface = Color(0xFF171B22)
    )) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("Pocket Dev Studio", style = MaterialTheme.typography.titleMedium)
                            Text(
                                active?.name ?: "No document",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { openFolder.launch(null) }) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "Open project folder")
                        }
                        IconButton(onClick = { openFile.launch(arrayOf("*/*")) }) {
                            Icon(Icons.Default.Add, contentDescription = "Open file")
                        }
                        IconButton(
                            onClick = { saveActive() },
                            enabled = active != null &&
                                active.id !in savingDocumentIds &&
                                pendingSaveId != active.id
                        ) {
                            Icon(Icons.Default.Save, contentDescription = "Save")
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
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 10.dp, vertical = 8.dp)) {
                if (activeTab == "Editor") {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AssistChip(onClick = { openFile.launch(arrayOf("*/*")) }, label = { Text("Open file") })
                        AssistChip(onClick = { openFolder.launch(null) }, label = { Text("Project") })
                        AssistChip(onClick = {
                            val id = "new-${System.nanoTime()}"
                            documents.add(EditorDocument(id, "untitled.txt", TextFieldValue(""), null, true))
                            selectedId = id
                            status = "New document"
                        }, label = { Text("New") })
                        AssistChip(onClick = { showSearch = !showSearch }, label = { Text("Find / Replace") })
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        documents.forEach { doc ->
                            FilterChip(
                                selected = doc.id == selectedId,
                                onClick = { selectedId = doc.id },
                                label = { Text(doc.name + if (doc.dirty) " •" else "") },
                                trailingIcon = {
                                    IconButton(
                                        onClick = {
                                            if (doc.dirty) {
                                                pendingCloseId = doc.id
                                            } else if (documents.size > 1) {
                                                documents.remove(doc)
                                                if (selectedId == doc.id) selectedId = documents.first().id
                                            } else {
                                                documents[0] = EditorDocument("welcome", "welcome.kt", TextFieldValue(""))
                                                selectedId = "welcome"
                                            }
                                        },
                                        modifier = Modifier.size(22.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Close ${doc.name}", modifier = Modifier.size(14.dp))
                                    }
                                }
                            )
                        }
                    }

                    if (showSearch) {
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { searchText = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Find") }
                        )
                        OutlinedTextField(
                            value = replaceText,
                            onValueChange = { replaceText = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Replace with") }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                if (searchText.isNotEmpty() && active != null) {
                                    val count = Regex(Regex.escape(searchText)).findAll(active.value.text).count()
                                    status = "$count match(es)"
                                }
                            }) { Text("Count") }
                            TextButton(onClick = {
                                if (searchText.isNotEmpty() && active != null) {
                                    val updated = active.value.text.replace(searchText, replaceText)
                                    updateDocument(active.id) { it.copy(value = TextFieldValue(updated), dirty = true) }
                                    status = "Replace all completed"
                                }
                            }) { Text("Replace all") }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    if (active != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            color = Color(0xFF0D1117),
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF293241))
                        ) {
                            BasicTextField(
                                value = active.value,
                                onValueChange = { next ->
                                    updateDocument(active.id) { it.copy(value = next, dirty = true) }
                                    status = "Unsaved changes"
                                },
                                modifier = Modifier.fillMaxSize().padding(12.dp),
                                textStyle = TextStyle(
                                    color = Color(0xFFE6EDF3),
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 20.sp
                                ),
                                visualTransformation = syntaxHighlighting(),
                                keyboardOptions = KeyboardOptions.Default,
                                decorationBox = { inner ->
                                    Box(Modifier.fillMaxSize()) {
                                        if (active.value.text.isEmpty()) {
                                            Text("Start coding...", color = Color(0xFF667085), fontFamily = FontFamily.Monospace)
                                        }
                                        inner()
                                    }
                                }
                            )
                        }
                    } else {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("Open or create a file to start.")
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(active?.let { "${it.value.text.lines().size} lines · ${it.value.text.length} chars" } ?: "No file", style = MaterialTheme.typography.labelSmall)
                        Text(if (active?.dirty == true) "Modified" else "Saved", style = MaterialTheme.typography.labelSmall)
                    }
                } else if (activeTab == "Terminal") {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Termux bridge", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Commands are sent to Termux in a visible foreground session. Nothing runs until you press Run and confirm the exact command.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = terminalWorkdir,
                            onValueChange = {
                                terminalWorkdir = it
                                context.getSharedPreferences("pocket_studio", 0).edit()
                                    .putString("terminal_workdir", it).apply()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Termux working directory") },
                            singleLine = true,
                            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        )
                        Text(
                            "Use an absolute Termux path. For shared phone storage, run termux-setup-storage in Termux first; a common path is /storage/emulated/0/YourProject. The Android folder-picker URI is not converted automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                terminalWorkdir = "/data/data/com.termux/files/home"
                                context.getSharedPreferences("pocket_studio", 0).edit()
                                    .putString("terminal_workdir", terminalWorkdir).apply()
                            }
                        ) { Text("Use Termux home") }
                        OutlinedTextField(
                            value = terminalCommand,
                            onValueChange = { terminalCommand = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Shell command") },
                            minLines = 2,
                            maxLines = 5,
                            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                        )
                        Text("Quick commands", style = MaterialTheme.typography.labelMedium)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "pwd",
                                "ls -la",
                                "npm install",
                                "npm run dev"
                            ).forEach { command ->
                                AssistChip(
                                    onClick = { terminalCommand = command },
                                    label = { Text(command, maxLines = 1) }
                                )
                            }
                        }
                        HorizontalDivider()
                        Text("Verification planner", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Generate test/build suggestions from the latest local project index. Suggestions are heuristics; select one to review it in the command editor. Nothing runs automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                val index = projectIndex
                                if (index == null) {
                                    verificationCommands = emptyList()
                                    status = "Scan the project in Local AI first, then generate verification suggestions"
                                } else {
                                    verificationCommands = buildVerificationCommands(index)
                                    status = "Generated ${verificationCommands.size} verification suggestions"
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Generate verification suggestions") }
                        if (verificationCommands.isNotEmpty()) {
                            Text("Choose a command to place it in the editor:", style = MaterialTheme.typography.labelSmall)
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                verificationCommands.forEach { command ->
                                    OutlinedButton(
                                        onClick = {
                                            terminalCommand = command
                                            status = "Command prepared. Check working directory and review before running."
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(command, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 2)
                                    }
                                }
                            }
                        }
                        Text("Git inspector · read-only", style = MaterialTheme.typography.labelMedium)
                        Text(
                            "Inspect repository state without changing files, branches, or remote history.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "git status --short --branch",
                                "git branch --show-current",
                                "git log -5 --oneline",
                                "git diff --stat",
                                "git diff --name-status",
                                "git diff --",
                                "git diff --cached --stat",
                                "git diff --cached --name-status",
                                "git diff --cached",
                                "git diff --check",
                                "git remote -v",
                                "git branch -vv",
                                "git branch --list",
                                "git status --porcelain=v1",
                                "git diff --name-only --diff-filter=U",
                                "git fetch --all --prune"
                            ).forEach { command ->
                                AssistChip(
                                    onClick = { terminalCommand = command },
                                    label = { Text(command, maxLines = 1) }
                                )
                            }
                        }
                        HorizontalDivider()
                        Text("Git workflow", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Stage only the paths you list, one per line. Commit and push are separate actions and still require the command confirmation below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = gitStagePaths,
                            onValueChange = { gitStagePaths = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Paths to stage · one per line") },
                            minLines = 2,
                            maxLines = 4,
                            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        )
                        OutlinedTextField(
                            value = gitCommitMessage,
                            onValueChange = { gitCommitMessage = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Commit message") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = gitBranchName,
                            onValueChange = { gitBranchName = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Target branch name") },
                            singleLine = true,
                            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    terminalCommand = "git fetch --all --prune"
                                    status = "Fetch updates remote-tracking refs; it does not merge into the current branch"
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Prepare fetch all remotes") }
                            OutlinedButton(
                                onClick = {
                                    val branch = gitBranchName.trim()
                                    if (branch.isBlank()) {
                                        status = "Enter a branch name first"
                                    } else {
                                        terminalCommand = "git switch -- " + shellQuote(branch)
                                        status = "Inspect git status first. Switching may be blocked by local changes."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Prepare switch branch") }
                            OutlinedButton(
                                onClick = {
                                    terminalCommand = "git pull --ff-only"
                                    status = "Pull may update files. Confirm only after reviewing branch, remote, and local changes."
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Prepare pull (fast-forward only)") }
                            OutlinedButton(
                                onClick = {
                                    terminalCommand = "git diff --name-only --diff-filter=U"
                                    status = "This lists paths with unresolved merge conflicts"
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Check unresolved conflicts") }
                            OutlinedButton(
                                onClick = {
                                    val paths = gitStagePaths.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                                    if (paths.isEmpty()) {
                                        status = "Enter at least one path to stage"
                                    } else {
                                        terminalCommand = "git add -- " + paths.joinToString(" ") { shellQuote(it) }
                                        status = "Review the staging command, then run it"
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Prepare stage selected paths") }
                            OutlinedButton(
                                onClick = {
                                    val paths = gitStagePaths.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                                    if (paths.isEmpty()) {
                                        status = "Enter at least one path to unstage"
                                    } else {
                                        terminalCommand = "git restore --staged -- " + paths.joinToString(" ") { shellQuote(it) }
                                        status = "Review the unstage command, then run it"
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Prepare unstage selected paths") }
                            OutlinedButton(
                                onClick = {
                                    if (gitCommitMessage.isBlank()) {
                                        status = "Enter a commit message first"
                                    } else {
                                        terminalCommand = "git commit -m " + shellQuote(gitCommitMessage.trim())
                                        status = "Review the commit command, then run it"
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Prepare commit") }
                            OutlinedButton(
                                onClick = {
                                    terminalCommand = "git push"
                                    status = "Check the active branch and remote before pushing"
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Prepare push") }
                        }
                        Text(
                            "Buttons only prepare commands. Review and confirm each command in the Run dialog. Fetch updates remote refs; switch can be blocked by uncommitted changes; pull --ff-only updates the working tree only when Git can fast-forward without creating a merge commit.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Presets only fill the command editor. Review and confirm every command before it is sent to Termux.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (terminalCommand.isBlank()) {
                                        status = "Enter a command first"
                                    } else if (!terminalWorkdir.trim().startsWith("/") ||
                                        terminalWorkdir.contains("\n") || terminalWorkdir.contains("\r")
                                    ) {
                                        status = "Working directory must be an absolute path without line breaks"
                                    } else {
                                        pendingTerminalCommand = terminalCommand.trim()
                                    }
                                },
                                enabled = terminalCommand.isNotBlank()
                            ) { Text("Run command") }
                            OutlinedButton(onClick = {
                                val settings = Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:dev.pocketstudio")
                                )
                                runCatching { context.startActivity(settings) }
                                    .onFailure { status = "Cannot open app settings: ${it.message}" }
                            }) { Text("App permissions") }
                        }
                        HorizontalDivider()
                        Text("Last command result", style = MaterialTheme.typography.titleSmall)
                        Text(
                            terminalExitCode?.let { "Exit code: $it" } ?: "Waiting for a Termux result",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (terminalExitCode == 0) Color(0xFF80CBC4) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (terminalInternalError.isNotBlank()) {
                            Text(
                                terminalInternalError,
                                color = Color(0xFFFF8A80),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (terminalOutput.isNotBlank()) {
                            Surface(
                                color = Color(0xFF0D1117),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    terminalOutput,
                                    modifier = Modifier.padding(10.dp),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        if (terminalStderr.isNotBlank()) {
                            Text("stderr", style = MaterialTheme.typography.labelMedium, color = Color(0xFFFF8A80))
                            Surface(
                                color = Color(0xFF0D1117),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    terminalStderr,
                                    modifier = Modifier.padding(10.dp),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = Color(0xFFFFAB91)
                                )
                            }
                        }
                        if (terminalOutput.isNotBlank() || terminalStderr.isNotBlank() || terminalInternalError.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    val stdout = terminalOutput.takeLast(10000)
                                    val stderr = terminalStderr.takeLast(10000)
                                    val internal = terminalInternalError.take(2000)
                                    agentRequestPrompt = """
You are a senior software debugging engineer. Analyze this terminal execution result.
Do not assume the command or environment is correct. Separate observed facts from hypotheses.
Identify the most likely root cause, explain the evidence, and give a minimal verification step.
If a code change is justified, propose complete replacements ONLY for existing project files using a JSON array:
[{"path":"project/relative/path","content":"complete file content"}]
If evidence is insufficient, ask for the exact missing information instead of inventing a patch.
Never claim a command was run or a fix was tested. Do not include Markdown fences around JSON.

Command: $terminalCommand
Working directory: $terminalWorkdir
Exit code: ${terminalExitCode ?: "not reported"}
Termux internal error: ${internal.ifBlank { "none" }}

STDOUT (last 10 KB):
$stdout

STDERR (last 10 KB):
$stderr
""".trim()
                                    activeTab = "Local AI"
                                    status = "Diagnostic prompt prepared locally; review before sending"
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Analyze last terminal result with AI") }
                        }
                        HorizontalDivider()
                        Text("First-time setup", style = MaterialTheme.typography.titleSmall)
                        Text("1. Install Termux from a trusted source and open it once.")
                        Text("2. In Android Settings → Apps → Pocket Dev Studio → Permissions, allow “Run commands in Termux environment” if it appears.")
                        Text("3. In Termux, edit ~/.termux/termux.properties and set: allow-external-apps = true")
                        Text("4. Restart Termux after changing its configuration.")
                        Text(
                            "Results return after the foreground Termux session finishes. Foreground output is a combined session transcript (stderr is not separate). Output is limited by Termux, and Android folder-picker URIs are not mapped to Termux paths yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Agent Task Planner · local heuristic", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Turn a development goal into a reviewable task outline. Suggestions are generated locally from file paths, declarations and resolved imports; this is not an AI model and it does not edit files or run commands.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = agentTaskGoal,
                            onValueChange = { agentTaskGoal = it },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 4,
                            label = { Text("What do you want to accomplish?") },
                            placeholder = { Text("Example: refactor authentication and add validation") }
                        )
                        Button(
                            onClick = {
                                val index = projectIndex
                                if (index == null) {
                                    status = "Scan the project before planning a task"
                                } else if (agentTaskGoal.isBlank()) {
                                    status = "Describe the task first"
                                } else {
                                    agentTaskPlan = buildAgentTaskPlan(agentTaskGoal, index)
                                    status = "Local task plan prepared for review"
                                }
                            },
                            enabled = projectIndex != null && agentTaskGoal.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Create local task plan") }
                        agentTaskPlan?.let { plan ->
                            HorizontalDivider()
                            Text("Proposed workflow", style = MaterialTheme.typography.titleMedium)
                            Text(plan.goal, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Heuristic planning · ${plan.candidatePaths.size} candidate files · no changes made",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            plan.steps.forEachIndexed { stepIndex, step ->
                                Surface(color = Color(0xFF0D1117), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text("${stepIndex + 1}. ${step.title}", style = MaterialTheme.typography.titleSmall, color = Color(0xFF80CBC4))
                                        Text(step.detail, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            Text("Candidate files · inspect before trusting", style = MaterialTheme.typography.titleSmall)
                            if (plan.candidatePaths.isEmpty()) {
                                Text("No strong file match. Search the project index manually and refine the task description.", style = MaterialTheme.typography.bodySmall)
                            } else {
                                plan.candidatePaths.forEach { path ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(path, modifier = Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                        TextButton(onClick = { contextTargetPath = path }) { Text("Use as context target") }
                                    }
                                }
                            }
                            Text(
                                "Planner limitation: path and symbol matching can miss indirect dependencies, dynamic imports, generated code and framework conventions. Verify the candidate list before creating a patch.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFFCC80)
                            )
                        }
                        HorizontalDivider()
                        Text("Project Intelligence", style = MaterialTheme.typography.titleLarge)
                        Text("Build a lightweight project index locally. It records file paths and language/configuration hints; it does not upload or modify source files.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(projectRootName?.let { "Project: " + it } ?: "Open a project folder first using the folder icon.")
                        Button(
                            onClick = {
                                val root = projectRoot
                                if (root == null) {
                                    status = "Open a project folder before indexing"
                                } else {
                                    isIndexingProject = true
                                    projectIndex = null
                                    scope.launch {
                                        try {
                                            val result = withContext(Dispatchers.IO) {
                                                runCatchingSuspend { buildProjectIndex(root, context.contentResolver) }
                                            }
                                            result.onSuccess { index ->
                                                projectIndex = index
                                                status = if (index.scanIssues.isEmpty()) {
                                                    "Indexed ${index.files.size} project files"
                                                } else {
                                                    "Indexed ${index.files.size} project files; ${index.scanIssues.size} folder(s) could not be read"
                                                }
                                            }.onFailure {
                                                status = "Project indexing failed: " + it.message
                                            }
                                        } finally {
                                            isIndexingProject = false
                                        }
                                    }
                                }
                            },
                            enabled = projectRoot != null && !isIndexingProject,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (isIndexingProject) "Indexing project…" else "Scan project") }
                        projectIndex?.let { index ->
                            HorizontalDivider()
                            Text("Index summary", style = MaterialTheme.typography.titleMedium)
                            Text(index.files.size.toString() + " files indexed" + if (index.truncated) " · scan incomplete or limit reached" else "")
                            if (index.scanIssues.isNotEmpty()) {
                                Text("Some folders could not be indexed:", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                                index.scanIssues.take(5).forEach { issue ->
                                    Text(
                                        (issue.directoryPath.ifBlank { "." }) + ": " + issue.message,
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (index.scanIssues.size > 5) {
                                    Text("And ${index.scanIssues.size - 5} more folder errors.", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Text("Languages and file types", style = MaterialTheme.typography.titleSmall)
                            index.extensionCounts.entries.sortedByDescending { it.value }.take(10).forEach { item ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(item.key, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                    Text(item.value.toString(), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            Text("Detected project hints", style = MaterialTheme.typography.titleSmall)
                            index.indicators.forEach { Text("• " + it, style = MaterialTheme.typography.bodySmall) }
                            if (index.manifests.isNotEmpty()) {
                                Text("Manifest reader", style = MaterialTheme.typography.titleSmall)
                                index.manifests.forEach { manifest ->
                                    Surface(
                                        color = Color(0xFF0D1117),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(manifest.path, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Color(0xFF80CBC4))
                                            manifest.summary.forEach { line ->
                                                Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                            if (index.sourceContexts.isNotEmpty()) {
                                Text("Source context", style = MaterialTheme.typography.titleSmall)
                                index.sourceContexts.forEach { source ->
                                    Surface(
                                        color = Color(0xFF0D1117),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(source.path, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFF80CBC4))
                                            if (source.imports.isNotEmpty()) {
                                                Text("Imports", style = MaterialTheme.typography.labelSmall)
                                                source.imports.take(5).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 1) }
                                            }
                                            if (source.declarations.isNotEmpty()) {
                                                Text("Declarations", style = MaterialTheme.typography.labelSmall)
                                                source.declarations.take(8).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 1) }
                                            }
                                        }
                                    }
                                }
                            }
                            Text("Import relationship map", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Resolved relative imports between files in this project. External packages and unresolved aliases are omitted.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${index.importEdges.size} resolved links", style = MaterialTheme.typography.labelSmall)
                                Text("${index.importEdges.map { it.fromPath }.distinct().size} importing files", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (index.importEdges.isEmpty()) {
                                Text("No local relative imports could be resolved in the current scan.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                index.importEdges.take(60).forEach { edge ->
                                    Surface(color = Color(0xFF0D1117), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(edge.fromPath, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text("↓", fontSize = 11.sp, color = Color(0xFF80CBC4))
                                            Text(edge.toPath, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFF80CBC4))
                                            Text(edge.importText, fontFamily = FontFamily.Monospace, fontSize = 9.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                if (index.importEdges.size > 60) Text("Showing first 60 relationships.", style = MaterialTheme.typography.labelSmall)
                            }
                            Text("Dependency-aware context builder", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Choose a scanned file to collect its own source summary plus directly related files. This is a bounded one-hop context preview, not an AI request.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = contextTargetPath,
                                onValueChange = { contextTargetPath = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Target file path") },
                                placeholder = { Text("src/App.tsx") }
                            )
                            val contextPaths = remember(index.sourceContexts, index.importEdges, contextTargetPath) {
                                val target = contextTargetPath.trim()
                                if (target.isBlank()) emptyList() else {
                                    val related = index.importEdges.filter { it.fromPath == target || it.toPath == target }
                                        .flatMap { listOf(it.fromPath, it.toPath) }
                                    (listOf(target) + related).distinct().take(12)
                                }
                            }
                            val contextSources = index.sourceContexts.filter { it.path in contextPaths }

                            Button(
                                onClick = {
                                    val root = projectRoot
                                    val target = contextTargetPath.trim()
                                    if (root == null || target.isBlank()) {
                                        status = "Choose a target file path first"
                                    } else {
                                        isBuildingContext = true
                                        contextBundle = ""
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    buildContextBundle(root, target, contextPaths, context.contentResolver)
                                                }
                                            }
                                            result.onSuccess {
                                                contextBundle = it
                                                status = "Context bundle prepared"
                                            }.onFailure {
                                                status = "Context build failed: " + it.message
                                            }
                                            isBuildingContext = false
                                        }
                                    }
                                },
                                enabled = contextTargetPath.isNotBlank() && !isBuildingContext,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (isBuildingContext) "Reading source files…" else "Build source context") }
                            if (contextBundle.isNotBlank() || agentRequestPrompt.isNotBlank()) {
                                Text("AI request composer", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Combine the reviewed task plan and bounded source context into a portable prompt for an AI model. This does not send data anywhere.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = {
                                        val plan = agentTaskPlan
                                        if (plan == null) {
                                            status = "Create a task plan before composing an AI request"
                                        } else {
                                            agentRequestPrompt = buildAgentRequestPrompt(plan, contextBundle)
                                            status = "AI request prompt composed locally"
                                        }
                                    },
                                    enabled = agentTaskPlan != null,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Compose AI request") }
                                if (agentRequestPrompt.isNotBlank()) {
                                    Text("AI provider · OpenAI-compatible", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Koneksi internet diperlukan. Hanya prompt yang Anda kirim secara eksplisit yang keluar dari perangkat. Jangan kirim secret, token, atau source code sensitif.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    OutlinedTextField(
                                        value = aiEndpoint,
                                        onValueChange = { aiEndpoint = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        label = { Text("API base URL") },
                                        placeholder = { Text("https://api.openai.com/v1") }
                                    )
                                    OutlinedTextField(
                                        value = aiModel,
                                        onValueChange = { aiModel = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        label = { Text("Model ID") },
                                        placeholder = { Text("model-name") }
                                    )
                                    OutlinedTextField(
                                        value = aiApiKey,
                                        onValueChange = { aiApiKey = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                        label = { Text("API key · kosongkan jika sudah tersimpan") }
                                    )
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                runCatching {
                                                    require(aiEndpoint.startsWith("https://")) { "Endpoint provider harus menggunakan HTTPS" }
                                                    require(aiModel.isNotBlank()) { "Model ID wajib diisi" }
                                                    providerPrefs.edit().putString("endpoint", aiEndpoint.trim()).putString("model", aiModel.trim()).apply()
                                                    if (aiApiKey.isNotBlank()) {
                                                        encryptAndStoreApiKey(context, aiApiKey.trim())
                                                        aiApiKey = ""
                                                    }
                                                    aiProviderStatus = if (loadApiKey(context).isNullOrBlank()) "Pengaturan tersimpan · API key belum ada" else "Pengaturan dan API key tersimpan terenkripsi"
                                                    status = aiProviderStatus
                                                }.onFailure { status = "Provider settings gagal: ${it.message}" }
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Save provider") }
                                        Button(
                                            onClick = {
                                                val key = aiApiKey.takeIf { it.isNotBlank() } ?: loadApiKey(context).orEmpty()
                                                val endpoint = aiEndpoint.trim()
                                                val model = aiModel.trim()
                                                if (key.isBlank() || model.isBlank() || agentRequestPrompt.isBlank()) {
                                                    status = "Isi model dan API key, lalu compose prompt"
                                                } else if (!endpoint.startsWith("https://")) {
                                                    status = "API base URL harus menggunakan HTTPS"
                                                } else {
                                                    isCallingAi = true
                                                    aiResponse = ""
                                                    scope.launch {
                                                        val result = withContext(Dispatchers.IO) {
                                                            runCatching { callOpenAiCompatible(endpoint, model, key, agentRequestPrompt) }
                                                        }
                                                        result.onSuccess {
                                                            aiResponse = it
                                                            batchPatchInput = it
                                                            status = "Respons AI diterima. Periksa JSON sebelum review patch."
                                                        }.onFailure {
                                                            status = "AI request gagal: ${it.message}"
                                                        }
                                                        isCallingAi = false
                                                    }
                                                }
                                            },
                                            enabled = !isCallingAi && aiModel.isNotBlank() && agentRequestPrompt.isNotBlank(),
                                            modifier = Modifier.weight(1f)
                                        ) { Text(if (isCallingAi) "Sending…" else "Send prompt") }
                                    }
                                    Text(aiProviderStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (aiResponse.isNotBlank()) {
                                        Text("AI response · untrusted proposal", style = MaterialTheme.typography.titleSmall)
                                        OutlinedTextField(
                                            value = aiResponse,
                                            onValueChange = { aiResponse = it; batchPatchInput = it },
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp),
                                            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                                            label = { Text("Review and edit AI JSON response") }
                                        )
                                        OutlinedButton(
                                            onClick = { batchPatchInput = aiResponse; status = "AI response copied to multi-file patch proposal; review it before applying" },
                                            modifier = Modifier.fillMaxWidth()
                                        ) { Text("Use response in patch review") }
                                    }
                                    OutlinedTextField(
                                        value = agentRequestPrompt,
                                        onValueChange = { agentRequestPrompt = it },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 360.dp),
                                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 14.sp),
                                        label = { Text("Reviewable AI prompt") }
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                                            clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Pocket Dev Studio AI request", agentRequestPrompt))
                                            status = "Prompt copied. Paste it into your chosen AI service."
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("Copy prompt") }
                                }
                            }
                            if (contextBundle.isNotBlank()) {
                                Text("Source context bundle · bounded to 8 files / 32 KB", style = MaterialTheme.typography.labelMedium)
                                OutlinedTextField(
                                    value = contextBundle,
                                    onValueChange = {},
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 360.dp),
                                    readOnly = true,
                                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 14.sp)
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${contextPaths.size} files in context", style = MaterialTheme.typography.labelSmall)
                                Text("${contextSources.sumOf { it.imports.size + it.declarations.size }} extracted items", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (contextTargetPath.isNotBlank()) {
                                if (contextPaths.isEmpty() || contextSources.isEmpty()) {
                                    Text("No indexed source context found for this path. Check spelling and scan limits.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else {
                                    contextSources.forEach { source ->
                                        Surface(color = Color(0xFF0D1117), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Text(source.path, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFF80CBC4))
                                                source.imports.take(5).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 9.sp, maxLines = 1) }
                                                source.declarations.take(8).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 9.sp, maxLines = 1) }
                                            }
                                        }
                                    }
                                    Text("Preview is limited to the target and directly connected files; transitive dependency expansion is not included yet.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            HorizontalDivider()
                            Text("AI Patch Review · manual proposal", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Paste a complete replacement generated by an AI or written manually. Pocket Dev Studio reads the current file, previews both versions, and only writes after explicit approval.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = patchTargetPath,
                                onValueChange = { patchTargetPath = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("File to replace · project-relative path") },
                                placeholder = { Text("src/App.tsx") }
                            )
                            OutlinedTextField(
                                value = patchReplacement,
                                onValueChange = { patchReplacement = it },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 5,
                                maxLines = 10,
                                label = { Text("Proposed complete file content") },
                                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            )
                            Button(
                                onClick = {
                                    val root = projectRoot
                                    val target = patchTargetPath.trim()
                                    if (root == null || target.isBlank() || patchReplacement.isBlank()) {
                                        status = "Choose a project file and enter replacement content"
                                    } else if (target.startsWith("/") || target.split("/").any { it == ".." || it == "." }) {
                                        status = "Use a safe project-relative path without dot segments"
                                    } else {
                                        isPreparingPatch = true
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val file = findDocumentFile(root, target) ?: error("Target file not found in selected project")
                                                    if (!file.isFile) error("Target path is not a file")
                                                    context.contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() }
                                                        ?: error("Cannot read target file")
                                                }
                                            }
                                            result.onSuccess {
                                                patchOriginal = it
                                                pendingPatchReview = true
                                                status = "Review the before/after content before applying"
                                            }.onFailure {
                                                status = "Patch review failed: " + it.message
                                            }
                                            isPreparingPatch = false
                                        }
                                    }
                                },
                                enabled = !isPreparingPatch && patchTargetPath.isNotBlank() && patchReplacement.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (isPreparingPatch) "Reading target file…" else "Review proposed change") }
                            Text("Multi-file Patch · JSON proposal", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Prepare up to 10 existing-file replacements together. Each path must be project-relative and each change is reviewed before writing.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = batchPatchInput,
                                onValueChange = { batchPatchInput = it },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 4,
                                maxLines = 8,
                                label = { Text("JSON array: path + content") },
                                placeholder = { Text("""[{"path":"src/App.tsx","content":"export default function App() {}"}]""") },
                                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                            )
                            Button(
                                onClick = {
                                    val root = projectRoot
                                    if (root == null) {
                                        status = "Open a project folder first"
                                    } else if (batchPatchInput.length > 128 * 1024) {
                                        status = "Batch proposal exceeds the 128 KB input limit"
                                    } else {
                                        isPreparingBatch = true
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                runCatching { prepareBatchFilePatches(root, batchPatchInput, context.contentResolver) }
                                            }
                                            result.onSuccess { patches ->
                                                pendingBatchPatches = patches
                                                pendingBatchReview = true
                                                status = "Review ${patches.size} proposed file changes"
                                            }.onFailure { status = "Batch review failed: ${it.message}" }
                                            isPreparingBatch = false
                                        }
                                    }
                                },
                                enabled = !isPreparingBatch && batchPatchInput.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (isPreparingBatch) "Preparing batch review…" else "Review multi-file proposal") }
                            Text("Cross-file symbol lookup", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Search declarations collected from the bounded source scan. Results show the symbol type and the file where it was found.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = symbolSearch,
                                onValueChange = { symbolSearch = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Search class, function, interface, type…") }
                            )
                            val symbols = remember(index.sourceContexts) { buildSymbolLookup(index.sourceContexts) }
                            val matchingSymbols = symbols.filter {
                                symbolSearch.isBlank() ||
                                    it.name.contains(symbolSearch.trim(), ignoreCase = true) ||
                                    it.path.contains(symbolSearch.trim(), ignoreCase = true) ||
                                    it.kind.contains(symbolSearch.trim(), ignoreCase = true)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${matchingSymbols.size} symbols", style = MaterialTheme.typography.labelSmall)
                                Text("${symbols.size} indexed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (matchingSymbols.isEmpty()) {
                                Text(
                                    if (symbols.isEmpty()) "No declarations were detected in the scanned source files." else "No symbols match this search.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                matchingSymbols.take(80).forEach { symbol ->
                                    Surface(
                                        color = Color(0xFF0D1117),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(symbol.name, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Color(0xFF80CBC4))
                                                Text(symbol.kind, style = MaterialTheme.typography.labelSmall)
                                            }
                                            Text(symbol.path, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(symbol.declaration, fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 2)
                                        }
                                    }
                                }
                                if (matchingSymbols.size > 80) Text("Showing first 80 symbols.", style = MaterialTheme.typography.labelSmall)
                            }
                            Text("Project file search", style = MaterialTheme.typography.titleSmall)
                            OutlinedTextField(
                                value = projectSearch,
                                onValueChange = { projectSearch = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Filter indexed paths") }
                            )
                            val filteredPaths = index.files.filter { it.contains(projectSearch.trim(), ignoreCase = true) }
                            Text(filteredPaths.size.toString() + " matching paths", style = MaterialTheme.typography.labelSmall)
                            filteredPaths.take(100).forEach { path -> Text(path, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 1) }
                            if (filteredPaths.size > 100) Text("Showing first 100 matches.", style = MaterialTheme.typography.labelSmall)
                        }
                        HorizontalDivider()
                        Text("Local AI runtime", style = MaterialTheme.typography.titleMedium)
                        Text("Model inference is not implemented yet. This local index is the first context layer; a later agent can use it to select relevant files before asking a cloud or optional local model for help.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (pendingTerminalCommand != null) {
            val commandToRun = pendingTerminalCommand.orEmpty()
            AlertDialog(
                onDismissRequest = { pendingTerminalCommand = null },
                title = { Text("Run command in Termux?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("The following command will be sent to Termux and opened in a foreground session.")
                        Surface(
                            color = Color(0xFF0D1117),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                commandToRun,
                                modifier = Modifier.padding(10.dp),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        }
                        Text("Working directory: $terminalWorkdir")
                        Text("Result is returned when the foreground session finishes.")
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        pendingTerminalCommand = null
                        val permission = "com.termux.permission.RUN_COMMAND"
                        if (android.os.Build.VERSION.SDK_INT >= 23 &&
                            context.checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) {
                            status = "Grant RUN_COMMAND permission in Android App info, then try again"
                        } else {
                            runCatching {
                                terminalOutput = ""
                                terminalStderr = ""
                                terminalExitCode = null
                                terminalInternalError = ""
                                context.getSharedPreferences("pocket_studio", 0).edit()
                                    .remove("terminal_result_stdout")
                                    .remove("terminal_result_stderr")
                                    .remove("terminal_result_exit_code")
                                    .remove("terminal_result_err")
                                    .remove("terminal_result_errmsg")
                                    .remove("terminal_result_execution_id")
                                    .apply()
                                val executionId = System.currentTimeMillis().toInt()
                                val resultIntent = Intent(context, TermuxResultService::class.java).apply {
                                    putExtra(TermuxResultService.EXTRA_EXECUTION_ID, executionId)
                                }
                                val pendingFlags = android.app.PendingIntent.FLAG_ONE_SHOT or
                                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                                    if (android.os.Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0
                                val resultPendingIntent = android.app.PendingIntent.getService(
                                    context,
                                    executionId,
                                    resultIntent,
                                    pendingFlags
                                )
                                val intent = Intent("com.termux.RUN_COMMAND").apply {
                                    setClassName("com.termux", "com.termux.app.RunCommandService")
                                    putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                                    putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", commandToRun))
                                    putExtra("com.termux.RUN_COMMAND_WORKDIR", terminalWorkdir.trim())
                                    putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                                    putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", resultPendingIntent)
                                }
                                context.startService(intent)
                                status = "Command sent. Return here after closing the Termux session to view its result."
                            }.onFailure {
                                status = "Termux launch failed: ${it.message}. Check installation and permissions."
                            }
                        }
                    }) { Text("Run in Termux") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingTerminalCommand = null }) { Text("Cancel") }
                }
            )
        }

        if (pendingPatchReview) {
            AlertDialog(
                onDismissRequest = { pendingPatchReview = false },
                title = { Text("Review file replacement") },
                text = {
                    Column(
                        Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Target: $patchTargetPath", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        val lineDiff = remember(patchOriginal, patchReplacement) {
                            buildLineDiff(patchOriginal, patchReplacement)
                        }
                        val removedLines = lineDiff?.count { it.prefix == "-" } ?: 0
                        val addedLines = lineDiff?.count { it.prefix == "+" } ?: 0
                        Text("LINE DIFF · -$removedLines / +$addedLines", style = MaterialTheme.typography.labelMedium)
                        if (lineDiff == null) {
                            Text(
                                "Line diff is limited to 180 lines per version to keep this phone responsive. Compare the bounded before/after previews below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (lineDiff.isEmpty()) {
                            Text("No line-level changes detected.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Surface(color = Color(0xFF0D1117), shape = RoundedCornerShape(8.dp)) {
                                Column(
                                    Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    lineDiff.forEach { line ->
                                        Text(
                                            line.prefix + " " + line.text,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            color = if (line.prefix == "+") Color(0xFF81C784) else Color(0xFFFF8A80)
                                        )
                                    }
                                    if (lineDiff.size == 240) {
                                        Text("Diff display capped at 240 changed lines.", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        Text("CURRENT FILE · ${patchOriginal.length} characters", style = MaterialTheme.typography.labelMedium)
                        Surface(color = Color(0xFF0D1117), shape = RoundedCornerShape(8.dp)) {
                            Text(
                                patchOriginal.take(3500) + if (patchOriginal.length > 3500) "\n… preview truncated" else "",
                                modifier = Modifier.padding(8.dp),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                        }
                        Text("PROPOSED FILE · ${patchReplacement.length} characters", style = MaterialTheme.typography.labelMedium)
                        Surface(color = Color(0xFF0D1117), shape = RoundedCornerShape(8.dp)) {
                            Text(
                                patchReplacement.take(3500) + if (patchReplacement.length > 3500) "\n… preview truncated" else "",
                                modifier = Modifier.padding(8.dp),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                        }
                        Text(
                            "Applying replaces the entire target file. Check the path and content carefully. This action cannot be undone by the app.",
                            color = Color(0xFFFFAB91),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        pendingPatchReview = false
                        val root = projectRoot
                        val target = patchTargetPath.trim()
                        if (root == null) {
                            status = "Project folder is no longer available"
                        } else {
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val file = findDocumentFile(root, target) ?: error("Target file no longer exists")
                                        if (!file.isFile) error("Target is not a file")
                                        val current = context.contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() }
                                            ?: error("Cannot verify current file")
                                        if (current != patchOriginal) error("File changed since review. Review it again before applying.")
                                        context.contentResolver.openOutputStream(file.uri, "wt")?.bufferedWriter()?.use {
                                            it.write(patchReplacement)
                                        } ?: error("Cannot write target file")
                                    }
                                }
                                result.onSuccess {
                                    status = "Approved replacement applied to $target"
                                    projectIndex = null
                                    contextBundle = ""
                                    patchOriginal = ""
                                    patchReplacement = ""
                                }.onFailure {
                                    status = "Patch not applied: " + it.message
                                }
                            }
                        }
                    }) { Text("Apply replacement") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingPatchReview = false }) { Text("Cancel") }
                }
            )
        }

        if (pendingBatchReview) {
            AlertDialog(
                onDismissRequest = { pendingBatchReview = false },
                title = { Text("Review multi-file patch · ${pendingBatchPatches.size} files") },
                text = {
                    Column(
                        Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "All targets are existing files. The app will verify every original before writing any replacement. If a later write fails, it will attempt to restore files already written; storage providers do not guarantee atomic multi-file transactions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFFCC80)
                        )
                        pendingBatchPatches.forEach { patch ->
                            val diff = remember(patch.path, patch.original, patch.replacement) {
                                buildLineDiff(patch.original, patch.replacement)
                            }
                            Surface(color = Color(0xFF0D1117), shape = RoundedCornerShape(8.dp)) {
                                Column(Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(patch.path, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFF80CBC4))
                                    if (diff == null) {
                                        Text("Diff unavailable: file exceeds 180 lines.", fontSize = 10.sp)
                                    } else {
                                        Text(
                                            "+${diff.count { it.prefix == "+" }} / -${diff.count { it.prefix == "-" }} lines",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                        diff.take(24).forEach { line ->
                                            Text(
                                                line.prefix + " " + line.text,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 9.sp,
                                                color = if (line.prefix == "+") Color(0xFF81C784) else Color(0xFFFF8A80),
                                                maxLines = 1
                                            )
                                        }
                                        if (diff.size > 24) Text("… ${diff.size - 24} more changed lines", fontSize = 9.sp)
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        pendingBatchReview = false
                        val root = projectRoot
                        val approved = pendingBatchPatches
                        if (root == null || approved.isEmpty()) {
                            status = "Project folder or batch proposal is unavailable"
                        } else {
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        applyReviewedBatchPatches(
                                            approved,
                                            object : BatchPatchFileAccess<DocumentFile> {
                                                override fun resolve(path: String): DocumentFile? {
                                                    val file = findDocumentFile(root, path) ?: return null
                                                    return file.takeIf { it.isFile }
                                                }

                                                override fun read(target: DocumentFile): String? =
                                                    context.contentResolver.openInputStream(target.uri)
                                                        ?.bufferedReader()
                                                        ?.use { it.readText() }

                                                override fun write(target: DocumentFile, content: String) {
                                                    context.contentResolver.openOutputStream(target.uri, "wt")
                                                        ?.bufferedWriter()
                                                        ?.use { it.write(content) }
                                                        ?: error("Cannot write to target document")
                                                }
                                            }
                                        )
                                    }
                                }
                                result.onSuccess { count ->
                                    status = "Applied ${count} reviewed file replacements"
                                    projectIndex = null
                                    contextBundle = ""
                                    pendingBatchPatches = emptyList()
                                    batchPatchInput = ""
                                }.onFailure { status = "Batch not fully applied: ${it.message}" }
                            }
                        }
                    }) { Text("Approve and apply all") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingBatchReview = false }) { Text("Cancel") }
                }
            )
        }

        if (pendingCloseId != null) {
            val closing = documents.firstOrNull { it.id == pendingCloseId }
            AlertDialog(
                onDismissRequest = { pendingCloseId = null },
                title = { Text("Discard unsaved changes?") },
                text = { Text("The local recovery draft is preserved, but closing this tab removes it from the current editor session.") },
                confirmButton = {
                    TextButton(onClick = {
                        val id = pendingCloseId
                        if (id != null) {
                            documents.removeAll { it.id == id }
                            if (documents.isEmpty()) {
                                documents.add(EditorDocument("welcome", "welcome.kt", TextFieldValue("")))
                            }
                            if (selectedId == id) selectedId = documents.first().id
                        }
                        pendingCloseId = null
                    }) { Text("Close tab") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingCloseId = null }) { Text("Cancel") }
                }
            )
        }

        if (showProjectFiles) {
            AlertDialog(
                onDismissRequest = { showProjectFiles = false },
                title = { Text(currentFolderName ?: "Project files") },
                text = {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(currentFolderName ?: "Project root", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            TextButton(
                                enabled = folderStack.size > 1,
                                onClick = {
                                    if (folderStack.size > 1) {
                                        val parent = folderStack[folderStack.lastIndex - 1]
                                        scope.launch {
                                            runCatchingSuspend { refreshProjectFolder(parent) }
                                                .onSuccess { folderStack.removeAt(folderStack.lastIndex) }
                                                .onFailure { status = "Folder refresh failed: ${it.message}" }
                                        }
                                    }
                                }
                            ) { Text("Up") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = {
                                projectName = ""
                                projectAction = "create_file"
                            }, enabled = currentFolderCanWrite) { Text("+ File") }
                            TextButton(onClick = {
                                projectName = ""
                                projectAction = "create_folder"
                            }, enabled = currentFolderCanWrite) { Text("+ Folder") }
                        }
                        if (projectFiles.isEmpty()) Text("This folder is empty.")
                        projectFiles.forEach { file ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = {
                                        if (file.isDirectory) {
                                            scope.launch {
                                                runCatchingSuspend { refreshProjectFolder(file.document) }
                                                    .onSuccess { folderStack.add(file.document) }
                                                    .onFailure { status = "Folder open failed: ${it.message}" }
                                            }
                                        } else {
                                            loadUri(file.uri)
                                            showProjectFiles = false
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        (if (file.isDirectory) "📁  " else "📄  ") + file.name,
                                        modifier = Modifier.fillMaxWidth(),
                                        maxLines = 1
                                    )
                                }
                                TextButton(onClick = {
                                    projectTarget = file.document
                                    projectTargetName = file.name
                                    projectName = file.name
                                    projectAction = "rename"
                                }, enabled = currentFolderCanWrite) { Text("Rename") }
                                TextButton(onClick = {
                                    projectTarget = file.document
                                    projectTargetName = file.name
                                    projectAction = "delete"
                                }, enabled = currentFolderCanWrite) { Text("Delete") }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showProjectFiles = false }) { Text("Close") }
                }
            )
        }

        if (projectAction == "create_file" || projectAction == "create_folder" || projectAction == "rename") {
            val action = projectAction
            AlertDialog(
                onDismissRequest = { projectAction = null; projectTarget = null; projectTargetName = null },
                title = {
                    Text(when (action) {
                        "create_file" -> "Create file"
                        "create_folder" -> "Create folder"
                        else -> "Rename item"
                    })
                },
                text = {
                    OutlinedTextField(
                        value = projectName,
                        onValueChange = { projectName = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val folder = currentFolder
                        val name = projectName.trim()
                        val target = projectTarget
                        val oldUri = target?.uri?.toString()
                        if (folder == null) {
                            status = "Folder is not available"
                        } else if (name.isBlank() || name == "." || name == ".." || name.contains("/") || name.contains("\\")) {
                            status = "Enter a valid name without path separators"
                        } else {
                            scope.launch {
                                status = "Applying project operation..."
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        if (!folder.canWrite()) error("Folder is not writable")
                                        when (action) {
                                            "create_file" -> {
                                                val mime = when (name.substringAfterLast('.', "").lowercase()) {
                                                    "kt" -> "text/x-kotlin"
                                                    "java" -> "text/x-java"
                                                    "js" -> "application/javascript"
                                                    "ts" -> "application/typescript"
                                                    "json" -> "application/json"
                                                    "html" -> "text/html"
                                                    "css" -> "text/css"
                                                    "md" -> "text/markdown"
                                                    else -> "text/plain"
                                                }
                                                val created = folder.createFile(mime, name)
                                                    ?: error("File creation was rejected by storage provider")
                                                Triple("create_file", created.uri, name)
                                            }
                                            "create_folder" -> {
                                                folder.createDirectory(name)
                                                    ?: error("Folder creation was rejected by storage provider")
                                                Triple("create_folder", null, name)
                                            }
                                            "rename" -> {
                                                val item = target ?: error("Item no longer exists")
                                                if (!item.renameTo(name)) error("Storage provider could not rename this item")
                                                val renamed = folder.findFile(name) ?: item
                                                Triple("rename", renamed.uri, renamed.name ?: name)
                                            }
                                            else -> error("Unsupported project operation")
                                        }
                                    }
                                }
                                result.onSuccess { (operation, uri, resultingName) ->
                                    val refreshError = runCatchingSuspend { refreshProjectFolder(folder) }.exceptionOrNull()
                                    when (operation) {
                                        "create_file" -> {
                                            if (uri != null) {
                                                loadUri(uri)
                                                showProjectFiles = false
                                                status = "Created file: $resultingName"
                                            }
                                        }
                                        "create_folder" -> status = "Created folder: $resultingName"
                                        "rename" -> {
                                            val opened = documents.firstOrNull { it.uri?.toString() == oldUri }
                                            if (opened != null && uri != null) {
                                                val newId = uri.toString()
                                                updateDocument(opened.id) {
                                                    it.copy(id = newId, name = resultingName, uri = uri)
                                                }
                                                if (selectedId == opened.id) selectedId = newId
                                            }
                                            status = "Renamed to: $resultingName"
                                        }
                                    }
                                    if (refreshError != null) {
                                        status += "; folder refresh failed: ${refreshError.message}"
                                    }
                                }.onFailure { status = "Project operation failed: ${it.message}" }
                            }
                        }
                        projectAction = null
                        projectTarget = null
                        projectTargetName = null
                    }) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { projectAction = null; projectTarget = null }) { Text("Cancel") }
                }
            )
        }

        if (projectAction == "delete") {
            val target = projectTarget
            AlertDialog(
                onDismissRequest = { projectAction = null; projectTarget = null; projectTargetName = null },
                title = { Text("Delete item?") },
                text = { Text("This permanently deletes ${projectTargetName ?: "the selected item"} from the selected project folder. This cannot be undone.") },
                confirmButton = {
                    TextButton(onClick = {
                        val folder = currentFolder
                        val item = projectTarget
                        if (folder == null || item == null) {
                            status = "Cannot delete this item"
                        } else {
                            val uriText = item.uri.toString()
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        if (!folder.canWrite()) error("Folder is not writable")
                                        val itemName = item.name ?: "item"
                                        if (!item.delete()) error("Storage provider could not delete this item")
                                        itemName
                                    }
                                }
                                result.onSuccess { itemName ->
                                    val removed = documents.filter { it.uri?.toString() == uriText }
                                    documents.removeAll(removed.toSet())
                                    if (documents.isEmpty()) {
                                        documents.add(EditorDocument("welcome", "welcome.kt", TextFieldValue("")))
                                    }
                                    if (removed.any { it.id == selectedId }) selectedId = documents.first().id
                                    val refreshError = runCatchingSuspend { refreshProjectFolder(folder) }.exceptionOrNull()
                                    status = if (refreshError == null) {
                                        "Deleted: $itemName"
                                    } else {
                                        "Deleted: $itemName; folder refresh failed: ${refreshError.message}"
                                    }
                                }.onFailure { status = "Delete failed: ${it.message}" }
                            }
                        }
                        projectAction = null
                        projectTarget = null
                        projectTargetName = null
                    }) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(onClick = { projectAction = null; projectTarget = null }) { Text("Cancel") }
                }
            )
        }
    }
}

private fun prepareBatchFilePatches(
    root: DocumentFile,
    rawJson: String,
    resolver: android.content.ContentResolver
): List<BatchFilePatch> {
    return parseBatchPatchInput(rawJson).map { proposal ->
        val file = findDocumentFile(root, proposal.path)
            ?: error("Target file not found: ${proposal.path}")
        if (!file.isFile) error("Target is not a file: ${proposal.path}")
        val original = resolver.openInputStream(fileUri)?.bufferedReader()?.use { it.readText() }
            ?: error("Cannot read target: ${proposal.path}")
        BatchFilePatch(proposal.path, proposal.content, original)
    }
}

private fun buildContextBundle(
    root: DocumentFile,
    targetPath: String,
    candidatePaths: List<String>,
    resolver: android.content.ContentResolver
): String {
    val paths = (listOf(targetPath) + candidatePaths).distinct().take(8)
    val maxTotalBytes = 32 * 1024
    val maxFileBytes = 8 * 1024
    var totalBytes = 0
    var includedFiles = 0
    val output = StringBuilder()
    output.append("# Pocket Dev Studio source context\n")
    output.append("# Target: ").append(targetPath).append("\n")
    output.append("# Local preview only; no network request or file modification.\n\n")
    paths.forEach { path ->
        val remaining = maxTotalBytes - totalBytes
        if (remaining <= 0) return@forEach
        val file = findDocumentFile(root, path) ?: return@forEach
        val limit = minOf(maxFileBytes, remaining)
        val bytes = runCatching {
            resolver.openInputStream(fileUri)?.use { input ->
                val buffer = ByteArray(limit)
                var used = 0
                while (used < limit) {
                    val count = input.read(buffer, used, limit - used)
                    if (count <= 0) break
                    used += count
                }
                buffer.copyOf(used)
            } ?: ByteArray(0)
        }.getOrDefault(ByteArray(0))
        if (bytes.isEmpty()) return@forEach
        totalBytes += bytes.size
        includedFiles++
        output.append("===== ").append(path).append(" =====\n")
        output.append(bytes.toString(Charsets.UTF_8))
        if (bytes.size == limit) output.append("\n[File content may be truncated by the per-file or total size limit]")
        output.append("\n\n")
    }
    if (totalBytes == 0) return "No readable source files found for this target. Check the path and folder permissions."
    output.append("# Included ").append(includedFiles).append(" files; read ")
        .append(totalBytes).append(" bytes maximum.\n")
    return output.toString()
}

private suspend fun buildProjectIndex(root: DocumentFile, resolver: android.content.ContentResolver): ProjectIndex {
    val scanContext = currentCoroutineContext()
    val indexed = mutableListOf<String>()
    val extensionCounts = linkedMapOf<String, Int>()
    val foundNames = linkedSetOf<String>()
    val manifestFiles = mutableListOf<Pair<String, Uri>>()
    // Keep discovered document URIs so later source reads do not enumerate
    // the same SAF directories again for every path.
    val filesByPath = HashMap<String, Uri>(600)
    val supportedManifests = setOf(
        "package.json", "tsconfig.json", "build.gradle", "build.gradle.kts",
        "settings.gradle", "settings.gradle.kts", "pom.xml", "requirements.txt",
        "pyproject.toml", "cargo.toml", "composer.json", "pubspec.yaml"
    )
    val ignoredDirectories = setOf("node_modules", ".git", "build", ".gradle", ".idea", ".next", "dist", "vendor")
    var truncated = false
    val scanIssues = mutableListOf<ProjectScanIssue>()
    val scanBudget = ProjectScanBudget()

    fun visit(directoryUri: Uri, prefix: String, depth: Int) {
        scanContext.ensureActive()
        if (depth > 10 || indexed.size >= 600 || scanBudget.remainingEntries() == 0 || !scanBudget.enterDirectory()) {
            truncated = true
            return
        }
        val directoryListing = entriesForProjectScan(
            directoryPath = prefix,
            result = readDirectorySafely {
                queryProjectDirectory(resolver, directoryUri, scanBudget.remainingEntries()) {
                    scanContext.ensureActive()
                }
            }
        ) { issue ->
            scanIssues.add(issue)
            truncated = true
        }
        scanContext.ensureActive()
        if (directoryListing.truncated) truncated = true
        val allowedChildren = scanBudget.takeEntries(directoryListing.entries.size)
        if (allowedChildren < directoryListing.entries.size) truncated = true
        val children = directoryListing.entries.take(allowedChildren)
            .sortedWith(compareBy<ProjectIndexChild> { !it.isDirectory }.thenBy { it.name.lowercase() })
        for (child in children) {
            scanContext.ensureActive()
            if (indexed.size >= 600) {
                truncated = true
                break
            }
            val name = child.name
            if (child.isDirectory) {
                if (name !in ignoredDirectories && !name.startsWith(".")) {
                    visit(child.uri, if (prefix.isEmpty()) name else prefix + "/" + name, depth + 1)
                }
            } else {
                val path = if (prefix.isEmpty()) name else prefix + "/" + name
                indexed.add(path)
                filesByPath[path] = child.uri
                val extension = name.substringAfterLast('.', "").lowercase().ifBlank { "[no extension]" }
                extensionCounts[extension] = (extensionCounts[extension] ?: 0) + 1
                foundNames.add(name.lowercase())
                if (name.lowercase() in supportedManifests) manifestFiles.add(path to child.uri)
            }
        }
    }
    visit(root.uri, "", 0)
    val indicators = mutableListOf<String>()
    if ("package.json" in foundNames) indicators.add("Node.js / JavaScript project (package.json found)")
    if ("tsconfig.json" in foundNames) indicators.add("TypeScript configuration found")
    if ("vite.config.js" in foundNames || "vite.config.ts" in foundNames) indicators.add("Vite configuration found")
    if ("next.config.js" in foundNames || "next.config.ts" in foundNames || "next.config.mjs" in foundNames) indicators.add("Next.js configuration found")
    if ("build.gradle" in foundNames || "build.gradle.kts" in foundNames || "settings.gradle" in foundNames || "settings.gradle.kts" in foundNames) indicators.add("Gradle project found")
    if ("pom.xml" in foundNames) indicators.add("Maven project found")
    if ("cargo.toml" in foundNames) indicators.add("Rust / Cargo project found")
    if ("pyproject.toml" in foundNames || "requirements.txt" in foundNames) indicators.add("Python project configuration found")
    if ("composer.json" in foundNames) indicators.add("PHP / Composer project found")
    if ("pubspec.yaml" in foundNames) indicators.add("Flutter / Dart project found")
    if ("dockerfile" in foundNames || "docker-compose.yml" in foundNames || "compose.yaml" in foundNames) indicators.add("Docker configuration found")
    if (indicators.isEmpty()) indicators.add("No common project manifest detected; inspect the indexed paths.")

    var totalManifestBytes = 0
    val manifests = manifestFiles.take(12).mapNotNull { (path, fileUri) ->
        val fileName = path.substringAfterLast('/')
        val remaining = 48 * 1024 - totalManifestBytes
        if (remaining <= 0) return@mapNotNull null
        val limit = minOf(12 * 1024, remaining)
        val bytes = runCatching {
            resolver.openInputStream(fileUri)?.use { input ->
                val buffer = ByteArray(limit)
                var used = 0
                while (used < limit) {
                    val count = input.read(buffer, used, limit - used)
                    if (count <= 0) break
                    used += count
                }
                buffer.copyOf(used)
            } ?: ByteArray(0)
        }.getOrDefault(ByteArray(0))
        totalManifestBytes += bytes.size
        if (bytes.isEmpty()) return@mapNotNull ManifestInfo(path, listOf("Could not read this manifest."))
        val source = bytes.toString(Charsets.UTF_8)
        val summary = mutableListOf<String>()
        if (fileName.equals("package.json", true) || fileName.equals("composer.json", true)) {
            runCatching {
                val json = JSONObject(source)
                json.optString("name").takeIf { it.isNotBlank() }?.let { summary.add("name: " + it) }
                json.optString("version").takeIf { it.isNotBlank() }?.let { summary.add("version: " + it) }
                listOf("scripts", "dependencies", "devDependencies").forEach { key ->
                    val obj = json.optJSONObject(key)
                    if (obj != null) {
                        if (key == "scripts") {
                            obj.keys().asSequence().take(8).forEach { script -> summary.add("script " + script + ": " + obj.optString(script).take(100)) }
                        } else summary.add(key + ": " + obj.length() + " entries")
                    }
                }
            }.onFailure { summary.add("JSON could not be parsed (file may be truncated or invalid).") }
        } else {
            source.lineSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("//") }
                .filter { line ->
                    when {
                        fileName.startsWith("build.gradle") || fileName.startsWith("settings.gradle") ->
                            line.startsWith("plugins") || line.startsWith("id(") || line.startsWith("include") ||
                                line.startsWith("implementation") || line.startsWith("api(") || line.startsWith("classpath")
                        fileName == "requirements.txt" -> true
                        fileName == "pyproject.toml" || fileName.equals("Cargo.toml", true) || fileName == "pubspec.yaml" ->
                            line.startsWith("name") || line.startsWith("version") || line.startsWith("dependencies") ||
                                line.startsWith("  ") || line.startsWith("[")
                        else -> line.startsWith("<project") || line.startsWith("<artifactId") ||
                            line.startsWith("<groupId") || line.startsWith("<version") ||
                            line.startsWith("rootProject.name")
                    }
                }
                .take(8)
                .forEach { summary.add(it.take(140)) }
        }
        if (summary.isEmpty()) summary.add("Manifest found; no concise metadata could be extracted.")
        ManifestInfo(path, summary)
    }
    val sourceExtensions = setOf("kt", "kts", "java", "js", "jsx", "ts", "tsx", "py", "go", "rs", "php", "dart", "swift", "c", "cpp", "h")
    val sourceCandidates = indexed.filter { path ->
        path.substringAfterLast('.', "").lowercase() in sourceExtensions
    }.take(80)
    var totalSourceBytes = 0
    val sourceContexts = sourceCandidates.mapNotNull { path ->
        if (totalSourceBytes >= 512 * 1024) return@mapNotNull null
        val fileUri = filesByPath[path] ?: return@mapNotNull null
        val limit = minOf(16 * 1024, 512 * 1024 - totalSourceBytes)
        val bytes = runCatching {
            resolver.openInputStream(fileUri)?.use { input ->
                val buffer = ByteArray(limit)
                var used = 0
                while (used < limit) {
                    val count = input.read(buffer, used, limit - used)
                    if (count <= 0) break
                    used += count
                }
                buffer.copyOf(used)
            } ?: ByteArray(0)
        }.getOrDefault(ByteArray(0))
        totalSourceBytes += bytes.size
        if (bytes.isEmpty()) return@mapNotNull null
        val lines = bytes.toString(Charsets.UTF_8).lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
        val imports = lines.filter { it.startsWith("import ") || it.startsWith("from ") }.distinct().take(8)
        val declarationPattern = Regex("""^(?:(?:export|public|private|protected|internal|abstract|async|static|final|const)\s+)*(?:class|interface|object|enum|fun|function|def|struct|type|trait)\s+[A-Za-z_$][A-Za-z0-9_$]*""")
        val declarations = lines.filter { declarationPattern.containsMatchIn(it) }.distinct().take(12).map { it.take(140) }
        if (imports.isEmpty() && declarations.isEmpty()) null else SourceSummary(path, imports, declarations)
    }
    val importEdges = buildImportRelationships(sourceContexts, sourceCandidates)
    return ProjectIndex(indexed, extensionCounts, indicators, manifests, sourceContexts, importEdges, truncated, scanIssues)
}

private fun findDocumentFile(root: DocumentFile, relativePath: String): DocumentFile? {
    var current = root
    val segments = relativePath.split('/').filter { it.isNotBlank() }
    for (segment in segments) {
        current = current.listFiles().firstOrNull { it.name == segment } ?: return null
    }
    return current.takeIf { it.isFile }
}

private fun encryptAndStoreApiKey(context: android.content.Context, apiKey: String) {
    val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val alias = "pocket_studio_ai_key"
    val secretKey = (keyStore.getKey(alias, null) as? javax.crypto.SecretKey) ?: run {
        val generator = javax.crypto.KeyGenerator.getInstance(
            android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                alias,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        generator.generateKey()
    }
    val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secretKey)
    val encrypted = cipher.doFinal(apiKey.toByteArray(Charsets.UTF_8))
    val prefs = context.getSharedPreferences("ai_provider", 0)
    prefs.edit()
        .putString("key_iv", android.util.Base64.encodeToString(cipher.iv, android.util.Base64.NO_WRAP))
        .putString("key_ciphertext", android.util.Base64.encodeToString(encrypted, android.util.Base64.NO_WRAP))
        .apply()
}

private fun loadApiKey(context: android.content.Context): String? = runCatching {
    val prefs = context.getSharedPreferences("ai_provider", 0)
    val iv = android.util.Base64.decode(prefs.getString("key_iv", null), android.util.Base64.NO_WRAP)
    val ciphertext = android.util.Base64.decode(prefs.getString("key_ciphertext", null), android.util.Base64.NO_WRAP)
    val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val secretKey = keyStore.getKey("pocket_studio_ai_key", null) as javax.crypto.SecretKey
    val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secretKey, javax.crypto.spec.GCMParameterSpec(128, iv))
    String(cipher.doFinal(ciphertext), Charsets.UTF_8)
}.getOrNull()

private fun callOpenAiCompatible(baseUrl: String, model: String, apiKey: String, prompt: String): String {
    require(prompt.length <= 48 * 1024) { "Prompt melebihi batas 48 KB" }
    require(baseUrl.startsWith("https://")) { "Provider endpoint must use HTTPS" }
    val base = baseUrl.trim().trimEnd('/')
    val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 15000
        connection.readTimeout = 60000
        connection.doOutput = true
        connection.setRequestProperty("Authorization", "Bearer $apiKey")
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.setRequestProperty("Accept", "application/json")
        val payload = JSONObject().apply {
            put("model", model)
            put("temperature", 0.1)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        }.toString()
        connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader()?.use { reader ->
            val output = StringBuilder()
            val buffer = CharArray(4096)
            while (output.length < 128 * 1024) {
                val count = reader.read(buffer, 0, minOf(buffer.size, 128 * 1024 - output.length))
                if (count <= 0) break
                output.append(buffer, 0, count)
            }
            output.toString()
        }.orEmpty()
        if (code !in 200..299) {
            val detail = runCatching { JSONObject(body).optString("error", body) }.getOrDefault(body)
            error("HTTP $code: ${detail.take(500)}")
        }
        val root = JSONObject(body)
        val content = root.getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").get("content")
        val text = when (content) {
            is String -> content
            is JSONArray -> buildString {
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i)
                    if (part != null) append(part.optString("text"))
                }
            }
            else -> content.toString()
        }.trim()
        require(text.isNotBlank()) { "Model mengembalikan respons kosong" }
        return text.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    } finally {
        connection.disconnect()
    }
}

private fun shellQuote(value: String): String =
    "'" + value.replace("'", "'\\''") + "'"

private fun syntaxHighlighting(): VisualTransformation = VisualTransformation { input ->
    val source = input.text
    val styled = buildAnnotatedString {
        append(source)
        val tokens = Regex(
            """//[^\n]*|/\*[\s\S]*?\*/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\x60[^\x60]*\x60|\b(?:fun|val|var|class|object|interface|if|else|when|for|while|return|import|package|public|private|const|let|function|async|await|new|true|false|null|this|try|catch|throw)\b|\b\d+(?:\.\d+)?\b"""
        )
        tokens.findAll(source).forEach { match ->
            val token = match.value
            val color = when {
                token.startsWith("//") || token.startsWith("/*") -> Color(0xFF7F9F7F)
                token.startsWith("\"") || token.startsWith("'") || token.startsWith("`") -> Color(0xFFCE9178)
                token.firstOrNull()?.isDigit() == true -> Color(0xFFB5CEA8)
                else -> Color(0xFFC586C0)
            }
            addStyle(SpanStyle(color = color), match.range.first, match.range.last + 1)
        }
    }
    TransformedText(styled, OffsetMapping.Identity)
}

@Composable
private fun FeaturePlaceholder(title: String, message: String) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(message, style = MaterialTheme.typography.bodyMedium)
        Text(
            "This capability is not implemented yet; the app will clearly distinguish working features from planned features.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}


private fun persistDocuments(
    context: android.content.Context,
    documents: List<EditorDocument>,
    selectedId: String
) {
    val array = JSONArray()
    documents.forEach { doc ->
        array.put(JSONObject().apply {
            put("id", doc.id)
            put("name", doc.name)
            put("text", doc.value.text)
            put("uri", doc.uri?.toString() ?: JSONObject.NULL)
            put("dirty", doc.dirty)
        })
    }
    context.getSharedPreferences("pocket_studio", 0).edit()
        .putString("draft_documents", array.toString())
        .putString("selected_id", selectedId)
        .apply()
}

private fun restoreDocuments(context: android.content.Context): Pair<List<EditorDocument>, String> {
    val prefs = context.getSharedPreferences("pocket_studio", 0)
    val raw = prefs.getString("draft_documents", null) ?: return emptyList<EditorDocument>() to ""
    return runCatching {
        val array = JSONArray(raw)
        val restored = buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val uriText = item.optString("uri").takeUnless { it.isBlank() || it == "null" }
                add(
                    EditorDocument(
                        id = item.getString("id"),
                        name = item.optString("name", "recovered.txt"),
                        value = TextFieldValue(item.optString("text", "")),
                        uri = uriText?.let(Uri::parse),
                        dirty = item.optBoolean("dirty", true)
                    )
                )
            }
        }
        restored to prefs.getString("selected_id", "").orEmpty()
    }.getOrElse { emptyList<EditorDocument>() to "" }
}
