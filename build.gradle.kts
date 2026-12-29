import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "app.brewpage"
version = "1.0.1"

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        intellijIdea("2026.2.7")
        pluginVerifier("1.411")
        zipSigner("0.1.45")
        testFramework(TestFrameworkType.Platform)
        testFramework(TestFrameworkType.JUnit5)
    }
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    // IDE test framework loads JUnit 4 classes at start.
    testRuntimeOnly("junit:junit:4.13.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "262"
            untilBuild = provider { null }
        }
    }
    signing {
        certificateChainFile = layout.projectDirectory.file(".secrets/chain.crt")
        privateKeyFile = layout.projectDirectory.file(".secrets/private.pem")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }
    publishing { token = providers.environmentVariable("PUBLISH_TOKEN") }
    pluginVerification {
        ides {
            create(IntelliJPlatformType.IntellijIdea, "2026.2.7")
            create(IntelliJPlatformType.IntellijIdea, "2026.3.2")
        }
    }
}

tasks.test {
    useJUnitPlatform()
    // Own JVM per class: the IDE's thread leak check fails on threads of the other tests.
    forkEvery = 1
}
tasks.verifyPluginSignature { dependsOn(tasks.signPlugin) }
