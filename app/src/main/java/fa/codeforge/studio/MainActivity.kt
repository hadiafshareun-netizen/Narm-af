package fa.codeforge.studio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Ink = Color(0xFF101827)
private val Panel = Color(0xFF192438)
private val Accent = Color(0xFF57D6B2)
private val Muted = Color(0xFF9BAAC0)

class MainActivity : ComponentActivity() {
    private var workspaceUri by mutableStateOf<Uri?>(null)
    private var termuxPath by mutableStateOf("/storage/emulated/0/CodeForgeFA")
    private var output by mutableStateOf("آماده‌به‌کار")
    private var selectedTab by mutableStateOf(0)
    private var filesList by mutableStateOf(listOf<String>())
    private var busy by mutableStateOf(false)

    private val chooseWorkspace = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            workspaceUri = uri
            getSharedPreferences("settings", MODE_PRIVATE).edit().putString("workspace_uri", uri.toString()).apply()
            refreshFiles()
            toast("پوشه پروژه انتخاب شد")
        }
    }
    private val importFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) copyIntoWorkspace(uris)
    }
    private val importZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) copyIntoWorkspace(listOf(uri))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val saved = getSharedPreferences("settings", MODE_PRIVATE).getString("workspace_uri", null)
        if (saved != null) workspaceUri = Uri.parse(saved)
        termuxPath = getSharedPreferences("settings", MODE_PRIVATE).getString("termux_path", termuxPath) ?: termuxPath
        refreshFiles()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Accent, background = Ink, surface = Panel,
                onBackground = Color.White, onSurface = Color.White
            )) {
                StudioScreen(
                    tab = selectedTab, onTab = { selectedTab = it },
                    workspace = workspaceUri?.lastPathSegment ?: "هنوز انتخاب نشده",
                    path = termuxPath, onPath = { termuxPath = it; getSharedPreferences("settings", MODE_PRIVATE).edit().putString("termux_path", it).apply() },
                    files = filesList, output = output, busy = busy,
                    chooseWorkspace = { chooseWorkspace.launch(null) },
                    importFiles = { importFiles.launch(arrayOf("*/*")) },
                    importZip = { importZip.launch(arrayOf("application/zip", "application/x-zip-compressed")) },
                    refresh = { refreshFiles() },
                    run = { action -> runTermux(action) },
                    onCreateProject = { createProjectDialog() }
                )
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun refreshFiles() {
        val root = workspaceUri?.let { DocumentFile.fromTreeUri(this, it) }
        filesList = root?.listFiles()?.map { (if (it.isDirectory) "📁 " else "📄 ") + it.name.orEmpty() }?.sorted() ?: emptyList()
    }

    private fun copyIntoWorkspace(uris: List<Uri>) {
        val root = workspaceUri?.let { DocumentFile.fromTreeUri(this, it) }
        if (root == null) { toast("ابتدا پوشه پروژه را انتخاب کن"); return }
        var count = 0
        try {
            uris.forEach { uri ->
                val name = DocumentFile.fromSingleUri(this, uri)?.name ?: "imported_file"
                val safeName = name.substringAfterLast('/').replace(Regex("[\\\\/:*?\"<>|]"), "_")
                val target = root.findFile(safeName) ?: root.createFile(contentResolver.getType(uri) ?: "application/octet-stream", safeName)
                if (target != null) {
                    contentResolver.openInputStream(uri)?.use { input ->
                        contentResolver.openOutputStream(target.uri, "wt")?.use { output -> input.copyTo(output) }
                    }
                    count++
                }
            }
            refreshFiles()
            output = "$count فایل وارد فضای پروژه شد."
        } catch (e: Exception) { output = "خطای ورود فایل: ${e.message}" }
    }

    private fun createProjectDialog() {
        val root = workspaceUri?.let { DocumentFile.fromTreeUri(this, it) }
        if (root == null) { toast("ابتدا پوشه کاری را انتخاب کن"); return }
        val name = "Project-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        if (root.createDirectory(name) != null) {
            output = "پروژه $name ساخته شد."
            refreshFiles()
        }
    }

    private fun runTermux(action: String) {
        val allowed = mapOf(
            "git_status" to listOf("git", "status", "--short", "--branch"),
            "git_init" to listOf("git", "init"),
            "git_add" to listOf("git", "add", "-A"),
            "build_gradle" to listOf("bash", "-lc", "if [ -x ./gradlew ]; then ./gradlew assembleDebug; elif command -v gradle >/dev/null 2>&1; then gradle assembleDebug; else echo 'Gradle یا gradlew پیدا نشد'; exit 127; fi")
        )
        val args = allowed[action]
        if (args == null) { output = "این عملیات مجاز نیست."; return }
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", args.first())
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args.drop(1).toTypedArray())
            putExtra("com.termux.RUN_COMMAND_WORKDIR", termuxPath)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
        }
        try {
            startService(intent)
            output = "دستور به Termux ارسال شد: ${args.joinToString(" ")}\nخروجی در نشست Termux نمایش داده می‌شود."
        } catch (e: Exception) {
            output = "اتصال ناموفق: ${e.message}\nTermux را نصب کن و گزینه Allow external apps را فعال کن."
        }
    }
}

