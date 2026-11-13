plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
    explicitApi()
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    // Test-only oracle: our own crypto is cross-checked against BouncyCastle.
    testImplementation(libs.bouncycastle)
}

tasks.test {
    useJUnitPlatform()
}
