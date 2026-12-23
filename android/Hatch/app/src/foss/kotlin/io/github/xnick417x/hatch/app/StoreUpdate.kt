package io.github.xnick417x.hatch.app

import android.content.Context

// This build doesn't come from Google Play, so it never asks there.
internal object StoreUpdate {
    @Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
    suspend fun available(context: Context): Boolean = false
}
