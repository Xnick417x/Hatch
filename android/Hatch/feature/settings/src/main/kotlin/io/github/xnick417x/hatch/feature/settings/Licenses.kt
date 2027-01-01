package io.github.xnick417x.hatch.feature.settings

import android.content.Context
import androidx.annotation.RawRes
import androidx.annotation.StringRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The license texts bundled in res/raw.
enum class LicenseText(@RawRes val raw: Int, @StringRes val heading: Int) {
    MIT(R.raw.settings_license_mit, R.string.settings_license_heading_mit),
    APACHE(R.raw.settings_license_apache, R.string.settings_license_heading_apache),
    ZLIB(R.raw.settings_license_zlib, R.string.settings_license_heading_zlib),
    BSD3(R.raw.settings_license_bsd3, R.string.settings_license_heading_bsd3),
    UNRAR(R.raw.settings_license_unrar, R.string.settings_license_heading_unrar),
}

data class LicenseEntry(
    val id: String,
    @StringRes val name: Int,
    @StringRes val license: Int,
    val url: String,
    val texts: List<LicenseText>,
    // Whose name the MIT line credits; null keeps it as written.
    val holder: String? = null,
    // Shown only when the engine was built with RAR support.
    val rarOnly: Boolean = false,
)

object Licenses {
    private val dual = listOf(LicenseText.MIT, LicenseText.APACHE)
    private val apache = listOf(LicenseText.APACHE)

    private fun crate(id: String, name: Int, url: String) =
        LicenseEntry(id, name, R.string.settings_spdx_mit_apache, url, dual, holder = id)

    private fun apache(id: String, name: Int, url: String) =
        LicenseEntry(id, name, R.string.settings_spdx_apache, url, apache)

