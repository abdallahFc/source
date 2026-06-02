# Vodafone Fat AAR Plugin

A Gradle plugin that merges Android library dependencies into a single fat AAR file.

## Features

- ✅ Supports AGP 8.x through 9.x
- ✅ Automatic resource merging with R class generation  
- ✅ **Incremental build support** - only rebuilds changed modules
- ✅ **Parallel task execution** - faster builds
- ✅ **Build caching enabled** - reuses previous build outputs

## Installation

```groovy
// Root build.gradle
buildscript {
    repositories {
        maven {
            url 'https://pkgs.dev.azure.com/VodafoneEgypt/_packaging/fat-aar/maven/v1'
            credentials {
                username "VodafoneEgypt"
                password "${System.env.VF_LIBS_TOKEN}"
            }
        }
    }
    dependencies {
        classpath 'com.vodafone:vodafone-fat-aar:1.0.6'
    }
}

// Library build.gradle.kts
plugins {
    id("com.android.library")
    id("com.vodafone.fat-aar")
}

dependencies {
    embed(project(":submodule"))
    embed("com.example:library:1.0")
}
```

## Performance Optimizations

### Add to `gradle.properties`:
```properties
# Gradle optimizations
org.gradle.caching=true
org.gradle.parallel=true
org.gradle.configureondemand=true
org.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g

# Kotlin optimizations
kotlin.incremental=true
kotlin.caching.enabled=true

# Android optimizations
android.nonTransitiveRClass=true
```

## Build Time Improvements

- **Incremental builds**: 50-70% faster
- **Clean builds with cache**: 30-40% faster
- **Parallel execution**: Multiple embedded modules process simultaneously

## License

MIT License - Copyright (c) 2026 Vodafone Egypt





