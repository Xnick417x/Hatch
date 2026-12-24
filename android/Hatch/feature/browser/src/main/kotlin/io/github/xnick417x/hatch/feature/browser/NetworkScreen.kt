package io.github.xnick417x.hatch.feature.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.files.LocalFtpConfig
import io.github.xnick417x.hatch.files.LocalFtpServer
import io.github.xnick417x.hatch.files.LocalFtpStatus
import io.github.xnick417x.hatch.files.NetworkProtocol
import io.github.xnick417x.hatch.files.NetworkServer
import io.github.xnick417x.hatch.files.StorageAccess
import io.github.xnick417x.hatch.files.UntrustedHostKeyException
import io.github.xnick417x.hatch.ui.components.Badge
import io.github.xnick417x.hatch.ui.components.ConfirmDialog
import io.github.xnick417x.hatch.ui.components.EmptyState
import io.github.xnick417x.hatch.ui.components.FolderPickerDialog
import io.github.xnick417x.hatch.ui.components.SectionHeader
import io.github.xnick417x.hatch.ui.components.SpaceBar
import io.github.xnick417x.hatch.ui.components.rememberFormats
import io.github.xnick417x.hatch.ui.components.showFastSnackbar
import kotlinx.coroutines.launch

// Network hub: Wi-Fi FTP server and saved connections.
@Composable
fun NetworkScreen(
    onOpenServer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val data = remember(context) { DataGraph.get(context) }
    val files = remember(context) { FilesGraph.get(context) }
    val servers by data.networkServers.servers.collectAsState(initial = emptyList())
    // Null until the saved setup loads, so Start can't run open.
    val savedFtpConfig by data.networkServers.localFtpConfig.collectAsState(initial = null)
    val ftpConfig = savedFtpConfig ?: LocalFtpConfig()
    val ftpStatus by files.localFtp.status.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var editingServer by remember { mutableStateOf<NetworkServer?>(null) }
    var creatingServer by remember { mutableStateOf(false) }
    var deletingServer by remember { mutableStateOf<NetworkServer?>(null) }
    var editingFtp by remember { mutableStateOf(false) }

    val msgCopiedUrl = stringResource(R.string.browser_network_url_copied)
    val msgSpaceUpdated = stringResource(R.string.browser_network_space_updated)
    val msgSpaceFailed = stringResource(R.string.browser_network_space_failed)

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.browser_network_title)) },
                actions = {
                    IconButton(onClick = { creatingServer = true }) {
                        Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.browser_network_add))
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { creatingServer = true },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.browser_network_add)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "local-ftp") {
                LocalFtpCard(
                    config = ftpConfig,
                    status = ftpStatus,
                    onStart = { savedFtpConfig?.let { files.localFtp.start(it) } },
                    onStop = { files.localFtp.stop() },
                    onConfigure = { editingFtp = true },
                    onCopyUrl = { url ->
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("FTP URL", url))
                        scope.launch { snackbar.showFastSnackbar(msgCopiedUrl) }
                    },
                )
            }
            item(key = "servers-header") {
                SectionHeader(stringResource(R.string.browser_network_servers_header))
            }
            if (servers.isEmpty()) {
                item(key = "servers-empty") {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        EmptyState(
                            icon = Icons.Outlined.Dns,
                            title = stringResource(R.string.browser_network_empty_title),
                            body = stringResource(R.string.browser_network_empty_body),
                            action = {
                                Button(onClick = { creatingServer = true }) {
                                    Text(stringResource(R.string.browser_network_add))
                                }
                            },
                        )
                    }
                }
            } else {
                items(servers, key = { it.id }) { server ->
                    ServerCard(
                        server = server,
                        onOpen = { onOpenServer(server.id) },
                        onEdit = { editingServer = server },
                        onDelete = { deletingServer = server },
                        onRefreshSpace = {
                            scope.launch {
                                files.network.probeSpace(server).fold(
                                    onSuccess = { space ->
                                        if (space != null) {
                                            data.networkServers.updateSpace(server.id, space.usedBytes, space.freeBytes, space.totalBytes)
                                            snackbar.showFastSnackbar(msgSpaceUpdated)
                                        } else {
                                            snackbar.showFastSnackbar(msgSpaceFailed)
                                        }
                                    },
                                    onFailure = { err ->
                                        // A key to confirm: opening the server asks for it.
                                        if (err is UntrustedHostKeyException) onOpenServer(server.id) else snackbar.showFastSnackbar(err.message ?: msgSpaceFailed)
                                    },
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    if (creatingServer || editingServer != null) {
        // A new server's form survives rotation and theme changes.
        val blank = remember(creatingServer) { NetworkServer() }
        val initial = editingServer ?: blank
        ServerEditorDialog(
            initial = initial,
            isNew = creatingServer,
            onTest = { draft -> files.network.testConnection(draft) },
            onSave = { saved ->
                creatingServer = false
                editingServer = null
                // App-wide, so leaving the screen right after Save can't cut the save short.
                NetworkJobs.scope.launch {
                    data.networkServers.save(saved)
                    files.network.probeSpace(saved).getOrNull()?.let { space ->
                        data.networkServers.updateSpace(saved.id, space.usedBytes, space.freeBytes, space.totalBytes)
                    }
                }
            },
            onDismiss = {
                creatingServer = false
                editingServer = null
            },
        )
    }

    deletingServer?.let { target ->
        ConfirmDialog(
            title = stringResource(R.string.browser_network_delete_title, target.displayName),
            text = stringResource(R.string.browser_network_delete_body),
            confirm = stringResource(R.string.browser_delete_confirm),
            onConfirm = {
                deletingServer = null
                NetworkJobs.scope.launch { data.networkServers.remove(target.id) }
            },
            onDismiss = { deletingServer = null },
            dismiss = stringResource(R.string.browser_cancel),
        )
    }

    if (editingFtp) {
        LocalFtpConfigDialog(
            initial = ftpConfig,
            onSave = { updated ->
                editingFtp = false
                NetworkJobs.scope.launch {
                    data.networkServers.saveLocalFtpConfig(updated)
                    if (ftpStatus.running) {
                        files.localFtp.stop()
                        files.localFtp.start(updated)
                    }
                }
            },
            onDismiss = { editingFtp = false },
        )
    }
}

@Composable
private fun LocalFtpCard(
    config: LocalFtpConfig,
    status: LocalFtpStatus,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onConfigure: () -> Unit,
    onCopyUrl: (String) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier.size(40.dp).clip(CircleShape).background(
                        if (status.running) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Wifi,
                        contentDescription = null,
                        tint = if (status.running) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(Modifier.weight(1f)) {
                    // The badge drops below the title when both don't fit on one line.
                    FlowRow(
                        itemVerticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.browser_network_ftp_server_title), style = MaterialTheme.typography.titleMedium)
                        if (status.running && status.waitingForNetwork) {
                            Box(
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(Color(0xFFFFB74D))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    stringResource(R.string.browser_network_ftp_waiting_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF3E2100),
                                )
                            }
                        } else if (status.running) {
                            Badge(stringResource(R.string.browser_network_ftp_running))
                        }
                    }
                    Text(
                        stringResource(R.string.browser_network_ftp_server_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onConfigure) {
                    Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.browser_network_ftp_configure))
                }
            }
            // The port has its own line below, so it isn't typed into the address.
            val liveUrl = status.url?.substringBeforeLast(':')
            var showQr by rememberSaveable(status.running) { mutableStateOf(false) }
            if (status.running && liveUrl != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .clickable { onCopyUrl(liveUrl.substringAfter("://")) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        // The scheme is dimmed; copying takes only the address.
                        val dimmed = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.5f)
                        Text(
                            androidx.compose.ui.text.buildAnnotatedString {
                                val scheme = liveUrl.substringBefore("://", "").let { if (it.isEmpty()) "" else "$it://" }
                                pushStyle(androidx.compose.ui.text.SpanStyle(color = dimmed))
                                append(scheme)
                                pop()
                                append(liveUrl.removePrefix(scheme))
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        val infoParts = buildList {
                            add(
                                if (status.anonymous) stringResource(R.string.browser_network_ftp_anon)
                                else stringResource(R.string.browser_network_ftp_user, status.username),
                            )
                            if (status.readOnly) add(stringResource(R.string.browser_props_read_only))
                            if (status.clients > 0) {
                                add(pluralStringResource(R.plurals.browser_network_ftp_clients, status.clients, status.clients))
                            }
                        }
                        Text(
                            infoParts.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    IconButton(onClick = { showQr = !showQr }) {
                        Icon(
                            Icons.Outlined.QrCode2,
                            contentDescription = stringResource(if (showQr) R.string.browser_network_ftp_qr_hide else R.string.browser_network_ftp_qr_show),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    Icon(
                        Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.browser_copy),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                val scanUrl = status.scanUrl
                AnimatedVisibility(visible = showQr && scanUrl != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QrCode(
                            scanUrl.orEmpty(),
                            description = stringResource(R.string.browser_network_ftp_qr),
                            modifier = Modifier.size(220.dp).clip(MaterialTheme.shapes.medium),
                        )
                        Text(
                            stringResource(if (status.anonymous) R.string.browser_network_ftp_qr_body_open else R.string.browser_network_ftp_qr_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else if (status.running && status.waitingForNetwork) {
                Text(
                    stringResource(R.string.browser_network_ftp_waiting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (!status.error.isNullOrBlank()) {
                Text(
                    when (val e = status.error.orEmpty()) {
                        LocalFtpServer.NO_NETWORK_MESSAGE -> stringResource(R.string.browser_ftp_no_network)
                        LocalFtpServer.NO_PASSWORD_MESSAGE -> stringResource(R.string.browser_ftp_no_password)
                        LocalFtpServer.IDLE_MESSAGE -> stringResource(R.string.browser_ftp_idle)
                        else -> e
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(
                        R.string.browser_network_ftp_port_info,
                        config.port,
                        if (config.readOnly) stringResource(R.string.browser_props_read_only) else stringResource(R.string.browser_props_read_write),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (status.running) {
                    OutlinedButton(onClick = onStop) {
                        Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.browser_network_ftp_stop), modifier = Modifier.padding(start = 6.dp))
                    }
                } else {
                    FilledTonalButton(onClick = onStart) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.browser_network_ftp_start), modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerCard(
    server: NetworkServer,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRefreshSpace: () -> Unit,
) {
    val formats = rememberFormats()
    var menu by remember { mutableStateOf(false) }
    Card(
        onClick = onOpen,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.tertiaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Dns, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
            }
            Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        server.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Badge(server.protocol.name)
                }
                val endpoint = buildString {
                    if (!server.anonymous && server.username.isNotBlank()) {
                        append(server.username)
                        append('@')
                    }
                    append(server.host)
                    append(':')
                    append(server.effectivePort)
                }
                Text(
                    endpoint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (server.passwordUnreadable) {
                    Text(
                        stringResource(R.string.browser_network_password_unreadable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (server.hasSpace) {
                    SpaceBar(server.usedFraction)
                    Text(
                        stringResource(R.string.browser_network_space, formats.size(server.usedBytes), formats.size(server.freeBytes)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.browser_item_options, server.displayName))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_network_edit)) },
                        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                        onClick = {
                            menu = false
                            onEdit()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_network_refresh_space)) },
                        leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                        onClick = {
                            menu = false
                            onRefreshSpace()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_delete)) },
                        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                        onClick = {
                            menu = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ServerEditorDialog(
    initial: NetworkServer,
    isNew: Boolean,
    onTest: suspend (NetworkServer) -> Result<io.github.xnick417x.hatch.files.RemoteSpace?>,
    onSave: (NetworkServer) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val formats = rememberFormats()
    var protocol by remember(initial) { mutableStateOf(initial.protocol) }
    var name by remember(initial) { mutableStateOf(initial.name) }
    var host by remember(initial) { mutableStateOf(initial.host) }
    var portText by remember(initial) { mutableStateOf(initial.effectivePort.toString()) }
    var anonymous by remember(initial) { mutableStateOf(initial.anonymous) }
    var username by remember(initial) { mutableStateOf(initial.username) }
    var password by remember(initial) { mutableStateOf(initial.password) }
    var showPassword by remember { mutableStateOf(false) }
    var privateKeyPath by remember(initial) { mutableStateOf(initial.privateKeyPath) }
    var initialPath by remember(initial) { mutableStateOf(initial.initialPath) }
    var passiveMode by remember(initial) { mutableStateOf(initial.passiveMode) }
    var implicitTls by remember(initial) { mutableStateOf(initial.implicitTls) }
    var hostKey by remember(initial) { mutableStateOf(initial.hostKey) }
    var homeHost by remember(initial) { mutableStateOf(initial.homeHost) }
    var keyToConfirm by remember { mutableStateOf<UntrustedHostKeyException?>(null) }

    var testing by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    fun buildDraft(): NetworkServer = initial.copy(
        name = name.trim(),
        protocol = protocol,
        host = host.trim(),
        port = portText.toIntOrNull()?.coerceIn(1, 65535) ?: protocol.defaultPort,
        username = if (protocol != NetworkProtocol.SFTP && anonymous) "" else username.trim(),
        password = if (protocol != NetworkProtocol.SFTP && anonymous) "" else password,
        anonymous = protocol != NetworkProtocol.SFTP && anonymous,
        privateKeyPath = if (protocol == NetworkProtocol.SFTP) privateKeyPath.trim() else "",
        initialPath = initialPath.trim(),
        passiveMode = passiveMode,
        implicitTls = protocol == NetworkProtocol.FTPS && implicitTls,
        // SFTP's key or FTPS's certificate, each trusted on first connect.
        hostKey = if (protocol == NetworkProtocol.SFTP || protocol == NetworkProtocol.FTPS) hostKey else "",
        homeHost = homeHost.trim(),
    )

    val canSubmit = host.trim().isNotEmpty() && !testing

    val okMsg = stringResource(R.string.browser_network_test_ok)
    val resources = LocalResources.current
    val runTest: () -> Unit = {
        testing = true
        testMessage = null
        val draft = buildDraft()
        scope.launch {
            onTest(draft).fold(
                onSuccess = { space ->
                    val msg = if (space != null && space.totalBytes > 0L) {
                        "$okMsg (${resources.getString(R.string.browser_props_free, formats.size(space.freeBytes), formats.size(space.totalBytes))})"
                    } else {
                        okMsg
                    }
                    testMessage = true to msg
                },
                onFailure = { err ->
                    testMessage = false to if (err is UntrustedHostKeyException) {
                        keyToConfirm = err
                        resources.getString(if (err.changed) R.string.browser_network_hostkey_changed_title else R.string.browser_network_hostkey_new_title)
                    } else {
                        err.message ?: resources.getString(R.string.browser_connection_failed)
                    }
                },
            )
            testing = false
        }
    }

    keyToConfirm?.let { untrusted ->
        HostKeyTrustDialog(
            host = host.trim(),
            untrusted = untrusted,
            onTrust = {
                hostKey = untrusted.fingerprint
                keyToConfirm = null
                runTest()
            },
            onDismiss = { keyToConfirm = null },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.browser_network_add else R.string.browser_network_edit)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NetworkProtocol.entries.forEach { p ->
                        FilterChip(
                            selected = protocol == p,
                            onClick = {
                                val oldDefault = protocol.defaultPort.toString()
                                // An SFTP key and FTPS certificate differ; switching asks again.
                                if (p != protocol) hostKey = ""
                                protocol = p
                                if (portText.isBlank() || portText == oldDefault) {
                                    portText = p.defaultPort.toString()
                                }
                                if (p == NetworkProtocol.SFTP) anonymous = false
                            },
                            label = { Text(p.name) },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.browser_network_field_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = {
                            host = it
                            hostKey = ""
                        },
                        label = { Text(stringResource(R.string.browser_network_field_host)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { value ->
                            portText = value.filter { it.isDigit() }.take(5)
                            hostKey = ""
                        },
                        label = { Text(stringResource(R.string.browser_network_field_port)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.45f),
                    )
                }
                OutlinedTextField(
                    value = homeHost,
                    onValueChange = { homeHost = it },
                    label = { Text(stringResource(R.string.browser_network_field_home_host)) },
                    supportingText = { Text(stringResource(R.string.browser_network_field_home_host_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (protocol != NetworkProtocol.SFTP) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(stringResource(R.string.browser_network_field_anonymous), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = anonymous, onCheckedChange = { anonymous = it })
                    }
                }
                if (protocol == NetworkProtocol.SFTP || !anonymous) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.browser_network_field_user)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.browser_network_field_pass)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        // A saved password this phone can't read: say so, or saving looks like it kept it.
                        isError = initial.passwordUnreadable && password.isEmpty(),
                        supportingText = if (initial.passwordUnreadable && password.isEmpty()) {
                            { Text(stringResource(R.string.browser_network_password_unreadable)) }
                        } else {
                            null
                        },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (protocol == NetworkProtocol.SFTP) {
                    OutlinedTextField(
                        value = privateKeyPath,
                        onValueChange = { privateKeyPath = it },
                        label = { Text(stringResource(R.string.browser_network_field_key)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(stringResource(R.string.browser_network_field_passive), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = passiveMode, onCheckedChange = { passiveMode = it })
                    }
                    if (protocol == NetworkProtocol.FTPS) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(stringResource(R.string.browser_network_field_implicit_tls), style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = implicitTls, onCheckedChange = { implicitTls = it })
                        }
                    }
                }
                OutlinedTextField(
                    value = initialPath,
                    onValueChange = { initialPath = it },
                    label = { Text(stringResource(R.string.browser_network_field_path)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = runTest,
                        enabled = canSubmit,
                    ) {
                        if (testing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text(stringResource(R.string.browser_network_test))
                        }
                    }
                    testMessage?.let { (ok, msg) ->
                        Text(
                            msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(buildDraft()) },
                enabled = canSubmit,
            ) {
                Text(stringResource(R.string.browser_network_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) }
        },
    )
}

// Minutes without a connection before the server stops; 0 is Never.
private val IDLE_CHOICES = listOf(2, 10, 60, 24 * 60, 0)

// Android words the time itself, such as 2 min or 1 hr.
@Composable
private fun idleLabel(minutes: Int): String {
    if (minutes <= 0) return stringResource(R.string.browser_network_ftp_idle_never)
    val time = if (minutes % 60 == 0) Measure(minutes / 60, MeasureUnit.HOUR) else Measure(minutes, MeasureUnit.MINUTE)
    return MeasureFormat.getInstance(LocalConfiguration.current.locales[0], MeasureFormat.FormatWidth.SHORT).format(time)
}

@Composable
private fun LocalFtpConfigDialog(
    initial: LocalFtpConfig,
    onSave: (LocalFtpConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    var portText by remember(initial) { mutableStateOf(initial.port.toString()) }
    var anonymous by remember(initial) { mutableStateOf(initial.anonymous) }
    var username by remember(initial) { mutableStateOf(initial.username.ifBlank { "Hatch" }) }
    // Shown only with dual Wi-Fi, to pick the computer's network; read off the main thread.
    val addresses by androidx.compose.runtime.produceState(emptyList<String>()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { LocalFtpServer.findLanIpAddresses() }.getOrDefault(emptyList()) }
    }
    var preferredAddress by remember(initial) { mutableStateOf(initial.preferredAddress) }
    var password by remember(initial) { mutableStateOf(initial.password) }
    var showFtpPassword by remember { mutableStateOf(false) }
    var readOnly by remember(initial) { mutableStateOf(initial.readOnly) }
    var idleMinutes by remember(initial) { mutableStateOf(initial.idleMinutes) }
    var idleMenu by remember { mutableStateOf(false) }
    var rootPath by remember(initial) { mutableStateOf(initial.rootPath.ifBlank { StorageAccess.internalRoot }) }
    var pickingRoot by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_network_ftp_configure)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { value -> portText = value.filter { it.isDigit() }.take(5) },
                    label = { Text(stringResource(R.string.browser_network_field_port)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.browser_network_field_anonymous), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = anonymous, onCheckedChange = { anonymous = it })
                }
                if (!anonymous) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.browser_network_field_user)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.browser_network_field_pass)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        visualTransformation = if (showFtpPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showFtpPassword = !showFtpPassword }) {
                                Icon(
                                    if (showFtpPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                )
                            }
                        },
                        // A protected server needs a password; empty lets anyone in.
                        isError = password.isBlank(),
                        supportingText = if (password.isBlank()) {
                            { Text(stringResource(R.string.browser_network_ftp_password_required)) }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.browser_network_ftp_readonly), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = readOnly, onCheckedChange = { readOnly = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.browser_network_ftp_idle_label),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Box {
                        TextButton(onClick = { idleMenu = true }) {
                            Text(idleLabel(idleMinutes))
                            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = idleMenu, onDismissRequest = { idleMenu = false }) {
                            IDLE_CHOICES.forEach { minutes ->
                                DropdownMenuItem(
                                    text = { Text(idleLabel(minutes)) },
                                    onClick = {
                                        idleMinutes = minutes
                                        idleMenu = false
                                    },
                                )
                            }
                        }
                    }
                }
                if (addresses.size > 1 || (preferredAddress.isNotEmpty() && preferredAddress !in addresses)) {
                    Text(stringResource(R.string.browser_network_ftp_address), style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = preferredAddress.isEmpty(),
                            onClick = { preferredAddress = "" },
                            label = { Text(stringResource(R.string.browser_network_ftp_address_auto)) },
                        )
                        (addresses + listOfNotNull(preferredAddress.takeIf { it.isNotEmpty() && it !in addresses })).forEach { ip ->
                            FilterChip(
                                selected = preferredAddress == ip,
                                onClick = { preferredAddress = ip },
                                label = { Text(ip) },
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = { pickingRoot = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(R.string.browser_network_ftp_root, rootPath),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = anonymous || password.isNotBlank(),
                onClick = {
                    val port = portText.toIntOrNull()?.coerceIn(1024, 65535) ?: 2121
                    onSave(
                        LocalFtpConfig(
                            port = port,
                            anonymous = anonymous,
                            username = username.trim().ifEmpty { "Hatch" },
                            preferredAddress = preferredAddress,
                            password = password,
                            rootPath = rootPath,
                            readOnly = readOnly,
                            idleMinutes = idleMinutes,
                        ),
                    )
                },
            ) {
                Text(stringResource(R.string.browser_network_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) }
        },
    )

    if (pickingRoot) {
        FolderPickerDialog(
            title = stringResource(R.string.browser_network_ftp_pick_root),
            startPath = rootPath,
            confirmLabel = stringResource(R.string.browser_network_save),
            onPick = { chosen ->
                rootPath = chosen
                pickingRoot = false
            },
            onDismiss = { pickingRoot = false },
        )
    }
}

// Shows the SFTP key fingerprint to compare before trusting.
@Composable
internal fun HostKeyTrustDialog(
    host: String,
    untrusted: UntrustedHostKeyException,
    onTrust: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (untrusted.changed) R.string.browser_network_hostkey_changed_title else R.string.browser_network_hostkey_new_title,
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        if (untrusted.changed) R.string.browser_network_hostkey_changed_body else R.string.browser_network_hostkey_new_body,
                        untrusted.address.ifBlank { host },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (untrusted.changed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                if (untrusted.keyType.isNotBlank()) {
                    Text(
                        stringResource(R.string.browser_network_hostkey_type, untrusted.keyType),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                untrusted.certificate?.let { cert ->
                    val until = remember(cert.validUntil) {
                        java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(cert.validUntil))
                    }
                    Text(stringResource(R.string.browser_network_cert_subject, cert.subject), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.browser_network_cert_issuer, cert.issuer), style = MaterialTheme.typography.bodySmall)
                    Text(
                        stringResource(R.string.browser_network_cert_until, until),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (cert.validUntil < System.currentTimeMillis()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    untrusted.fingerprint,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
                // A changed key shows the one trusted before, to compare.
                if (untrusted.changed && untrusted.previous.isNotBlank()) {
                    Text(stringResource(R.string.browser_network_hostkey_previous), style = MaterialTheme.typography.bodySmall)
                    Text(
                        untrusted.previous,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onTrust) {
                Text(
                    stringResource(
                        if (untrusted.changed) R.string.browser_network_hostkey_trust_new else R.string.browser_network_hostkey_trust,
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_network_hostkey_cancel)) }
        },
    )
}
