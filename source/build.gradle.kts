import java.io.FileInputStream
import java.util.Properties

plugins {
    `kotlin-dsl`
    `maven-publish`
    signing
}

group = "com.github.aasitnikov"
version = "2.0.0"

base {
    archivesName.set("fat-aar-android")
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
    compileOnly("com.android.tools.build:gradle:9.0.0")
    implementation("com.android.tools:common:32.0.0")
    implementation("org.ow2.asm:asm-commons:9.9.1")
}

gradlePlugin {
    plugins {
        create("fatAar") {
            id = "com.kezong.fat-aar"
            implementationClass = "com.kezong.fataar.FatAarPlugin"
        }
    }
}

// Override the auto-generated pluginMaven publication's artifactId
afterEvaluate {
    publishing.publications.withType<MavenPublication>().configureEach {
        if (name == "pluginMaven") {
            artifactId = "fat-aar-android"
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
    publications {
        create<MavenPublication>("release") {
            groupId = publishGroupId
            artifactId = publishArtifactId
            version = publishVersion

            from(components["java"])
            artifact(tasks.named("sourcesJar"))
            artifact(tasks.named("javadocJar"))

            pom {
                name.set(publishArtifactId)
                description.set("A gradle plugin that merge dependencies into the final aar file works with AGP 8.0+")
                url.set("https://github.com/kezong/fat-aar-android")
                licenses {
                    license {
                        name.set("The MIT License")
                        url.set("https://opensource.org/licenses/MIT")
                    }
                }
                developers {
                    developer {
                        id.set("kezong")
                        name.set("kezong")
                        email.set("kezong1811@gmail.com")
                    }
                }
                scm {
                    connection.set("scm:git:github.com/kezong/fat-aar-android.git")
                    developerConnection.set("scm:git:ssh://github.com/kezong/fat-aar-android.git")
                    url.set("https://github.com/kezong/fat-aar-android/tree/master")
                }
            }
        }
    }
}

