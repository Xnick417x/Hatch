import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations

// Builds the engine per ABI with cargo-ndk, always optimised.
@CacheableTask
abstract class CargoNdkTask @Inject constructor(
    private val exec: ExecOperations,
) : DefaultTask() {
    // The Rust workspace, where `Cargo.toml` is.
    @get:Internal
    abstract val workspace: DirectoryProperty

    // Everything the build reads, so an unchanged engine is not rebuilt.
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val abis: ListProperty<String>

    @get:Input
    abstract val minSdk: Property<Int>

    @get:Input
    abstract val rar: Property<Boolean>

    @get:Internal
    abstract val ndkDirectory: DirectoryProperty

    // A new NDK builds different code, so it rebuilds the engine.
    @get:Input
    abstract val ndkVersion: Property<String>

    // In the cache key, so an engine without symbols isn't reused.
    @get:Input
    val keepsSymbols: Boolean = true

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        val args = mutableListOf("ndk")
        abis.get().forEach { args += listOf("-t", it) }
        args += listOf("-P", minSdk.get().toString(), "-o", out.absolutePath)
        args += listOf("build", "--release", "-p", "hatch-android")
        // openrar makes RAR archives in both flavours; UnRAR only in full.
        args += listOf("--features", if (rar.get()) "openrar,rar" else "openrar")
        logger.lifecycle("cargo ${args.joinToString(" ")}")
        exec.exec {
            workingDir = workspace.get().asFile
            executable = "cargo"
            args(args)
            environment("ANDROID_NDK_HOME", ndkDirectory.get().asFile.absolutePath)
            environment("ANDROID_NDK_ROOT", ndkDirectory.get().asFile.absolutePath)
            // Android keeps symbols for Play's crash reports, then strips.
            environment("CARGO_PROFILE_RELEASE_STRIP", (!keepsSymbols).toString())
        }
        // Only the engine ships; other .so files in target are skipped.
        val wanted = setOf("libhatch_android.so")
        out.walkTopDown().filter { it.isFile && it.name !in wanted }.forEach { it.delete() }
        abis.get().forEach { abi ->
            check(java.io.File(out, "$abi/libhatch_android.so").isFile) { "cargo-ndk built no engine for $abi" }
        }
    }
}
