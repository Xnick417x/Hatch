package io.github.xnick417x.hatch.files

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

enum class PackageBundleFormat(val label: String) {
    XAPK("XAPK"),
    APKS("APKS"),
    APKM("APKM"),
}

enum class SplitCategory {
    BASE,
    ABI,
    DENSITY,
    LANGUAGE,
    FEATURE,
    OTHER,
}

data class BundleApkEntry(
    val entryPath: String,
    val fileName: String,
    val splitId: String,
    val sizeBytes: Long,
    val category: SplitCategory,
    val qualifier: String?,
    val recommended: Boolean,
)

data class BundleObbEntry(
    val entryPath: String,
    val fileName: String,
    val installPath: String,
    val sizeBytes: Long,
)

data class PackageBundleInfo(
    val filePath: String,
    val format: PackageBundleFormat,
    val appName: String,
    val packageName: String?,
    val versionName: String?,
    val versionCode: Long?,
    val minSdk: Int?,
    val targetSdk: Int?,
    val totalSizeBytes: Long,
    val iconBytes: ByteArray?,
    val apks: List<BundleApkEntry>,
    val obbs: List<BundleObbEntry>,
    val hasIncompatibleAbiOnly: Boolean,
) {
    val recommendedApkPaths: Set<String>
        get() = apks.filter { it.recommended }.mapTo(LinkedHashSet()) { it.entryPath }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PackageBundleInfo) return false
        return filePath == other.filePath &&
            format == other.format &&
            appName == other.appName &&
            packageName == other.packageName &&
            versionName == other.versionName &&
            versionCode == other.versionCode &&
            minSdk == other.minSdk &&
            targetSdk == other.targetSdk &&
            totalSizeBytes == other.totalSizeBytes &&
            (iconBytes?.contentEquals(other.iconBytes) ?: (other.iconBytes == null)) &&
            apks == other.apks &&
            obbs == other.obbs &&
            hasIncompatibleAbiOnly == other.hasIncompatibleAbiOnly
    }

    override fun hashCode(): Int {
        var result = filePath.hashCode()
        result = 31 * result + format.hashCode()
        result = 31 * result + appName.hashCode()
        result = 31 * result + (packageName?.hashCode() ?: 0)
        result = 31 * result + (versionName?.hashCode() ?: 0)
        result = 31 * result + (versionCode?.hashCode() ?: 0)
        result = 31 * result + (minSdk ?: 0)
        result = 31 * result + (targetSdk ?: 0)
        result = 31 * result + totalSizeBytes.hashCode()
        result = 31 * result + (iconBytes?.contentHashCode() ?: 0)
        result = 31 * result + apks.hashCode()
        result = 31 * result + obbs.hashCode()
        result = 31 * result + hasIncompatibleAbiOnly.hashCode()
        return result
    }
}

data class XapkPackMetadata(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int = 21,
    val targetSdk: Int = 35,
)

data class DeviceMatchProfile(
    val abis: List<String>,
    val densityBucket: String,
    val language: String,
)

fun isPackageBundle(name: String): Boolean {
    val ext = extensionOf(name)
    return ext == "xapk" || ext == "apks" || ext == "apkm"
}

fun isApkFile(name: String): Boolean = extensionOf(name) == "apk"

fun isObbFile(name: String): Boolean = extensionOf(name) == "obb"

