import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.10.2"
}

group = "dev.eandrade"
version = "1.0.1"

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    intellijPlatform {
        // Compila contra IntelliJ IDEA; el .zip resultante funciona tambien en WebStorm.
        create(IntelliJPlatformType.IntellijIdeaCommunity, "2025.2")
    }
}

kotlin { jvmToolchain(21) }

intellijPlatform {
    buildSearchableOptions = false
    publishing {
        token = providers.gradleProperty("intellijPlatformPublishingToken")
    }
    pluginConfiguration {
        ideaVersion { sinceBuild = "252" }
    }
}