    val ALL: List<LicenseEntry> = listOf(
        LicenseEntry(
            "hatchzip-android", R.string.settings_lib_hatchzip_android, R.string.settings_spdx_mit_apache,
            "https://github.com/Xnick417x/Hatch", dual, holder = "HatchZip Android",
        ),
        LicenseEntry(
            "hatchzip", R.string.settings_lib_hatchzip, R.string.settings_spdx_mit_apache,
            "https://github.com/xevrion/hatchzip", dual,
        ),
        crate("zip", R.string.settings_lib_zip, "https://github.com/zip-rs/zip2"),
        crate("sevenz-rust2", R.string.settings_lib_sevenz, "https://github.com/hasenbanck/sevenz-rust2"),
        crate("tar", R.string.settings_lib_tar, "https://github.com/alexcrichton/tar-rs"),
        crate("bzip2", R.string.settings_lib_bzip2, "https://github.com/trifectatechfoundation/bzip2-rs"),
        crate("flate2", R.string.settings_lib_flate2, "https://github.com/rust-lang/flate2-rs"),
        crate("lz4_flex", R.string.settings_lib_lz4, "https://github.com/PSeitz/lz4_flex"),
        crate("zstd", R.string.settings_lib_zstd, "https://github.com/gyscos/zstd-rs"),
        crate("lzma-rust2", R.string.settings_lib_lzma, "https://github.com/hasenbanck/lzma-rust2"),
        crate("lzfse_rust", R.string.settings_lib_lzfse, "https://github.com/shampoofactory/lzfse_rust"),
        LicenseEntry(
            "hfsplus", R.string.settings_lib_hfsplus, R.string.settings_spdx_mit,
            "https://github.com/Dil4rd/dpp", listOf(LicenseText.MIT), holder = "hfsplus",
        ),
        LicenseEntry(
            "apfs", R.string.settings_lib_apfs, R.string.settings_spdx_mit,
            "https://github.com/Dil4rd/dpp", listOf(LicenseText.MIT), holder = "apfs",
        ),
        LicenseEntry(
            "cmpfs", R.string.settings_lib_cmpfs, R.string.settings_spdx_mit,
            "https://github.com/Dil4rd/dpp", listOf(LicenseText.MIT), holder = "cmpfs",
        ),
        crate("unicode-normalization", R.string.settings_lib_unicode_norm, "https://github.com/unicode-rs/unicode-normalization"),
        LicenseEntry(
            "libz-rs-sys", R.string.settings_lib_libz, R.string.settings_spdx_zlib,
            "https://github.com/trifectatechfoundation/zlib-rs", listOf(LicenseText.ZLIB),
        ),
        crate("crc32fast", R.string.settings_lib_crc32fast, "https://github.com/srijs/rust-crc32fast"),
        crate("rayon", R.string.settings_lib_rayon, "https://github.com/rayon-rs/rayon"),
        crate("serde", R.string.settings_lib_serde, "https://github.com/serde-rs/serde"),
        crate("serde_json", R.string.settings_lib_serde_json, "https://github.com/serde-rs/json"),
        crate("anyhow", R.string.settings_lib_anyhow, "https://github.com/dtolnay/anyhow"),
        crate("fs4", R.string.settings_lib_fs4, "https://github.com/al8n/fs4-rs"),
        crate("libc", R.string.settings_lib_libc, "https://github.com/rust-lang/libc"),
        crate("jni", R.string.settings_lib_jni, "https://github.com/jni-rs/jni-rs"),
        LicenseEntry(
            "unrar", R.string.settings_lib_unrar, R.string.settings_spdx_unrar,
            "https://www.rarlab.com/rar_add.htm", listOf(LicenseText.UNRAR), rarOnly = true,
        ),
        LicenseEntry(
            "openrar", R.string.settings_lib_openrar, R.string.settings_spdx_mit,
            "https://github.com/geometric-dev/openrar", listOf(LicenseText.MIT), holder = "OpenRAR",
        ),
        apache("androidx", R.string.settings_lib_androidx, "https://developer.android.com/jetpack/androidx"),
        apache("compose", R.string.settings_lib_compose, "https://developer.android.com/compose"),
        apache("material", R.string.settings_lib_material, "https://github.com/material-components/material-components-android"),
        apache("kotlin", R.string.settings_lib_kotlin, "https://github.com/JetBrains/kotlin"),
        apache("kotlinx-coroutines", R.string.settings_lib_coroutines, "https://github.com/Kotlin/kotlinx.coroutines"),
        apache("kotlinx-serialization", R.string.settings_lib_serialization, "https://github.com/Kotlin/kotlinx.serialization"),
        apache("coil", R.string.settings_lib_coil, "https://github.com/coil-kt/coil"),
        apache("commons-net", R.string.settings_lib_commons_net, "https://commons.apache.org/proper/commons-net/"),
        apache("zxing", R.string.settings_lib_zxing, "https://github.com/zxing/zxing"),
        LicenseEntry(
            "jsch", R.string.settings_lib_jsch, R.string.settings_spdx_bsd3,
            "https://github.com/mwiede/jsch", listOf(LicenseText.BSD3),
        ),
        LicenseEntry(
            "bouncycastle", R.string.settings_lib_bouncycastle, R.string.settings_spdx_mit,
            "https://www.bouncycastle.org", listOf(LicenseText.MIT), holder = "Legion of the Bouncy Castle",
        ),
        LicenseEntry(
            "shizuku", R.string.settings_lib_shizuku, R.string.settings_spdx_mit,
            "https://github.com/RikkaApps/Shizuku-API", listOf(LicenseText.MIT), holder = "RikkaW",
        ),
        apache("material-symbols", R.string.settings_lib_symbols, "https://github.com/google/material-design-icons"),
    )

    fun visible(rarIncluded: Boolean): List<LicenseEntry> = ALL.filter { rarIncluded || !it.rarOnly }

    // The text to show for one license of an entry.
    fun body(entry: LicenseEntry, text: LicenseText, raw: String): String {
        val holder = entry.holder
        if (text != LicenseText.MIT || holder == null) return raw
        return raw.lineSequence()
            .joinToString("\n") { line ->
                if (line.trimStart().startsWith("Copyright", ignoreCase = true)) "Copyright (c) the $holder authors" else line
            }
    }
}

// Reads bundled license texts; an interface so tests need no resources.
fun interface LicenseTexts {
    suspend fun read(text: LicenseText): String
}

class RawLicenseTexts(context: Context) : LicenseTexts {
    private val resources = context.applicationContext.resources

    override suspend fun read(text: LicenseText): String = withContext(Dispatchers.IO) {
        resources.openRawResource(text.raw).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}
