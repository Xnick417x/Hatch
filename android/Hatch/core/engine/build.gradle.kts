plugins {
    alias(libs.plugins.hatchzip.library)
}

android {
    namespace = "io.github.xnick417x.hatch.engine"
    ndkVersion = libs.versions.ndk.get()
    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    implementation(libs.androidx.lifecycle.process)
}

// The Rust engine, built by cargo-ndk from the workspace one folder up.
val buildRust = providers.gradleProperty("hatchzip.buildRust").map { it.toBoolean() }.getOrElse(true)
val windowsHost = System.getProperty("os.name").startsWith("Windows")
val withRar = when (providers.gradleProperty("hatchzip.rar").getOrElse("auto")) {
    "true" -> true
    "false" -> false
    else -> !windowsHost
}
if (buildRust && !withRar && windowsHost) {
    logger.lifecycle(
        "hatchzip: building the engine without RAR support. UnRAR's build script only " +
            "cross compiles from Linux and macOS.",
    )
}
val abiList = providers.gradleProperty("hatchzip.abis")
    .map { it.split(',').map(String::trim).filter(String::isNotEmpty) }
    .getOrElse(listOf("arm64-v8a", "armeabi-v7a", "x86_64"))
val workspaceDir = rootProject.layout.projectDirectory.dir("../..")

val cargoNdk = tasks.register<CargoNdkTask>("cargoNdk") {
    group = "build"
    description = "Builds the HatchZip engine for Android with cargo-ndk."
    workspace.set(workspaceDir)
    sources.from(
        fileTree(workspaceDir.dir("crates")) {
            include("core/src/**", "core/Cargo.toml", "core/build.rs", "driver/**", "hatch-android/src/**", "hatch-android/Cargo.toml", "hatch-android/build.rs", "hatch-android/openrar/**")
        },
        workspaceDir.dir("vendor"),
        workspaceDir.dir("third_party/openrar"),
        workspaceDir.file("Cargo.toml"),
        workspaceDir.file("Cargo.lock"),
        workspaceDir.file("rust-toolchain.toml"),
        workspaceDir.file(".cargo/config.toml"),
    )
    ndkVersion.set(libs.versions.ndk)
    abis.set(abiList)
    minSdk.set(libs.versions.minSdk.get().toInt())
    rar.set(withRar)
    ndkDirectory.set(androidComponents.sdkComponents.ndkDirectory)
    outputDir.set(layout.buildDirectory.dir("rust/jniLibs"))
}

androidComponents {
    onVariants { variant ->
        if (buildRust) {
            variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoNdk, CargoNdkTask::outputDir)
        }
    }
}
