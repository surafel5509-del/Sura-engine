plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core"))
    api(project(":editor"))
    api(libs.kotlin.stdlib)
    api(libs.gdx.core)
    api(libs.gdx.box2d)
    api(libs.gdx.freetype)
    api(libs.ashley)
    api(libs.gdx.controllers.core)
    testImplementation(libs.junit)
}
