package com.vodafone.fataar

import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.artifacts.ModuleVersionIdentifier
import org.gradle.api.artifacts.ResolvedArtifact
import org.gradle.api.artifacts.ResolvedDependency
import org.gradle.api.artifacts.component.ComponentIdentifier
import org.gradle.api.internal.artifacts.DefaultModuleVersionIdentifier
import org.gradle.api.internal.artifacts.DefaultResolvedArtifact
import org.gradle.api.internal.artifacts.dsl.LazyPublishArtifact
import org.gradle.api.internal.file.FileResolver
import org.gradle.api.internal.tasks.TaskDependencyFactory
import org.gradle.api.tasks.TaskProvider
import org.gradle.internal.Describables
import org.gradle.internal.component.local.model.PublishArtifactLocalArtifactMetadata
import org.gradle.internal.component.model.DefaultIvyArtifactName
import org.gradle.internal.model.CalculatedValueContainerFactory
import java.io.File

object FlavorArtifact {

    fun createFlavorArtifact(
        project: Project,
        variantInfo: VariantInfo,
        unResolvedArtifact: ResolvedDependency,
        calculatedValueContainerFactory: CalculatedValueContainerFactory,
        fileResolver: FileResolver,
        taskDependencyFactory: TaskDependencyFactory
    ): ResolvedArtifact? {
        val artifactProject = getArtifactProject(project, unResolvedArtifact) ?: return null
        val bundleProvider: TaskProvider<Task>
        try {
            bundleProvider = getBundleTask(artifactProject, variantInfo) ?: run {
                FatUtils.logError("[${variantInfo.name}]Can not resolve :${unResolvedArtifact.moduleName}")
                return null
            }
        } catch (ex: Exception) {
            FatUtils.logError("[${variantInfo.name}]Can not resolve :${unResolvedArtifact.moduleName}", ex)
            return null
        }

        val identifier: ModuleVersionIdentifier = createModuleVersionIdentifier(unResolvedArtifact)
        val artifactFile: File = createArtifactFile(bundleProvider.get())
        val artifactName = createArtifactName(artifactFile)

        return DefaultResolvedArtifact(
            PublishArtifactLocalArtifactMetadata(
                object : ComponentIdentifier {
                    override fun getDisplayName(): String = artifactName.name
                },
                LazyPublishArtifact(bundleProvider, fileResolver, taskDependencyFactory)
            ),
            calculatedValueContainerFactory.create(Describables.of(artifactFile.name), artifactFile),
            identifier, artifactName
        )
    }

    private fun createModuleVersionIdentifier(unResolvedArtifact: ResolvedDependency): ModuleVersionIdentifier {
        return DefaultModuleVersionIdentifier.newId(
            unResolvedArtifact.moduleGroup,
            unResolvedArtifact.moduleName,
            unResolvedArtifact.moduleVersion
        )
    }

    private fun createArtifactName(artifactFile: File): DefaultIvyArtifactName {
        return DefaultIvyArtifactName(artifactFile.name, "aar", "")
    }

    private fun getArtifactProject(project: Project, unResolvedArtifact: ResolvedDependency): Project? {
        for (p in project.rootProject.allprojects) {
            if (unResolvedArtifact.moduleName == p.name && unResolvedArtifact.moduleGroup == p.group.toString()) {
                return p
            }
        }
        return null
    }

    private fun createArtifactFile(bundle: Task): File {
        // Access via reflection to support different AGP versions
        val destDir = bundle.javaClass.getMethod("getDestinationDirectory").invoke(bundle)
        val asFileMethod = destDir.javaClass.getMethod("getAsFile")
        val provider = asFileMethod.invoke(destDir)
        val getMethod = provider.javaClass.getMethod("get")
        val destFile = getMethod.invoke(provider) as File

        val archiveFileName = bundle.javaClass.getMethod("getArchiveFileName").invoke(bundle)
        val getNameMethod = archiveFileName.javaClass.getMethod("get")
        val fileName = getNameMethod.invoke(archiveFileName) as String

        return File(destFile, fileName)
    }

    private fun getBundleTask(project: Project, variantInfo: VariantInfo): TaskProvider<Task>? {
        val candidates = mutableListOf<String>()
        variantInfo.name.let { candidates.add(it) }
        variantInfo.buildTypeName?.let { candidates.add(it) }
        if (variantInfo.flavorName != null && variantInfo.buildTypeName != null) {
            candidates.add(variantInfo.flavorName + variantInfo.buildTypeName.replaceFirstChar { it.uppercase() })
        }
        variantInfo.flavorName?.let { candidates.add(it) }

        for (candidate in candidates) {
            try {
                return VersionAdapter.getBundleTaskProvider(project, candidate)
            } catch (_: Exception) {
            }
        }
        return null
    }
}

