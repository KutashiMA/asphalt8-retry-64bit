package dev.armbat.a8

import android.content.Context
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.armbat.ApkInfo
import dev.armbat.AppIcon
import dev.armbat.GuestActivity
import dev.armbat.GuestStorage
import dev.armbat.Library
import dev.armbat.R
import java.io.File
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Colors = darkColorScheme(
    primary = Color(0xFFFF9F2E),
    onPrimary = Color(0xFF1B1200),
    background = Color(0xFF0E1116),
    onBackground = Color(0xFFF1F3F6),
    surface = Color(0xFF1A1F27),
    onSurface = Color(0xFFF1F3F6),
    onSurfaceVariant = Color(0xFFA9B2BF),
    outline = Color(0xFF4A5462),
    error = Color(0xFFFF8A80),
)

private enum class Step { ACCESS, FOLDER, ARCHIVE, OPTIONS, SAVE, READY }

/** Everything the screens depend on, read from disk in one go. */
private data class State(
    val access: Boolean,
    val folder: File?,
    val found: List<File>,
    val game: ApkInfo?,
    val options: Boolean,
    val askSave: Boolean,
) {
    /** The first thing that is still open. A folder that went missing opens its step again. */
    val step: Step
        get() = when {
            !access -> Step.ACCESS
            folder == null -> Step.FOLDER
            game == null -> Step.ARCHIVE
            !options -> Step.OPTIONS
            askSave -> Step.SAVE
            else -> Step.READY
        }
}

private fun read(context: Context, library: Library): State {
    if (!GuestStorage.isAvailable()) {
        return State(false, null, emptyList(), null, A8Setup.optionsDone(context), false)
    }
    val folder = if (A8Setup.folderReady(context)) A8Setup.folder() else null
    return State(
        access = true,
        folder = folder,
        found = A8Setup.findFolders(),
        game = library.read().firstOrNull {
            A8.isGame(it.packageName) && A8Setup.checkArchive(context, File(it.path)) == A8Setup.Archive.GOOD
        },
        options = A8Setup.optionsDone(context),
        askSave = folder != null && A8Setup.shouldAskSave(context),
    )
}

/**
 * The application's only screen: the setup on the first launch, one question at
 * a time, and after that the game with its Play button.
 *
 * [resumes] counts the activity's returns to the foreground. The file access is
 * granted on a system page and files can change meanwhile, so each one reads
 * the state again.
 */
