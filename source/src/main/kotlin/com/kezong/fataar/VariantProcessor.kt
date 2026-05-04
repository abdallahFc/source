package com.kezong.fataar

import com.android.manifmerger.ManifestMerger2
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.artifacts.ResolvedArtifact
import org.gradle.api.artifacts.ResolvedDependency
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Core processor for variant
 */
class VariantProcessor(
    private val mProject: Project,
    private val mVariantInfo: VariantInfo,
    variantPackagesProperty: MapProperty<String, List<AndroidArchiveLibrary>>
) {
    private val mAndroidArchiveLibraries = mutableListOf<AndroidArchiveLibrary>()
    private val mAndroidArchiveLibrariesProperty: ListProperty<AndroidArchiveLibrary> =
        mProject.objects.listProperty(AndroidArchiveLibrary::class.java)
    private val mJarFiles = mutableListOf<File>()
    private val mExplodeTasks = mutableListOf<Task>()
    private val mDirectoryManager = DirectoryManager(mProject, mVariantInfo)

    init {
        variantPackagesProperty.put(mVariantInfo.name, mAndroidArchiveLibrariesProperty)
    }

    private fun addAndroidArchiveLibrary(library: AndroidArchiveLibrary) {
        mAndroidArchiveLibraries.add(library)
        mAndroidArchiveLibrariesProperty.add(library)
    }

    private fun addJarFile(jar: File) {
        mJarFiles.add(jar)
    }

    fun processVariant(
        artifacts: Collection<ResolvedArtifact>,
        dependencies: Collection<ResolvedDependency>
    ) {
        val prepareTask = resolvePrepareTask()
            ?: throw RuntimeException("Can not find prepare task for variant ${mVariantInfo.name}!")
        val bundleTask = VersionAdapter.getBundleTaskProvider(mProject, mVariantInfo.name)

        preEmbed(artifacts, dependencies, prepareTask)
        processArtifacts(artifacts, prepareTask, bundleTask)
        processClassesAndJars(bundleTask)

        if (mAndroidArchiveLibraries.isEmpty()) return

        processManifest()
        processResources()
        processAssets()
        processJniLibs()
        processConsumerProguard()
        processGenerateProguard()
        processDataBinding(bundleTask)
        processDeepLinkTasks()
    }

    private fun resolvePrepareTask(): TaskProvider<Task>? {
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }
        val variantTaskPath = "pre${capitalizedName}Build"
        return try {
            mProject.tasks.named(variantTaskPath)
        } catch (_: Exception) {
            try {
                mProject.tasks.named("preBuild")
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun preEmbed(
        artifacts: Collection<ResolvedArtifact>,
        dependencies: Collection<ResolvedDependency>,
        prepareTask: TaskProvider<Task>
    ) {
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }
        val embedTask = mProject.tasks.register("pre${capitalizedName}Embed") {
            doFirst {
                printEmbedArtifacts(artifacts, dependencies)
            }
        }
        prepareTask.configure { dependsOn(embedTask) }
    }

    private fun processDeepLinkTasks() {
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }
        val taskName = "extractDeepLinksForAar$capitalizedName"
        val extractDeepLinksForAar = mProject.tasks.named(taskName)
        extractDeepLinksForAar.configure { dependsOn(mExplodeTasks) }

        try {
            val extractDeepLinks = mProject.tasks.named("extractDeepLinks$capitalizedName")
            extractDeepLinks.configure { dependsOn(mExplodeTasks) }
        } catch (_: Exception) {
        }
    }

    private fun processDataBinding(bundleTask: TaskProvider<Task>) {
        bundleTask.configure {
            doLast {
                for (archiveLibrary in mAndroidArchiveLibraries) {
                    val dbFolder = archiveLibrary.dataBindingFolder
                    if (dbFolder.exists()) {
                        val filePath = "${mDirectoryManager.getReBundleDirectory().path}/${dbFolder.name}"
                        File(filePath).mkdirs()
                        mProject.copy {
                            from(dbFolder)
                            into(filePath)
                        }
                    }

                    val dbLogFolder = archiveLibrary.dataBindingLogFolder
                    if (dbLogFolder.exists()) {
                        val filePath = "${mDirectoryManager.getReBundleDirectory().path}/${dbLogFolder.name}"
                        File(filePath).mkdirs()
                        mProject.copy {
                            from(dbLogFolder)
                            into(filePath)
                        }
                    }
                }
            }
        }
    }

    private fun processArtifacts(
        artifacts: Collection<ResolvedArtifact>?,
        prepareTask: TaskProvider<Task>,
        bundleTask: TaskProvider<Task>
    ) {
        if (artifacts == null) return

        for (artifact in artifacts) {
            if (FatAarPlugin.ARTIFACT_TYPE_JAR == artifact.type) {
                addJarFile(artifact.file)
            } else if (FatAarPlugin.ARTIFACT_TYPE_AAR == artifact.type) {
                val archiveLibrary = AndroidArchiveLibrary(mProject, artifact, mVariantInfo.name)
                addAndroidArchiveLibrary(archiveLibrary)
                val dependencies = getTaskDependencies(artifact)

                val zipFolder = archiveLibrary.rootFolder
                zipFolder.mkdirs()
                val group = artifact.moduleVersion.id.group.replaceFirstChar { it.uppercase() }
                val name = artifact.name.replaceFirstChar { it.uppercase() }
                val capitalizedVariant = mVariantInfo.name.replaceFirstChar { it.uppercase() }
                val taskName = "explode${group}${name}$capitalizedVariant"

                val explodeTask = mProject.tasks.create(taskName, Copy::class.java) {
                    from(mProject.zipTree(artifact.file.absolutePath))
                    into(zipFolder)
                    doFirst {
                        zipFolder.deleteRecursively()
                    }
                }

                if (dependencies.isEmpty()) {
                    explodeTask.dependsOn(prepareTask)
                } else {
                    explodeTask.dependsOn(dependencies.first())
                }
                val javacTask = VersionAdapter.getJavaCompileTask(mProject, mVariantInfo)
                javacTask.dependsOn(explodeTask)
                bundleTask.configure { dependsOn(explodeTask) }
                mExplodeTasks.add(explodeTask)
            }
        }
    }

    /**
     * Merge manifest
     */
    private fun processManifest() {
        val processManifestTask = VersionAdapter.getProcessManifest(mProject, mVariantInfo)
        val buildDir = mProject.layout.buildDirectory.get().asFile.path
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }

        val manifestOutput = if (FatUtils.compareVersion(VersionAdapter.agpVersion, "8.3.0") >= 0) {
            mProject.file(
                "$buildDir/intermediates/merged_manifest/${mVariantInfo.name}/process${capitalizedName}Manifest/AndroidManifest.xml"
            )
        } else {
            mProject.file(
                "$buildDir/intermediates/merged_manifest/${mVariantInfo.name}/AndroidManifest.xml"
            )
        }

        val inputManifests = mAndroidArchiveLibraries.map { it.manifest }

        val manifestsMergeTask = mProject.tasks.register(
            "merge${capitalizedName}Manifest",
            LibraryManifestMerger::class.java
        ) {
            if (FatUtils.compareVersion(VersionAdapter.agpVersion, "8.13.0") >= 0) {
                withMergerFeatures(ManifestMerger2.Invoker.Feature.USES_SDK_IN_MANIFEST_LENIENT_HANDLING)
            }
            gradleVersion = mProject.gradle.gradleVersion
            gradlePluginVersion = VersionAdapter.agpVersion
            mainManifestFile = manifestOutput
            secondaryManifestFiles = inputManifests
            outputFile = manifestOutput
        }

        processManifestTask.dependsOn(mExplodeTasks)
        processManifestTask.inputs.files(inputManifests)
        processManifestTask.doLast {
            manifestsMergeTask.get().doTaskAction()
        }
    }

    private fun handleClassesMergeTask(isMinifyEnabled: Boolean): TaskProvider<Task> {
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }
        return mProject.tasks.register("mergeClasses$capitalizedName") {
            outputs.upToDateWhen { false }
            dependsOn(mExplodeTasks)
            dependsOn(VersionAdapter.getJavaCompileTask(mProject, mVariantInfo))

            try {
                val kotlinCompile = mProject.tasks.named("compile${capitalizedName}Kotlin")
                dependsOn(kotlinCompile)
            } catch (_: Exception) {
            }

            inputs.files(mAndroidArchiveLibraries.map { it.classesJarFile })
                .withPathSensitivity(PathSensitivity.RELATIVE)
            if (isMinifyEnabled) {
                inputs.files(mAndroidArchiveLibraries.map { it.localJars })
                    .withPathSensitivity(PathSensitivity.RELATIVE)
                inputs.files(mJarFiles).withPathSensitivity(PathSensitivity.RELATIVE)
            }

            val mergeClassDir = mDirectoryManager.getMergeClassDirectory()
            val javacDir = VersionAdapter.getClassPathDirFiles(mProject, mVariantInfo).first()

            outputs.dir(mergeClassDir)

            doFirst {
                val pathsToDelete = mutableListOf<Path>()
                mProject.fileTree(mergeClassDir).forEach {
                    pathsToDelete.add(
                        Paths.get(mergeClassDir.absolutePath).relativize(Paths.get(it.absolutePath))
                    )
                }
                mergeClassDir.deleteRecursively()
                pathsToDelete.forEach {
                    Files.deleteIfExists(Paths.get("${javacDir.absolutePath}/${it}"))
                }
            }

            doLast {
                ExplodedHelper.processClassesJarInfoClasses(mProject, mAndroidArchiveLibraries, mergeClassDir)
                if (isMinifyEnabled) {
                    ExplodedHelper.processLibsIntoClasses(mProject, mAndroidArchiveLibraries, mJarFiles, mergeClassDir)
                }
                mProject.copy {
                    from(mergeClassDir)
                    into(javacDir)
                    exclude("META-INF/")
                }
            }
        }
    }

    private fun handleJarMergeTask(syncLibTask: TaskProvider<Task>): TaskProvider<Task> {
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }
        return mProject.tasks.register("mergeJars$capitalizedName") {
            dependsOn(mExplodeTasks)
            dependsOn(VersionAdapter.getJavaCompileTask(mProject, mVariantInfo))
            mustRunAfter(syncLibTask)

            val aarMainJar = mDirectoryManager.getAarMainJarFile()
            val mergeClassDir = mDirectoryManager.getMergeClassDirectory()
            inputs.files(mAndroidArchiveLibraries.map { it.libsFolder })
                .withPathSensitivity(PathSensitivity.RELATIVE)
            inputs.files(mJarFiles).withPathSensitivity(PathSensitivity.RELATIVE)
            inputs.files(aarMainJar).withPathSensitivity(PathSensitivity.RELATIVE)
            inputs.dir(mergeClassDir).withPathSensitivity(PathSensitivity.RELATIVE)

            val libsDir = VersionAdapter.getLibsDirFile(mProject, mVariantInfo)
            val tempDir = mDirectoryManager.getAarMainClassesWithKotlinModulesDirectory()
            outputs.dir(libsDir)
            outputs.files(aarMainJar)
            outputs.dir(tempDir)

            doFirst {
                tempDir.deleteRecursively()
            }

            doLast {
                ExplodedHelper.processLibsIntoLibs(mProject, mAndroidArchiveLibraries, mJarFiles, libsDir)

                tempDir.mkdirs()

                if (aarMainJar.exists()) {
                    mProject.copy {
                        from(mProject.zipTree(aarMainJar))
                        into(tempDir)
                    }
                }

                mProject.copy {
                    from(mergeClassDir)
                    into(tempDir)
                    include("META-INF/*.kotlin_module")
                    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
                }

                aarMainJar.delete()
                zipDirectory(tempDir, aarMainJar)
            }
        }
    }

    /**
     * Merge classes and jars
     */
    private fun processClassesAndJars(bundleTask: TaskProvider<Task>) {
        val isMinifyEnabled = mVariantInfo.minifyEnabled
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }

        val syncLibTask = mProject.tasks.named(VersionAdapter.getSyncLibJarsTaskPath(mVariantInfo))
        val extractAnnotationsTask = mProject.tasks.named("extract${capitalizedName}Annotations")
        val transformClassesWithAsmTask = mProject.tasks.named("transform${capitalizedName}ClassesWithAsm")

        val mergeClassTask = handleClassesMergeTask(isMinifyEnabled)

        syncLibTask.configure {
            dependsOn(mergeClassTask)
            inputs.files(mAndroidArchiveLibraries.map { it.libsFolder })
                .withPathSensitivity(PathSensitivity.RELATIVE)
            inputs.files(mJarFiles).withPathSensitivity(PathSensitivity.RELATIVE)
        }
        extractAnnotationsTask.configure { mustRunAfter(mergeClassTask) }
        transformClassesWithAsmTask.configure { dependsOn(mergeClassTask) }

        if (!isMinifyEnabled) {
            val mergeJars = handleJarMergeTask(syncLibTask)
            bundleTask.configure { dependsOn(mergeJars) }
        }
    }

    /**
     * Merge R.txt and res
     */
    private fun processResources() {
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }
        val taskPath = "generate${capitalizedName}Resources"
        val resourceGenTask = mProject.tasks.named(taskPath)
        resourceGenTask.configure { dependsOn(mExplodeTasks) }

        for (archiveLibrary in mAndroidArchiveLibraries) {
            FatUtils.logInfo("Merge resource, Library res: ${archiveLibrary.resFolder}")
        }
    }

    /**
     * Merge assets
     */
    private fun processAssets() {
        val assetsTask = VersionAdapter.getMergeAssets(mProject, mVariantInfo)
        assetsTask.dependsOn(mExplodeTasks)
        assetsTask.doFirst {
            (mProject.extensions.getByName("android") as com.android.build.api.dsl.CommonExtension)
                .sourceSets.forEach { sourceSet ->
                    if (sourceSet.name == mVariantInfo.name) {
                        for (archiveLibrary in mAndroidArchiveLibraries) {
                            if (archiveLibrary.assetsFolder.exists()) {
                                FatUtils.logInfo("Merge assets, Library assets folder: ${archiveLibrary.assetsFolder}")
                                sourceSet.assets.srcDir(archiveLibrary.assetsFolder)
                            }
                        }
                    }
                }
        }
    }

    /**
     * Merge jniLibs
     */
    private fun processJniLibs() {
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }
        val taskPath = "merge${capitalizedName}JniLibFolders"
        val mergeJniLibsTask = mProject.tasks.named(taskPath)

        mergeJniLibsTask.configure {
            dependsOn(mExplodeTasks)
            doFirst {
                for (archiveLibrary in mAndroidArchiveLibraries) {
                    if (archiveLibrary.jniFolder.exists()) {
                        (mProject.extensions.getByName("android") as com.android.build.api.dsl.CommonExtension)
                            .sourceSets.forEach { sourceSet ->
                                if (sourceSet.name == mVariantInfo.name) {
                                    sourceSet.jniLibs.srcDir(archiveLibrary.jniFolder)
                                }
                            }
                    }
                }
            }
        }
    }

    /**
     * Merge proguard.txt
     */
    private fun processConsumerProguard() {
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }
        val mergeTaskName = "merge${capitalizedName}ConsumerProguardFiles"
        val mergeFileTask = mProject.tasks.named(mergeTaskName)

        mergeFileTask.configure {
            dependsOn(mExplodeTasks)
            doLast {
                try {
                    val files = mAndroidArchiveLibraries.map { it.proguardRules }
                    val of = try {
                        // Try as RegularFileProperty
                        val outputFileProp = this.javaClass.getMethod("getOutputFile").invoke(this)
                        val getMethod = outputFileProp.javaClass.getMethod("get")
                        val regularFile = getMethod.invoke(outputFileProp)
                        val asFileMethod = regularFile.javaClass.getMethod("getAsFile")
                        asFileMethod.invoke(regularFile) as File
                    } catch (_: Exception) {
                        // Try as direct File property
                        this.javaClass.getMethod("getOutputFile").invoke(this) as File
                    }
                    FatUtils.mergeFiles(files, of)
                } catch (e: Exception) {
                    FatUtils.logAnytime(
                        "If you see this error message, please submit issue to " +
                                "https://github.com/kezong/fat-aar-android/issues with version of AGP and Gradle. Thank you."
                    )
                    e.printStackTrace()
                }
            }
        }
    }

    /**
     * Merge consumer proguard to generate proguard
     * @since AGP 3.6
     */
    private fun processGenerateProguard() {
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }
        val mergeName = "merge${capitalizedName}GeneratedProguardFiles"
        val mergeGenerateProguardTask = try {
            mProject.tasks.named(mergeName)
        } catch (_: Exception) {
            return
        }

        mergeGenerateProguardTask.configure {
            dependsOn(mExplodeTasks)
            doLast {
                try {
                    val files = mAndroidArchiveLibraries.map { it.proguardRules }
                    val of = try {
                        val outputFileProp = this.javaClass.getMethod("getOutputFile").invoke(this)
                        val getMethod = outputFileProp.javaClass.getMethod("get")
                        val regularFile = getMethod.invoke(outputFileProp)
                        val asFileMethod = regularFile.javaClass.getMethod("getAsFile")
                        asFileMethod.invoke(regularFile) as File
                    } catch (_: Exception) {
                        this.javaClass.getMethod("getOutputFile").invoke(this) as File
                    }
                    FatUtils.mergeFiles(files, of)
                } catch (e: Exception) {
                    FatUtils.logAnytime(
                        "If you see this error message, please submit issue to " +
                                "https://github.com/kezong/fat-aar-android/issues with version of AGP and Gradle. Thank you."
                    )
                    e.printStackTrace()
                }
            }
        }
    }

    companion object {
        private fun zipDirectory(sourceDir: File, zipFile: File) {
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                sourceDir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val entryName = file.relativeTo(sourceDir).path.replace("\\", "/")
                    zos.putNextEntry(ZipEntry(entryName))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }

        private fun printEmbedArtifacts(
            artifacts: Collection<ResolvedArtifact>,
            dependencies: Collection<ResolvedDependency>
        ) {
            val moduleNames = artifacts.map { it.moduleVersion.id.name }.toMutableList()
            for (dependency in dependencies) {
                if (!moduleNames.contains(dependency.moduleName)) continue

                val self = dependency.allModuleArtifacts.find { module ->
                    module.moduleVersion.id.name == dependency.moduleName
                } ?: continue

                FatUtils.logAnytime("[embed detected][${self.type}]${self.moduleVersion.id}")
                moduleNames.remove(self.moduleVersion.id.name)

                for (artifact in dependency.allModuleArtifacts) {
                    if (!moduleNames.contains(artifact.moduleVersion.id.name)) continue
                    if (artifact != self) {
                        FatUtils.logAnytime("    - [embed detected][transitive][${artifact.type}]${artifact.moduleVersion.id}")
                        moduleNames.remove(artifact.moduleVersion.id.name)
                    }
                }
            }

            for (name in moduleNames) {
                val artifact = artifacts.find { it.moduleVersion.id.name == name }
                if (artifact != null) {
                    FatUtils.logAnytime("[embed detected][${artifact.type}]${artifact.moduleVersion.id}")
                }
            }
        }

        private fun getTaskDependencies(artifact: ResolvedArtifact): Set<Task> {
            return try {
                val publishArtifact = artifact.javaClass.getMethod("getId").invoke(artifact)
                val pa = publishArtifact.javaClass.getMethod("getPublishArtifact").invoke(publishArtifact)
                val bd = pa.javaClass.getMethod("getBuildDependencies").invoke(pa)
                @Suppress("UNCHECKED_CAST")
                bd.javaClass.getMethod("getDependencies").invoke(bd) as Set<Task>
            } catch (_: Exception) {
                emptySet()
            }
        }
    }
}

