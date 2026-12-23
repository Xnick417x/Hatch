package io.github.xnick417x.hatch.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import kotlinx.coroutines.delay

private const val SHOWN_MS = 7_000L
private const val STORE_PAGE = "https://play.google.com/store/apps/details?id=io.github.xnick417x.hatch"

// Lives as long as the app does, so reopening Hatch from memory asks nothing.
private var asked = false

// True for a few seconds, once per cold start, when Google Play has a newer Hatch.
@Composable
internal fun rememberUpdateShown(ask: Boolean): MutableState<Boolean> {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Saved, so returning after Android cleared the app isn't a new start.
    var started by rememberSaveable { mutableStateOf(false) }
    val shown = remember { mutableStateOf(false) }
    LaunchedEffect(ask) {
        if (!ask || started || asked) return@LaunchedEffect
        started = true
        asked = true
        val update = previewed(context) || StoreUpdate.available(context)
        // An answer that comes after leaving Hatch is dropped.
        shown.value = update && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }
    LaunchedEffect(shown.value) {
        if (!shown.value) return@LaunchedEffect
        delay(SHOWN_MS)
        shown.value = false
    }
    return shown
}

// The strip on Home; a tap opens the store page.
@Composable
internal fun UpdateBanner(shown: MutableState<Boolean>) {
    val context = LocalContext.current
    Surface(
        onClick = {
            shown.value = false
            openStorePage(context)
        },
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(modifier = Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_update_banner), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { shown.value = false }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.pdf_close), modifier = Modifier.size(20.dp))
            }
        }
    }
}

// Debug builds aren't on Play, so this file in the app's folder shows the banner.
private fun previewed(context: Context) = BuildConfig.DEBUG && File(context.filesDir, "show-update-banner").exists()

private fun openStorePage(context: Context) {
    val page = Intent(Intent.ACTION_VIEW, Uri.parse(STORE_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(Intent(page).setPackage("com.android.vending"))
    } catch (_: ActivityNotFoundException) {
        runCatching { context.startActivity(page) }
    }
}