@Composable
internal fun A8Home(library: Library, resumes: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<State?>(null) }
    var changes by remember { mutableStateOf(0) }
    var settings by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(resumes, changes) {
        val fresh = withContext(Dispatchers.IO) { read(context, library) }
        state = fresh
        // The first start would otherwise spend its time on rewriting the dex.
        if (fresh.folder != null && fresh.game != null) {
            library.warm(listOf(fresh.game))
        }
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            scope.launch {
                message = null
                when (val found = withContext(Dispatchers.IO) { A8Setup.resolveFolder(uri) }) {
                    is A8Setup.Folder.Good -> {
                        A8Setup.setFolder(context, found.folder)
                        changes++
                    }
                    A8Setup.Folder.NoPath -> message = context.getString(R.string.a8_folder_no_path)
                    A8Setup.Folder.Incomplete -> message = context.getString(R.string.a8_folder_incomplete)
                    A8Setup.Folder.Wrong -> message = context.getString(R.string.a8_folder_wrong)
                }
            }
        }
    }

    fun import(uri: Uri) {
        scope.launch {
            message = null
            busy = true
            var verdict = A8Setup.Archive.UNREADABLE
            val result = withContext(Dispatchers.IO) {
                library.import(uri, replace = true) { file ->
                    verdict = A8Setup.checkArchive(context, file)
                    verdict == A8Setup.Archive.GOOD
                }
            }
            busy = false
            if (result is Library.Import.Added) {
                changes++
            } else {
                message = context.getString(
                    when (verdict) {
                        A8Setup.Archive.NOT_THE_MOD -> R.string.a8_apk_not_mod
                        A8Setup.Archive.OTHER_VERSION -> R.string.a8_apk_other_version
                        A8Setup.Archive.NOT_THE_GAME -> R.string.a8_apk_not_game
                        else -> R.string.a8_apk_unreadable
                    },
                )
            }
        }
    }

    val pickArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { import(it) }
    }
    // File managers disagree on the type of an APK, so every file can be picked
    // and the content decides.
    val chooseArchive = { pickArchive.launch(arrayOf("*/*")) }

    MaterialTheme(colorScheme = Colors) {
        Box(
            Modifier.fillMaxSize().background(Colors.background).safeDrawingPadding(),
            contentAlignment = Alignment.Center,
        ) {
            val now = state
            when {
                now == null -> CircularProgressIndicator()
                busy -> Page {
                    CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                    Body(stringResource(R.string.a8_apk_adding), center = true)
                }
                now.step == Step.READY && settings -> Settings(
                    now, message,
                    onFolder = { pickFolder.launch(null) },
                    onArchive = chooseArchive,
                    onBack = { settings = false; message = null },
                )
                now.step == Step.READY -> Ready(now.game!!) { settings = true }
                else -> Page {
                    StepHeader(now.step)
                    when (now.step) {
                        Step.ACCESS -> {
                            Title(stringResource(R.string.a8_access_title))
                            Body(stringResource(R.string.a8_access_text))
                            Primary(stringResource(R.string.a8_access_button)) { GuestStorage.request(context) }
                        }
                        Step.FOLDER -> {
                            Title(stringResource(R.string.a8_folder_title))
                            Body(stringResource(R.string.a8_folder_text))
                            now.found.forEach { folder ->
                                Card {
                                    Small(stringResource(R.string.a8_folder_found))
                                    Body(shownPath(folder))
                                    Primary(stringResource(R.string.a8_folder_use)) {
                                        message = null
                                        A8Setup.setFolder(context, folder)
                                        changes++
                                    }
                                }
                            }
                            Problem(message)
                            if (now.found.isEmpty()) {
                                Primary(stringResource(R.string.a8_folder_choose)) { pickFolder.launch(null) }
                            } else {
                                Secondary(stringResource(R.string.a8_folder_choose_other)) { pickFolder.launch(null) }
                            }
                        }
                        Step.ARCHIVE -> {
                            Title(stringResource(R.string.a8_apk_title))
                            Body(stringResource(R.string.a8_apk_text))
                            Problem(message)
                            Primary(stringResource(R.string.a8_apk_choose)) { chooseArchive() }
                        }
                        Step.OPTIONS -> {
                            Title(stringResource(R.string.a8_options_title))
                            BonusRow()
                            Small(stringResource(R.string.a8_options_always))
                            Primary(stringResource(R.string.a8_continue)) {
                                A8Setup.setOptionsDone(context)
                                changes++
                            }
                        }
                        else -> {
                            Title(stringResource(R.string.a8_save_title))
                            Body(
                                stringResource(
                                    R.string.a8_save_text,
                                    DateFormat.getMediumDateFormat(context).format(Date(A8Setup.saveDate())),
                                ),
                            )
                            Problem(message)
                            Primary(stringResource(R.string.a8_save_use)) {
                                scope.launch {
                                    message = null
                                    busy = true
                                    val done = withContext(Dispatchers.IO) { runCatching { A8Setup.useSave() } }
                                    busy = false
                                    done.onSuccess {
                                        A8Setup.setSaveAsked(context)
                                        changes++
                                    }.onFailure {
                                        message = context.getString(R.string.a8_save_failed, it.message ?: it.toString())
                                    }
                                }
                            }
                            Secondary(stringResource(R.string.a8_save_new)) {
                                A8Setup.setSaveAsked(context)
                                changes++
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Ready(game: ApkInfo, onSettings: () -> Unit) {
    val context = LocalContext.current
    val name = stringResource(R.string.a8_game_name)
    Page {
        AppIcon(
            game.iconPath, name,
            Modifier.align(Alignment.CenterHorizontally).size(96.dp).clip(RoundedCornerShape(20.dp)),
        )
        Text(
            name,
            Modifier.fillMaxWidth(),
            color = Colors.onBackground,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = { GuestActivity.start(context, game.path, name, game.iconPath) },
            modifier = Modifier.fillMaxWidth().height(64.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(stringResource(R.string.a8_play), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        TextButton(onSettings, Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.a8_settings), color = Colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun Settings(
    state: State,
    message: String?,
    onFolder: () -> Unit,
    onArchive: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    BackHandler(onBack = onBack)
    Page {
        Title(stringResource(R.string.a8_settings))
        BonusRow()
        Choice(stringResource(R.string.a8_folder_title), state.folder?.let { shownPath(it) }.orEmpty(), onFolder)
        Choice(stringResource(R.string.a8_apk_row), stringResource(R.string.a8_apk_current, state.game?.version.orEmpty()), onArchive)
        Problem(message)
        Small(stringResource(R.string.a8_about, version))
        Primary(stringResource(R.string.a8_done), onBack)
    }
}

/** The path the way a file manager names it. */
@Composable
private fun shownPath(folder: File): String {
    val storage = android.os.Environment.getExternalStorageDirectory().path
    return if (folder.path.startsWith("$storage/")) {
        stringResource(R.string.a8_internal_storage) + folder.path.removePrefix(storage)
    } else {
        folder.path
    }
}

@Composable
private fun BonusRow() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(A8.maxBonus(context)) }
    fun toggle() {
        on = !on
        A8.setMaxBonus(context, on)
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Colors.surface)
            .clickable { toggle() }.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Body(stringResource(R.string.a8_bonus))
            Small(stringResource(if (on) R.string.a8_bonus_on else R.string.a8_bonus_off))
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = on, onCheckedChange = { toggle() })
    }
}

@Composable
private fun Choice(title: String, value: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Colors.surface)
            .clickable(onClick = onClick).padding(16.dp),
    ) {
        Body(title)
        Small(value)
        Text(stringResource(R.string.a8_change), color = Colors.primary, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.widthIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Colors.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun StepHeader(step: Step) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.app_name), color = Colors.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (index in 0 until Step.READY.ordinal) {
                Box(
                    Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (index <= step.ordinal) Colors.primary else Colors.outline),
                )
            }
        }
    }
}

@Composable
private fun Title(text: String) =
    Text(text, color = Colors.onBackground, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Body(text: String, center: Boolean = false) = Text(
    text,
    if (center) Modifier.fillMaxWidth() else Modifier,
    color = Colors.onBackground,
    fontSize = 16.sp,
    lineHeight = 23.sp,
    textAlign = if (center) TextAlign.Center else null,
)

@Composable
private fun Small(text: String) =
    Text(text, color = Colors.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp)

@Composable
private fun Problem(text: String?) {
    if (text != null) {
        Text(text, color = Colors.error, fontSize = 15.sp, lineHeight = 21.sp)
    }
}

@Composable
private fun Primary(text: String, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp)) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }

@Composable
private fun Secondary(text: String, onClick: () -> Unit) =
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp)) {
        Text(text, fontSize = 16.sp)
    }
