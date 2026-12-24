plugins {
    alias(libs.plugins.hatchzip.feature)
}

android {
    namespace = "io.github.xnick417x.hatch.feature.browser"
}

dependencies {
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.coil.gif)
    implementation(libs.zxing.core)
}
