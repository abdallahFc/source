import java.io.FileInputStream
import java.util.Properties

plugins {
    `kotlin-dsl`
    `maven-publish`
    signing
}

group = "com.vodafone"
version = "1.0.9"

base {
    archivesName.set("vodafone-fat-aar")
}

buildscript {
    repositories {
        mavenCentral()
    }
}

repositories {
    mavenCentral()
    google()
    maven { url = uri("https://plugins.gradle.org/m2/") }
}

dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))
    implementation(gradleApi())
    implementation("org.javassist:javassist:3.30.2-GA")
    compileOnly("com.android.tools.build:gradle:8.3.0")
    implementation("com.android.tools:common:31.3.0")
    implementation("org.ow2.asm:asm-commons:9.9.1")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

kotlin {
    jvmToolchain(17)
}

gradlePlugin {
    plugins {
        create("vodafoneFatAar") {
            id = "com.vodafone.fat-aar"
            implementationClass = "com.vodafone.fataar.FatAarPlugin"
        }
    }
}

// Configure the auto-generated pluginMaven publication
afterEvaluate {
    publishing.publications.withType<MavenPublication>().configureEach {
        if (name == "pluginMaven") {
            artifactId = "vodafone-fat-aar"
            artifact(tasks.named("sourcesJar"))
            artifact(tasks.named("javadocJar"))

            pom {
                name.set("vodafone-fat-aar")
                description.set("Vodafone Fat AAR - A gradle plugin that merges dependencies into the final aar file, works with AGP 8.x-9.x")
                url.set("https://github.com/VodafoneEgypt/vodafone-fat-aar")
                licenses {
                    license {
                        name.set("The MIT License")
                        url.set("https://opensource.org/licenses/MIT")
                    }
                }
                developers {
                    developer {
                        id.set("vodafone")
                        name.set("Vodafone Egypt")
                        email.set("tech@vodafone.com.eg")
                    }
                }
                scm {
                    connection.set("scm:git:github.com/VodafoneEgypt/vodafone-fat-aar.git")
                    developerConnection.set("scm:git:ssh://github.com/VodafoneEgypt/vodafone-fat-aar.git")
                    url.set("https://github.com/VodafoneEgypt/vodafone-fat-aar/tree/master")
                }
            }
        }
    }
}

// Publishing configuration
val secretPropsFile = project.rootProject.file("local.properties")
if (secretPropsFile.exists()) {
    println("Found secret props file, loading props")
    val p = Properties()
    p.load(FileInputStream(secretPropsFile))
    p.stringPropertyNames().forEach { name ->
        ext[name] = p.getProperty(name)
    }
} else {
    println("No props file, loading env vars")
}

tasks.register<Jar>("sourcesJar") {
    from(sourceSets.main.get().allSource)
    archiveClassifier.set("sources")
}

tasks.register<Jar>("javadocJar") {
    from(tasks.named("javadoc"))
    archiveClassifier.set("javadoc")
}

val publishGroupId: String by project
val publishArtifactId: String by project
val publishVersion: String by project

publishing {
    repositories {
        maven {
            name = "fataar"
            url = uri("https://pkgs.dev.azure.com/VodafoneEgypt/_packaging/fat-aar/maven/v1")
            credentials {
                username = "VodafoneEgypt"
                password = System.getenv("VF_LIBS_TOKEN") ?: ""
            }
        }
    }
}
