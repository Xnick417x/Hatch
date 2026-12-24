package io.github.xnick417x.hatch.feature.browser

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.files.ApkInspectResult
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.JobNotices
import io.github.xnick417x.hatch.files.PackageBundleInfo
import io.github.xnick417x.hatch.files.R as FilesR
import io.github.xnick417x.hatch.files.SplitCategory
import io.github.xnick417x.hatch.files.XapkCodec
import io.github.xnick417x.hatch.files.XapkInstallState
import io.github.xnick417x.hatch.files.XapkInstaller
import io.github.xnick417x.hatch.files.XapkPackMetadata
import io.github.xnick417x.hatch.ui.components.Badge
import io.github.xnick417x.hatch.ui.components.FileIcon
import io.github.xnick417x.hatch.ui.components.rememberFormats
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun XapkInspectorDialog(
    path: String,
    onOpenAsArchive: (String) -> Unit,
    onExtracted: (message: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val formats = rememberFormats()
    val scope = rememberCoroutineScope()
    val installState by XapkInstaller.state.collectAsState()

    var loading by remember(path) { mutableStateOf(true) }
    var loadError by remember(path) { mutableStateOf<String?>(null) }
    var info by remember(path) { mutableStateOf<PackageBundleInfo?>(null) }
    var selectedApks by remember(path) { mutableStateOf<Set<String>>(emptySet()) }
    var selectedObbs by remember(path) { mutableStateOf<Set<String>>(emptySet()) }
    var permissionHint by remember(path) { mutableStateOf(false) }
    var extracting by remember(path) { mutableStateOf<Triple<Int, Int, String>?>(null) }
    var extractError by remember(path) { mutableStateOf<String?>(null) }

    DisposableEffect(path) {
        XapkInstaller.reset()
        onDispose { XapkInstaller.reset() }
    }

    LaunchedEffect(path) {
        loading = true
        loadError = null
        val profile = XapkInstaller.deviceProfile(context)
        val res = withContext(Dispatchers.IO) { XapkCodec.inspect(File(path), profile) }
        res.fold(
            onSuccess = { decoded ->
                info = decoded
                selectedApks = decoded.recommendedApkPaths
                selectedObbs = decoded.obbs.mapTo(LinkedHashSet()) { it.entryPath }
            },
            onFailure = { err ->
                loadError = err.message ?: resources.getString(R.string.browser_xapk_invalid)
            },
        )
        loading = false
    }

    val bundle = info
    val iconBitmap = remember(bundle?.iconBytes) {
        bundle?.iconBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    val busy = extracting != null || installState is XapkInstallState.Preparing || installState is XapkInstallState.PendingConfirmation
    val allowUnknownText = stringResource(R.string.browser_xapk_allow_unknown)

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap,
                        contentDescription = null,
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
                    )
                } else {
                    FileIcon(FileKind.APK, size = 40.dp)
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            bundle?.appName ?: nameOf(path),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (bundle != null) {
                            Badge(bundle.format.label)
                        }
                    }
                    bundle?.packageName?.let { pkg ->
                        Text(
                            pkg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    loading -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(R.string.browser_xapk_loading), style = MaterialTheme.typography.bodyMedium)
                    }
                    loadError != null -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Text(
                                "${stringResource(R.string.browser_xapk_load_failed)}: $loadError",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    bundle != null -> {
                        val versionName = bundle.versionName
                        val versionCode = bundle.versionCode
                        val verLine = when {
                            versionName != null && versionCode != null ->
                                stringResource(R.string.browser_xapk_version, versionName, versionCode)
                            versionName != null -> versionName
                            else -> null
                        }
                        if (verLine != null) {
                            Text(
                                "$verLine · ${formats.size(bundle.totalSizeBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                formats.size(bundle.totalSizeBytes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val minSdk = bundle.minSdk
                        val targetSdk = bundle.targetSdk
                        if (minSdk != null && targetSdk != null) {
                            Text(
                                stringResource(R.string.browser_xapk_sdk, minSdk, targetSdk),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (bundle.hasIncompatibleAbiOnly) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Outlined.Warning, contentDescription = null)
                                    Text(stringResource(R.string.browser_xapk_abi_warning), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }

                        if (permissionHint) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(allowUnknownText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(10.dp))
                            }
                        }

                        XapkStatusBanner(installState, extracting, extractError)

                        HorizontalDivider()
                        Text(
                            stringResource(R.string.browser_xapk_splits_header, selectedApks.size, bundle.apks.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        bundle.apks.forEach { apk ->
                            val checked = apk.entryPath in selectedApks
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !busy) {
                                        selectedApks = if (checked) selectedApks - apk.entryPath else selectedApks + apk.entryPath
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    enabled = !busy,
                                    onCheckedChange = {
                                        selectedApks = if (it) selectedApks + apk.entryPath else selectedApks - apk.entryPath
                                    },
                                )
                                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                                    Text(apk.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Badge(splitTagText(apk.category, apk.qualifier))
                                        Text(
                                            formats.shortSize(apk.sizeBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        if (bundle.obbs.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                stringResource(R.string.browser_xapk_obbs_header, selectedObbs.size, bundle.obbs.size),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            bundle.obbs.forEach { obb ->
                                val checked = obb.entryPath in selectedObbs
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !busy) {
                                            selectedObbs = if (checked) selectedObbs - obb.entryPath else selectedObbs + obb.entryPath
                                        }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        enabled = !busy,
                                        onCheckedChange = {
                                            selectedObbs = if (it) selectedObbs + obb.entryPath else selectedObbs - obb.entryPath
                                        },
                                    )
                                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                                        Text(obb.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${obb.installPath} · ${formats.shortSize(obb.sizeBytes)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (bundle != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !busy && (selectedApks.isNotEmpty() || selectedObbs.isNotEmpty()),
                        onClick = {
                            extractError = null
                            val srcFile = File(bundle.filePath)
                            val outDir = uniqueDir(srcFile.parentFile ?: File("/"), srcFile.nameWithoutExtension)
                            val entriesToExtract = selectedApks + selectedObbs
                            // Busy before the tap returns, so double taps can't clash.
                            extracting = Triple(0, entriesToExtract.size, "")
                            scope.launch {
                                val res = JobNotices.track(resources.getString(FilesR.string.files_op_extracting, srcFile.name), outDir.path) {
                                    XapkCodec.extract(srcFile, outDir, entriesToExtract) { done, total, name ->
                                        extracting = Triple(done, total, name)
                                    }
                                }
                                extracting = null
                                res.fold(
                                    onSuccess = { count ->
                                        onExtracted(resources.getString(R.string.browser_xapk_extracted, count, outDir.name))
                                    },
                                    onFailure = { err ->
                                        extractError = err.message ?: resources.getString(R.string.browser_xapk_extract_failed)
                                    },
                                )
                            }
                        },
                    ) {
                        Text(stringResource(R.string.browser_xapk_extract))
                    }
                    Button(
                        enabled = !busy && selectedApks.isNotEmpty(),
                        onClick = {
                            permissionHint = false
                            if (!XapkInstaller.canInstall(context)) {
                                permissionHint = true
                                XapkInstaller.openInstallPermissionSettings(context)
                            } else {
                                scope.launch {
                                    XapkInstaller.install(context, bundle, selectedApks, selectedObbs)
                                }
                            }
                        },
                    ) {
                        Text(stringResource(R.string.browser_xapk_install))
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (bundle != null) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            onDismiss()
                            onOpenAsArchive(path)
                        },
                    ) {
                        Text(stringResource(R.string.browser_xapk_browse_archive))
                    }
                }
                TextButton(enabled = !busy, onClick = onDismiss) {
                    Text(stringResource(R.string.browser_close))
                }
            }
        },
    )
}

@Composable
private fun XapkStatusBanner(
    installState: XapkInstallState,
    extracting: Triple<Int, Int, String>?,
    extractError: String?,
) {
    if (extracting != null) {
        val (done, total, name) = extracting
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (total > 0) {
                LinearProgressIndicator(progress = { done.toFloat() / total.toFloat() }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Text(stringResource(R.string.browser_xapk_extracting, done, total, name), style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    if (extractError != null) {
        Text(extractError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        return
    }
    when (installState) {
        XapkInstallState.Idle -> Unit
        is XapkInstallState.Preparing -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    progress = { installState.fraction ?: (installState.current.toFloat() / installState.total.coerceAtLeast(1).toFloat()) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.browser_xapk_preparing, installState.current, installState.total, installState.fileName),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        XapkInstallState.PendingConfirmation -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.browser_xapk_pending_confirm), style = MaterialTheme.typography.bodySmall)
            }
        }
        is XapkInstallState.Succeeded -> {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null)
                        Text(stringResource(R.string.browser_xapk_installed, installState.appName), style = MaterialTheme.typography.bodyMedium)
                    }
                    installState.obbNote?.let { note ->
                        Text(note, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        is XapkInstallState.Failed -> {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null)
                    Text(installState.message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun splitTagText(category: SplitCategory, qualifier: String?): String {
    val base = when (category) {
        SplitCategory.BASE -> stringResource(R.string.browser_xapk_tag_base)
        SplitCategory.ABI -> stringResource(R.string.browser_xapk_tag_abi)
        SplitCategory.DENSITY -> stringResource(R.string.browser_xapk_tag_density)
        SplitCategory.LANGUAGE -> stringResource(R.string.browser_xapk_tag_language)
        SplitCategory.FEATURE -> stringResource(R.string.browser_xapk_tag_feature)
        SplitCategory.OTHER -> stringResource(R.string.browser_xapk_tag_other)
    }
    return if (qualifier.isNullOrBlank() || category == SplitCategory.BASE) base else "$base · $qualifier"
}

@Composable
internal fun PackXapkDialog(
    apkPaths: List<String>,
    obbPaths: List<String>,
    destinationDir: String,
    onPacked: (outputPath: String, message: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    var inspect by remember(apkPaths) { mutableStateOf<ApkInspectResult?>(null) }
    var fileName by remember(apkPaths) { mutableStateOf("") }
    var appName by remember(apkPaths) { mutableStateOf("") }
    var packageName by remember(apkPaths) { mutableStateOf("") }
    var versionName by remember(apkPaths) { mutableStateOf("1.0") }
    var packing by remember { mutableStateOf<Triple<Int, Int, String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(apkPaths) {
        val apkFiles = apkPaths.map(::File).filter { it.isFile }
        val primary = apkFiles.firstOrNull { it.name.equals("base.apk", ignoreCase = true) }
            ?: apkFiles.maxByOrNull { it.length() }
            ?: return@LaunchedEffect
        val parsed = withContext(Dispatchers.IO) { XapkInstaller.readApkMetadata(context, primary) }
        inspect = parsed
        appName = parsed.metadata.appName
        packageName = parsed.metadata.packageName
        versionName = parsed.metadata.versionName
        val safeBase = parsed.metadata.appName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { primary.nameWithoutExtension }
        fileName = "${safeBase}_${parsed.metadata.versionName}.xapk"
    }

    val iconBitmap = remember(inspect?.iconPngBytes) {
        inspect?.iconPngBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    val busy = packing != null

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (iconBitmap != null) {
                    Image(bitmap = iconBitmap, contentDescription = null, modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)))
                } else {
                    FileIcon(FileKind.APK, size = 32.dp)
                }
                Text(stringResource(R.string.browser_pack_xapk_title))
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.browser_pack_xapk_summary, apkPaths.size, obbPaths.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it; error = null },
                    label = { Text(stringResource(R.string.browser_pack_xapk_file_label)) },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = appName,
                    onValueChange = { appName = it },
                    label = { Text(stringResource(R.string.browser_pack_xapk_app_name)) },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text(stringResource(R.string.browser_pack_xapk_package)) },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = versionName,
                    onValueChange = { versionName = it },
                    label = { Text(stringResource(R.string.browser_pack_xapk_version)) },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                packing?.let { (done, total, current) ->
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { done.toFloat() / total.coerceAtLeast(1).toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(stringResource(R.string.browser_pack_xapk_packing, done, total, current), style = MaterialTheme.typography.bodySmall)
                }
                error?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && fileName.isNotBlank() && packageName.isNotBlank(),
                onClick = click@{
                    val trimmed = fileName.trim().let { if (it.endsWith(".xapk", ignoreCase = true)) it else "$it.xapk" }
                    // A name with folders in it would put the file somewhere else.
                    if ('/' in trimmed || '\\' in trimmed || trimmed.startsWith(".")) {
                        error = resources.getString(R.string.browser_pack_xapk_bad_name)
                        return@click
                    }
                    val outFile = File(destinationDir, trimmed)
                    val meta = XapkPackMetadata(
                        appName = appName.trim().ifEmpty { trimmed.removeSuffix(".xapk") },
                        packageName = packageName.trim(),
                        versionName = versionName.trim().ifEmpty { "1.0" },
                        versionCode = inspect?.metadata?.versionCode ?: 1L,
                        minSdk = inspect?.metadata?.minSdk ?: 21,
                        targetSdk = inspect?.metadata?.targetSdk ?: 35,
                    )
                    scope.launch {
                        packing = Triple(0, apkPaths.size + obbPaths.size + 1, "")
                        val res = JobNotices.track(resources.getString(FilesR.string.files_op_compressing, outFile.name), outFile.parent) {
                            XapkCodec.packXapk(
                                apkFiles = apkPaths.map(::File),
                                obbFiles = obbPaths.map(::File),
                                outputFile = outFile,
                                metadata = meta,
                                iconPngBytes = inspect?.iconPngBytes,
                            ) { done, total, name ->
                                packing = Triple(done, total, name)
                            }
                        }
                        packing = null
                        res.fold(
                            onSuccess = { created ->
                                onPacked(created.path, resources.getString(R.string.browser_pack_xapk_created, created.name))
                            },
                            onFailure = { err ->
                                error = err.message ?: resources.getString(R.string.browser_xapk_create_failed)
                            },
                        )
                    }
                },
            ) {
                Text(stringResource(R.string.browser_pack_xapk_confirm))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text(stringResource(R.string.browser_cancel))
            }
        },
    )
}

private fun uniqueDir(parent: File, baseName: String): File {
    var candidate = File(parent, baseName)
    var suffix = 2
    while (candidate.exists()) {
        candidate = File(parent, "$baseName ($suffix)")
        suffix++
    }
    return candidate
}