object XapkCodec {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; prettyPrint = true }
    private val densityOrder = listOf("ldpi", "mdpi", "tvdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")
    private const val MAX_ICON_BYTES = 2 * 1024 * 1024
    private const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024

    fun formatOf(name: String): PackageBundleFormat = when (extensionOf(name)) {
        "apks" -> PackageBundleFormat.APKS
        "apkm" -> PackageBundleFormat.APKM
        else -> PackageBundleFormat.XAPK
    }

    fun densityBucketFor(dpi: Int): String = when {
        dpi <= 120 -> "ldpi"
        dpi <= 160 -> "mdpi"
        dpi <= 213 -> "tvdpi"
        dpi <= 240 -> "hdpi"
        dpi <= 320 -> "xhdpi"
        dpi <= 480 -> "xxhdpi"
        else -> "xxxhdpi"
    }

    fun normalizeAbi(raw: String): String? {
        val clean = raw.lowercase(Locale.ROOT).replace('-', '_')
        return when {
            clean.contains("arm64_v8a") || clean == "arm64" -> "arm64-v8a"
            clean.contains("armeabi_v7a") || clean == "armv7" -> "armeabi-v7a"
            clean == "armeabi" -> "armeabi"
            clean.contains("x86_64") -> "x86_64"
            clean == "x86" || clean.endsWith("_x86") || clean.endsWith(".x86") -> "x86"
            else -> null
        }
    }

    fun inspect(file: File, device: DeviceMatchProfile): Result<PackageBundleInfo> = runCatching {
        if (!file.isFile) throw IOException(Words.get(R.string.files_bundle_gone))
        val format = formatOf(file.name)
        ZipFile(file).use { zip ->
            val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
            val byPath = entries.associateBy { it.name }
            val byLower = entries.associateBy { it.name.lowercase(Locale.ROOT) }

            val manifestObj = readJsonObject(zip, byLower["manifest.json"])
                ?: readJsonObject(zip, byLower["info.json"])
                ?: readJsonObject(zip, byLower["meta.sai_v2.json"])
                ?: readJsonObject(zip, byLower["meta.sai_v1.json"])

            val parsed = parseManifest(manifestObj, file.nameWithoutExtension)

            val iconEntry = byLower["icon.png"] ?: byLower["icon.webp"] ?: byLower["icon.jpg"]
            val iconBytes = iconEntry?.takeIf { it.size in 1..MAX_ICON_BYTES }?.let { entry ->
                zip.getInputStream(entry).use { it.readCapped(MAX_ICON_BYTES) }
            }

            val apkMap = linkedMapOf<String, Pair<String, ZipEntry>>()
            for ((splitFile, splitId) in parsed.splitIdsByPath) {
                val entry = byPath[splitFile] ?: byLower[splitFile.lowercase(Locale.ROOT)] ?: continue
                apkMap[entry.name] = splitId to entry
            }
            for (entry in entries) {
                if (entry.name.lowercase(Locale.ROOT).endsWith(".apk") && entry.name !in apkMap) {
                    val fileName = entry.name.substringAfterLast('/')
                    val fallbackId = fileName.removeSuffix(".apk").removeSuffix(".APK")
                    apkMap[entry.name] = fallbackId to entry
                }
            }
            if (apkMap.isEmpty()) throw IOException(Words.get(R.string.files_bundle_no_apk))

            val obbMap = linkedMapOf<String, BundleObbEntry>()
            for ((obbFile, installPath) in parsed.expansions) {
                val entry = byPath[obbFile] ?: byLower[obbFile.lowercase(Locale.ROOT)] ?: continue
                val name = entry.name.substringAfterLast('/')
                val resolvedInstall = installPath.ifBlank {
                    parsed.packageName?.let { "Android/obb/$it/$name" } ?: entry.name
                }
                obbMap[entry.name] = BundleObbEntry(
                    entryPath = entry.name,
                    fileName = name,
                    installPath = resolvedInstall,
                    sizeBytes = entry.size.coerceAtLeast(0L),
                )
            }
            for (entry in entries) {
                if (entry.name.lowercase(Locale.ROOT).endsWith(".obb") && entry.name !in obbMap) {
                    val name = entry.name.substringAfterLast('/')
                    val defaultPath = if (entry.name.startsWith("Android/obb/", ignoreCase = true)) {
                        entry.name
                    } else {
                        parsed.packageName?.let { "Android/obb/$it/$name" } ?: entry.name
                    }
                    obbMap[entry.name] = BundleObbEntry(
                        entryPath = entry.name,
                        fileName = name,
                        installPath = defaultPath,
                        sizeBytes = entry.size.coerceAtLeast(0L),
                    )
                }
            }

            val totalApks = apkMap.size
            val rawApks = apkMap.map { (entryPath, pair) ->
                val (splitId, entry) = pair
                val fileName = entryPath.substringAfterLast('/')
                val (category, qualifier) = classifySplit(fileName, splitId, parsed.packageName, totalApks)
                BundleApkEntry(
                    entryPath = entryPath,
                    fileName = fileName,
                    splitId = splitId,
                    sizeBytes = entry.size.coerceAtLeast(0L),
                    category = category,
                    qualifier = qualifier,
                    recommended = false,
                )
            }

            val (matchedApks, incompatibleAbiOnly) = matchSplitsForDevice(rawApks, device)
            val orderedApks = matchedApks.sortedWith(
                compareBy<BundleApkEntry> { it.category.ordinal }
                    .thenByDescending { it.recommended }
                    .thenBy { it.fileName.lowercase(Locale.ROOT) },
            )

            PackageBundleInfo(
                filePath = file.path,
                format = format,
                appName = parsed.appName,
                packageName = parsed.packageName,
                versionName = parsed.versionName,
                versionCode = parsed.versionCode,
                minSdk = parsed.minSdk,
                targetSdk = parsed.targetSdk,
                totalSizeBytes = file.length(),
                iconBytes = iconBytes,
                apks = orderedApks,
                obbs = obbMap.values.toList(),
                hasIncompatibleAbiOnly = incompatibleAbiOnly,
            )
        }
    }

    fun classifySplit(
        fileName: String,
        splitId: String,
        packageName: String?,
        totalApks: Int,
    ): Pair<SplitCategory, String?> {
        val baseStem = fileName.substringBeforeLast('.').lowercase(Locale.ROOT)
        val idLower = splitId.lowercase(Locale.ROOT)
        val pkgLower = packageName?.lowercase(Locale.ROOT)

        if (totalApks == 1 || baseStem == "base" || baseStem == "base-master" || idLower == "base" || (pkgLower != null && baseStem == pkgLower)) {
            return SplitCategory.BASE to null
        }

        val abi = normalizeAbi(baseStem) ?: normalizeAbi(idLower)
        if (abi != null) return SplitCategory.ABI to abi

        val dpiMatch = densityOrder.firstOrNull { bucket ->
            baseStem.endsWith(".$bucket") || baseStem.endsWith("_$bucket") || baseStem.endsWith("-$bucket") ||
                idLower.endsWith(".$bucket") || idLower.endsWith("_$bucket") || idLower == bucket
        }
        if (dpiMatch != null) return SplitCategory.DENSITY to dpiMatch

        val langToken = extractLanguageQualifier(baseStem) ?: extractLanguageQualifier(idLower)
        if (langToken != null) return SplitCategory.LANGUAGE to langToken

        if (baseStem.startsWith("split_config.") || baseStem.startsWith("config.")) {
            return SplitCategory.OTHER to baseStem.substringAfterLast('.')
        }
        return SplitCategory.FEATURE to splitId.ifBlank { baseStem }
    }

    fun matchSplitsForDevice(
        apks: List<BundleApkEntry>,
        device: DeviceMatchProfile,
    ): Pair<List<BundleApkEntry>, Boolean> {
        val abiSplits = apks.filter { it.category == SplitCategory.ABI }
        val normalizedDeviceAbis = device.abis.mapNotNull(::normalizeAbi)
        val chosenAbi = normalizedDeviceAbis.firstOrNull { devAbi -> abiSplits.any { it.qualifier == devAbi } }
        val incompatibleAbiOnly = abiSplits.isNotEmpty() && chosenAbi == null

        val densitySplits = apks.filter { it.category == SplitCategory.DENSITY }
        val chosenDensity = pickBestDensity(densitySplits.mapNotNull { it.qualifier }, device.densityBucket)

        val langSplits = apks.filter { it.category == SplitCategory.LANGUAGE }
        val devLang = device.language.lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        val chosenLangs = buildSet {
            if (langSplits.any { it.qualifier == devLang }) {
                add(devLang)
            } else if (langSplits.any { it.qualifier == "en" }) {
                add("en")
            }
        }

        val hasExplicitBase = apks.any { it.category == SplitCategory.BASE }
        val fallbackBasePath = if (!hasExplicitBase) apks.maxByOrNull { it.sizeBytes }?.entryPath else null

        val matched = apks.map { entry ->
            val rec = when (entry.category) {
                SplitCategory.BASE -> true
                SplitCategory.ABI -> entry.qualifier != null && entry.qualifier == chosenAbi
                SplitCategory.DENSITY -> entry.qualifier != null && entry.qualifier == chosenDensity
                SplitCategory.LANGUAGE -> entry.qualifier != null && entry.qualifier in chosenLangs
                SplitCategory.FEATURE -> true
                SplitCategory.OTHER -> entry.entryPath == fallbackBasePath || entry.qualifier == "master"
            }
            entry.copy(recommended = rec)
        }
        return matched to incompatibleAbiOnly
    }

    fun extract(
        bundleFile: File,
        outputDir: File,
        selectedEntries: Set<String>? = null,
        onProgress: (done: Int, total: Int, name: String) -> Unit = { _, _, _ -> },
    ): Result<Int> = runCatching {
        if (!bundleFile.isFile) throw IOException(Words.get(R.string.files_bundle_gone))
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            throw IOException(Words.get(R.string.files_bundle_no_dest))
        }
        val rootCanonical = outputDir.canonicalFile
        ZipFile(bundleFile).use { zip ->
            val targets = zip.entries().asSequence()
                .filterNot { it.isDirectory }
                .filter { selectedEntries == null || it.name in selectedEntries }
                .toList()
            val total = targets.size
            var done = 0
            val buf = ByteArray(256 * 1024)
            for (entry in targets) {
                val safeRelative = entry.name.replace('\\', '/').trimStart('/')
                if (safeRelative.isEmpty() || safeRelative.split('/').any { it == ".." }) continue
                val outFile = File(rootCanonical, safeRelative).canonicalFile
                val rootPath = rootCanonical.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
                if (!outFile.path.startsWith(rootPath)) continue
                outFile.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    BufferedOutputStream(FileOutputStream(outFile)).use { output ->
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                        }
                    }
                }
                done++
                onProgress(done, total, entry.name.substringAfterLast('/'))
            }
            done
        }
    }

    fun packXapk(
        apkFiles: List<File>,
        obbFiles: List<File>,
        outputFile: File,
        metadata: XapkPackMetadata,
        iconPngBytes: ByteArray? = null,
        onProgress: (done: Int, total: Int, name: String) -> Unit = { _, _, _ -> },
    ): Result<File> = runCatching {
        val name = outputFile.name
        if (name.isBlank() || name == "." || name == ".." || '/' in name || '\\' in name || '\u0000' in name) {
            throw IllegalArgumentException(Words.get(R.string.files_bundle_name_slash))
        }
        if (!Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+").matches(metadata.packageName)) {
            throw IllegalArgumentException(Words.get(R.string.files_bundle_package_form))
        }
        // A name already taken gets "(2)" instead of replacing that file.
        val outputFile = if (outputFile.exists()) LocalOperationsRepository.uniqueName(outputFile) else outputFile
        val validApks = apkFiles.filter { it.isFile }
        val validObbs = obbFiles.filter { it.isFile }
        if (validApks.isEmpty()) throw IllegalArgumentException(Words.get(R.string.files_bundle_pick_apk))
        outputFile.parentFile?.mkdirs()

        val totalSteps = validApks.size + validObbs.size + 1
        val totalPayloadBytes = validApks.sumOf { it.length() } + validObbs.sumOf { it.length() }
        val splitEntries = buildSplitManifestList(validApks, metadata.packageName)
        val expansionEntries = validObbs.map { obb ->
            val relPath = "Android/obb/${metadata.packageName}/${obb.name}"
            relPath to obb
        }

        val manifestJson = buildJsonObject {
            put("xapk_version", 2)
            put("package_name", metadata.packageName)
            put("name", metadata.appName)
            put("version_code", metadata.versionCode.toString())
            put("version_name", metadata.versionName)
            put("min_sdk_version", metadata.minSdk.toString())
            put("target_sdk_version", metadata.targetSdk.toString())
            put("total_size", totalPayloadBytes)
            put(
                "split_apks",
                buildJsonArray {
                    splitEntries.forEach { (entryName, splitId, _) ->
                        add(
                            buildJsonObject {
                                put("file", entryName)
                                put("id", splitId)
                            },
                        )
                    }
                },
            )
            if (expansionEntries.isNotEmpty()) {
                put(
                    "expansions",
                    buildJsonArray {
                        expansionEntries.forEach { (relPath, _) ->
                            add(
                                buildJsonObject {
                                    put("file", relPath)
                                    put("install_location", "EXTERNAL_STORAGE")
                                    put("install_path", relPath)
                                },
                            )
                        }
                    },
                )
            }
        }

        val tmp = File(outputFile.parentFile, ".${outputFile.name}.${java.util.UUID.randomUUID()}.tmp")
        var step = 0
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { zos ->
                val manifestBytes = json.encodeToString(JsonObject.serializer(), manifestJson).toByteArray(Charsets.UTF_8)
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifestBytes)
                zos.closeEntry()
                step++
                onProgress(step, totalSteps, "manifest.json")

                if (iconPngBytes != null && iconPngBytes.isNotEmpty()) {
                    writeStoredBytes(zos, "icon.png", iconPngBytes)
                }

                for ((entryName, _, file) in splitEntries) {
                    writeStoredFile(zos, entryName, file)
                    step++
                    onProgress(step, totalSteps, entryName)
                }

                for ((relPath, obb) in expansionEntries) {
                    writeStoredFile(zos, relPath, obb)
                    step++
                    onProgress(step, totalSteps, obb.name)
                }
            }
            // Replaced in one step, so a failure keeps the old file.
            runCatching {
                java.nio.file.Files.move(tmp.toPath(), outputFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }.getOrElse {
                tmp.copyTo(outputFile, overwrite = true)
                tmp.delete()
            }
            outputFile
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    private fun buildSplitManifestList(apks: List<File>, packageName: String): List<Triple<String, String, File>> {
        if (apks.size == 1) {
            val only = apks.first()
            return listOf(Triple("$packageName.apk", "base", only))
        }
        val usedNames = HashSet<String>()
        return apks.mapIndexed { idx, file ->
            val rawName = file.name
            val uniqueName = if (usedNames.add(rawName)) rawName else "${idx}_$rawName"
            val stem = file.nameWithoutExtension
            val lower = stem.lowercase(Locale.ROOT)
            val splitId = when {
                lower == "base" || lower == "base-master" || lower == packageName.lowercase(Locale.ROOT) -> "base"
                lower.startsWith("split_config.") -> "config.${stem.substringAfter("split_config.")}"
                else -> stem
            }
            Triple(uniqueName, splitId, file)
        }
    }

    private fun writeStoredBytes(zos: ZipOutputStream, entryName: String, bytes: ByteArray) {
        val crc = CRC32().apply { update(bytes) }.value
        val entry = ZipEntry(entryName).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            this.crc = crc
        }
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun writeStoredFile(zos: ZipOutputStream, entryName: String, file: File) {
        val crc = CRC32()
        val buf = ByteArray(256 * 1024)
        var size = 0L
        BufferedInputStream(FileInputStream(file)).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                crc.update(buf, 0, n)
                size += n
            }
        }
        val entry = ZipEntry(entryName).apply {
            method = ZipEntry.STORED
            this.size = size
            compressedSize = size
            this.crc = crc.value
        }
        zos.putNextEntry(entry)
        BufferedInputStream(FileInputStream(file)).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                zos.write(buf, 0, n)
            }
        }
        zos.closeEntry()
    }

    private fun readJsonObject(zip: ZipFile, entry: ZipEntry?): JsonObject? {
        if (entry == null || entry.size > MAX_MANIFEST_BYTES) return null
        return runCatching {
            val bytes = zip.getInputStream(entry).use { it.readCapped(MAX_MANIFEST_BYTES) } ?: return null
            val text = String(bytes, Charsets.UTF_8)
            json.parseToJsonElement(text).jsonObject
        }.getOrNull()
    }

    private data class ParsedManifest(
        val appName: String,
        val packageName: String?,
        val versionName: String?,
        val versionCode: Long?,
        val minSdk: Int?,
        val targetSdk: Int?,
        val splitIdsByPath: List<Pair<String, String>>,
        val expansions: List<Pair<String, String>>,
    )

    private fun parseManifest(obj: JsonObject?, fallbackName: String): ParsedManifest {
        if (obj == null) {
            return ParsedManifest(fallbackName, null, null, null, null, null, emptyList(), emptyList())
        }
        val appName = obj.str("name") ?: obj.str("app_name") ?: obj.str("label") ?: fallbackName
        val pkg = obj.str("package_name") ?: obj.str("pname") ?: obj.str("package")
        val versionName = obj.str("version_name") ?: obj.str("release_version")
        val versionCode = obj.longVal("version_code") ?: obj.longVal("versioncode")
        val minSdk = obj.intVal("min_sdk_version") ?: obj.intVal("min_api") ?: obj.intVal("min_sdk")
        val targetSdk = obj.intVal("target_sdk_version") ?: obj.intVal("target_sdk")

        val splits = buildList {
            val arr = obj["split_apks"] as? JsonArray
            arr?.forEach { elem ->
                val item = runCatching { elem.jsonObject }.getOrNull() ?: return@forEach
                val file = item.str("file") ?: return@forEach
                val id = item.str("id").orEmpty()
                add(file to id)
            }
        }
        val expansions = buildList {
            val arr = obj["expansions"] as? JsonArray
            arr?.forEach { elem ->
                val item = runCatching { elem.jsonObject }.getOrNull() ?: return@forEach
                val file = item.str("file") ?: return@forEach
                val installPath = item.str("install_path").orEmpty()
                add(file to installPath)
            }
        }
        return ParsedManifest(appName, pkg, versionName, versionCode, minSdk, targetSdk, splits, expansions)
    }

    private fun extractLanguageQualifier(token: String): String? {
        val suffix = when {
            token.contains("config.") -> token.substringAfterLast("config.")
            token.startsWith("base-") -> token.removePrefix("base-")
            else -> return null
        }
        if (suffix in densityOrder || normalizeAbi(suffix) != null || suffix == "master") return null
        val cleaned = suffix.substringBefore('_').substringBefore('-')
        if (cleaned.length == 2 && cleaned.all { it in 'a'..'z' }) return cleaned
        return null
    }

    private fun pickBestDensity(available: List<String>, target: String): String? {
        if (available.isEmpty()) return null
        if (target in available) return target
        val targetIdx = densityOrder.indexOf(target).takeIf { it >= 0 } ?: 4
        return available.minByOrNull { cand ->
            val idx = densityOrder.indexOf(cand).takeIf { it >= 0 } ?: 4
            kotlin.math.abs(idx - targetIdx)
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.longVal(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
    }

    private fun JsonObject.intVal(key: String): Int? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.intOrNull ?: p.contentOrNull?.toIntOrNull()
    }
}
