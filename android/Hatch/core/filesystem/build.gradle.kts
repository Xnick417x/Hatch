plugins {
    alias(libs.plugins.hatchzip.library)
}

android {
    namespace = "io.github.xnick417x.hatch.files"
    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    api(project(":core:engine"))
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.documentfile)
    implementation(libs.commons.net)
    implementation(libs.jsch)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // JSch finds it by name: Ed25519 keys and X25519 key exchange on Android.
    runtimeOnly(libs.bouncycastle)
}