@Composable
private fun StudioScreen(
    tab: Int, onTab: (Int) -> Unit, workspace: String, path: String, onPath: (String) -> Unit,
    files: List<String>, output: String, busy: Boolean, chooseWorkspace: () -> Unit,
    importFiles: () -> Unit, importZip: () -> Unit, refresh: () -> Unit,
    run: (String) -> Unit, onCreateProject: () -> Unit
) {
    var showPath by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = Ink,
        bottomBar = {
            NavigationBar(containerColor = Panel) {
                NavigationBarItem(selected = tab == 0, onClick = { onTab(0) }, icon = { Icon(Icons.Default.Dashboard, null) }, label = { Text("خانه") })
                NavigationBarItem(selected = tab == 1, onClick = { onTab(1) }, icon = { Icon(Icons.Default.Folder, null) }, label = { Text("پروژه‌ها") })
                NavigationBarItem(selected = tab == 2, onClick = { onTab(2) }, icon = { Icon(Icons.Default.Terminal, null) }, label = { Text("ترمینال") })
                NavigationBarItem(selected = tab == 3, onClick = { onTab(3) }, icon = { Icon(Icons.Default.Security, null) }, label = { Text("امنیت") })
            }
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("CODEFORGE", color = Accent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Text("استودیوی توسعه فارسی", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    }
                    Surface(shape = RoundedCornerShape(14.dp), color = Panel) {
                        Icon(Icons.Default.Code, null, tint = Accent, modifier = Modifier.padding(14.dp).size(28.dp))
                    }
                }
            }
            when (tab) {
                0 -> {
                    item { CardBlock("فضای کاری", workspace, "انتخاب پوشه پروژه", chooseWorkspace) }
                    item {
                        Text("دسترسی سریع", color = Color.White, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionTile("افزودن فایل", Icons.Default.Add, Modifier.weight(1f), importFiles)
                            ActionTile("ورود ZIP", Icons.Default.FolderZip, Modifier.weight(1f), importZip)
                            ActionTile("پروژه جدید", Icons.Default.CreateNewFolder, Modifier.weight(1f), onCreateProject)
                        }
                    }
                    item { GitPanel(run) }
                    item { OutputPanel(output) }
                }
                1 -> {
                    item { CardBlock("پوشه کاری", workspace, "تغییر پوشه", chooseWorkspace) }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("فایل‌ها و پوشه‌ها", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            IconButton(onClick = refresh) { Icon(Icons.Default.Refresh, null, tint = Accent) }
                            IconButton(onClick = importFiles) { Icon(Icons.Default.Add, null, tint = Accent) }
                        }
                    }
                    if (files.isEmpty()) item { Text("هنوز فایلی در این پوشه نیست.", color = Muted) }
                    items(files) { f -> Surface(color = Panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) { Text(f, color = Color.White, modifier = Modifier.padding(14.dp)) } }
                    item { Button(onClick = importZip, modifier = Modifier.fillMaxWidth()) { Text("افزودن فایل ZIP") } }
                }
                2 -> {
                    item { Text("اتصال Termux", color = Color.White, fontWeight = FontWeight.Bold) }
                    item {
                        OutlinedTextField(value = path, onValueChange = onPath, label = { Text("مسیر پوشه در Termux") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Text("این مسیر باید دقیقاً به همان پوشه‌ای اشاره کند که در فایل‌منیجر انتخاب کرده‌ای.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    item { GitPanel(run) }
                    item { OutputPanel(output) }
                }
                else -> {
                    item { SecurityPanel() }
                    item { OutputPanel("کلیدهای دسترسی در این نسخه هنوز به سرویس GitHub متصل نشده‌اند. از ثبت توکن در فایل‌های پروژه خودداری کن.") }
                }
            }
            item { Spacer(Modifier.height(10.dp)) }
        }
    }
}

@Composable private fun CardBlock(title: String, value: String, action: String, click: () -> Unit) {
    Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = Muted)
            Text(value, color = Color.White, fontWeight = FontWeight.SemiBold)
            OutlinedButton(onClick = click, modifier = Modifier.fillMaxWidth()) { Text(action) }
        }
    }
}
@Composable private fun ActionTile(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, click: () -> Unit) {
    Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = modifier.clickable { click() }) {
        Column(Modifier.padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Accent)
            Spacer(Modifier.height(6.dp))
            Text(title, color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
    }
}
@Composable private fun GitPanel(run: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text("ابزارهای Git و ساخت", color = Color.White, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { run("git_init") }, modifier = Modifier.weight(1f)) { Text("شروع Git") }
            OutlinedButton(onClick = { run("git_status") }, modifier = Modifier.weight(1f)) { Text("وضعیت") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { run("git_add") }, modifier = Modifier.weight(1f)) { Text("افزودن تغییرات") }
            OutlinedButton(onClick = { run("build_gradle") }, modifier = Modifier.weight(1f)) { Text("ساخت APK") }
        }
    }
}
@Composable private fun OutputPanel(text: String) {
    Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("گزارش عملیات", color = Accent, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(text, color = Color.White, style = MaterialTheme.typography.bodySmall)
        }
    }
}
@Composable private fun SecurityPanel() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("مرکز امنیت", color = Color.White, fontWeight = FontWeight.Bold)
        listOf("دسترسی فایل فقط با انتخاب مستقیم کاربر", "فهرست محدود دستورات Termux", "عدم ذخیره رمز یا توکن در سورس", "عدم ارسال اطلاعات به سرور واسط").forEach {
            Surface(color = Panel, shape = RoundedCornerShape(12.dp)) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.CheckCircle, null, tint = Accent)
                    Spacer(Modifier.width(10.dp))
                    Text(it, color = Color.White)
                }
            }
        }
        Text("این موارد طراحی نسخه اولیه هستند؛ پیش از انتشار عمومی باید آزمون امنیتی مستقل انجام شود.", color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}
