plugins {
    `kotlin-dsl`
}

layout.buildDirectory = layout.projectDirectory.dir("../../unsynced/app/build/build-logic")

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions.jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
}

dependencies {
    compileOnly(libs.kotlin.gradle.plugin)
    compileOnly(libs.compose.compiler.gradle.plugin)
    compileOnly(libs.android.gradle.api)
    compileOnly(libs.ktlint.gradle.plugin)
    compileOnly(libs.detekt.gradle.plugin)
}

gradlePlugin {
    plugins {
        register("base") {
            id = "fresence.base"
            implementationClass = "BasePlugin"
        }
        register("test") {
            id = "fresence.test"
            implementationClass = "TestPlugin"
        }
        register("kmpLibrary") {
            id = "fresence.kmp-library"
            implementationClass = "KmpLibraryPlugin"
        }
        register("androidLibrary") {
            id = "fresence.android-library"
            implementationClass = "AndroidLibraryPlugin"
        }
        register("compose") {
            id = "fresence.compose"
            implementationClass = "ComposePlugin"
        }
        register("jvmLibrary") {
            id = "fresence.jvm-library"
            implementationClass = "JvmLibraryPlugin"
        }
    }
}
