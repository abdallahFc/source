plugins {
    `kotlin-dsl` apply false
}

allprojects {
    repositories {
        mavenCentral()
        google()
    }

    plugins.withType<JavaPlugin> {
        extensions.configure<JavaPluginExtension> {
            toolchain {
                languageVersion.set(JavaLanguageVersion.of(17))
            }
        }
    }
}
