package com.vodafone.fataar

import org.gradle.api.Project

class DirectoryManager(
    private val project: Project,
    private val variantInfo: VariantInfo
) {
    companion object {
        private const val RE_BUNDLE_FOLDER = "aar_rebundle"
        private const val INTERMEDIATES_TEMP_FOLDER = "fat-aar"
    }

    fun getReBundleDirectory(): java.io.File {
        return project.layout.buildDirectory
            .dir("outputs/$RE_BUNDLE_FOLDER/${variantInfo.name}")
            .get().asFile
    }

    fun getMergeClassDirectory(): java.io.File {
        return project.layout.buildDirectory
            .dir("intermediates/$INTERMEDIATES_TEMP_FOLDER/merge_classes/${variantInfo.name}")
            .get().asFile
    }

    fun getAarMainJarFile(): java.io.File {
        return project.layout.buildDirectory
            .file("intermediates/aar_main_jar/${variantInfo.name}/sync${variantInfo.name.replaceFirstChar { it.uppercase() }}LibJars/classes.jar")
            .get().asFile
    }

    fun getAarMainClassesWithKotlinModulesDirectory(): java.io.File {
        return project.layout.buildDirectory
            .dir("intermediates/$INTERMEDIATES_TEMP_FOLDER/aar_main_classes_with_kotlin_modules/${variantInfo.name}")
            .get().asFile
    }
}

