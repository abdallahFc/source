package com.vodafone.fataar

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
import java.io.BufferedOutputStream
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
                    // Enable incremental builds - only add input if file already exists
                    if (artifact.file.exists()) {
                        inputs.file(artifact.file).withPathSensitivity(PathSensitivity.NONE)
                    }
                    outputs.dir(zipFolder)
                    doFirst {
                        zipFolder.deleteRecursively()
                        // Ensure the artifact file exists before extraction
                        if (!artifact.file.exists()) {
                            throw IllegalStateException("Artifact file not found: ${artifact.file.absolutePath}. " +
                                    "Make sure embedded project dependencies are built before this task runs.")
                        }
                    }
                }

                if (dependencies.isEmpty()) {
                    explodeTask.dependsOn(prepareTask)
                    // For project dependencies, ensure the sub-project's bundle task runs first
                    val artifactProject = findArtifactProject(mProject, artifact)
                    if (artifactProject != null) {
                        try {
                            val bundleTask2 = VersionAdapter.getBundleTaskProvider(artifactProject, mVariantInfo.name)
                            explodeTask.dependsOn(bundleTask2)
                            FatUtils.logInfo("Added bundle dependency: ${bundleTask2.name} for ${artifact.moduleVersion.id}")
                        } catch (_: Exception) {
                            // Try build type only
                            try {
                                if (mVariantInfo.buildTypeName != null) {
                                    val bundleTask2 = VersionAdapter.getBundleTaskProvider(artifactProject, mVariantInfo.buildTypeName!!)
                                    explodeTask.dependsOn(bundleTask2)
                                }
                            } catch (_: Exception) {}
                        }
                    }
                } else {
                    // Add all task dependencies to ensure artifacts are built first
                    dependencies.forEach { explodeTask.dependsOn(it) }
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
                try {
                    val featureClass = ManifestMerger2.Invoker.Feature::class.java
                    val lenientFeature = featureClass.enumConstants.firstOrNull { it.name == "USES_SDK_IN_MANIFEST_LENIENT_HANDLING" }
                    if (lenientFeature != null) {
                        withMergerFeatures(lenientFeature)
                    }
                } catch (_: Exception) { }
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
            // Enable up-to-date checks for better incremental builds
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
            outputs.dir(javacDir)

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
     * Find the matching source set for this variant using reflection (cached per call)
     */
    private fun findVariantSourceSet(): Any? {
        val android = mProject.extensions.getByName("android")
        val sourceSets = android.javaClass.getMethod("getSourceSets").invoke(android) as Iterable<*>
        for (sourceSet in sourceSets) {
            val ssName = sourceSet!!.javaClass.getMethod("getName").invoke(sourceSet) as String
            if (ssName == mVariantInfo.name) {
                return sourceSet
            }
        }
        return null
    }

    /**
     * Merge R.txt and res
     */
    private fun processResources() {
        val capitalizedName = mVariantInfo.name.replaceFirstChar { it.uppercase() }
        val taskPath = "generate${capitalizedName}Resources"
        val resourceGenTask = mProject.tasks.named(taskPath)
        resourceGenTask.configure {
            dependsOn(mExplodeTasks)
            doFirst {
                val sourceSet = findVariantSourceSet() ?: return@doFirst
                val res = sourceSet.javaClass.getMethod("getRes").invoke(sourceSet)
                val srcDirMethod = res.javaClass.getMethod("srcDir", Any::class.java)
                for (archiveLibrary in mAndroidArchiveLibraries) {
                    if (archiveLibrary.resFolder.exists()) {
                        FatUtils.logInfo("Merge resource, Library res: ${archiveLibrary.resFolder}")
                        srcDirMethod.invoke(res, archiveLibrary.resFolder)
                    }
                }
            }
        }
    }

    /**
     * Merge assets
     */
    private fun processAssets() {
        val assetsTask = VersionAdapter.getMergeAssets(mProject, mVariantInfo)
        assetsTask.dependsOn(mExplodeTasks)
        assetsTask.doFirst {
            val sourceSet = findVariantSourceSet() ?: return@doFirst
            val assets = sourceSet.javaClass.getMethod("getAssets").invoke(sourceSet)
            val srcDirMethod = assets.javaClass.getMethod("srcDir", Any::class.java)
            for (archiveLibrary in mAndroidArchiveLibraries) {
                if (archiveLibrary.assetsFolder.exists()) {
                    FatUtils.logInfo("Merge assets, Library assets folder: ${archiveLibrary.assetsFolder}")
                    srcDirMethod.invoke(assets, archiveLibrary.assetsFolder)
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
                val sourceSet = findVariantSourceSet() ?: return@doFirst
                val jniLibs = sourceSet.javaClass.getMethod("getJniLibs").invoke(sourceSet)
                val srcDirMethod = jniLibs.javaClass.getMethod("srcDir", Any::class.java)
                for (archiveLibrary in mAndroidArchiveLibraries) {
                    if (archiveLibrary.jniFolder.exists()) {
                        srcDirMethod.invoke(jniLibs, archiveLibrary.jniFolder)
                    }
                }
            }
        }
    }

    companion object {
        private const val ZIP_BUFFER_SIZE = 8192

        /**
         * Find the project that produced this artifact (for project dependencies)
         */
        private fun findArtifactProject(project: Project, artifact: ResolvedArtifact): Project? {
            val group = artifact.moduleVersion.id.group
            val name = artifact.moduleVersion.id.name
            for (p in project.rootProject.allprojects) {
                if (name == p.name && group == p.group.toString()) {
                    return p
                }
            }
            return null
        }

        private fun zipDirectory(sourceDir: File, zipFile: File) {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile), ZIP_BUFFER_SIZE)).use { zos ->
                val buffer = ByteArray(ZIP_BUFFER_SIZE)
                sourceDir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val entryName = file.relativeTo(sourceDir).path.replace("\\", "/")
                    zos.putNextEntry(ZipEntry(entryName))
                    file.inputStream().buffered(ZIP_BUFFER_SIZE).use { input ->
                        var len: Int
                        while (input.read(buffer).also { len = it } > 0) {
                            zos.write(buffer, 0, len)
                        }
                    }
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
                val tasks = bd.javaClass.getMethod("getDependencies").invoke(bd) as Set<Task>
                FatUtils.logInfo("Found ${tasks.size} build dependencies for ${artifact.moduleVersion.id}")
                tasks
            } catch (e: Exception) {
                FatUtils.logInfo("Could not get build dependencies for ${artifact.moduleVersion.id}: ${e.message}")
                emptySet()
            }
        }
    }
}

