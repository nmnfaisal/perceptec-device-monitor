import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":shared"))

    implementation(libs.compose.ui)
    implementation(libs.kotlinx.coroutinesSwing)

    implementation(libs.compose.uiToolingPreview)
}

compose.desktop {
    application {
        mainClass = "com.noman.device_monitor.MainKt"

        jvmArgs += listOf("LOG_WIRE", "LOG_DEVICE", "LOG_COLOR").mapNotNull { key ->
            System.getenv(key)?.let { "-D$key=$it" }
                ?: (project.findProperty(key) as? String)?.let { "-D$key=$it" }
        }

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "com.noman.device_monitor"
            packageVersion = "1.0.0"
        }
    }
}
