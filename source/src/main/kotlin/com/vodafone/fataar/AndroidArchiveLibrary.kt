package com.vodafone.fataar

import org.gradle.api.Project
import org.gradle.api.artifacts.ModuleVersionIdentifier
import org.gradle.api.artifacts.ResolvedArtifact
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class AndroidArchiveLibrary(
    private val mProject: Project,
    private val mArtifact: ResolvedArtifact,
    private val mVariantName: String
) {
    init {
        require(mArtifact.type == "aar") { "artifact must be aar type!" }
    }

    private var mPackageName: String? = null

    val group: String
        get() = mArtifact.moduleVersion.id.group

    val name: String
        get() = mArtifact.moduleVersion.id.name

    val version: String
        get() = mArtifact.moduleVersion.id.version

    val rootFolder: File
        get() {
            val explodedRootDir = mProject.file(
                "${mProject.layout.buildDirectory.get().asFile}/intermediates/exploded-aar/"
            )
            val id: ModuleVersionIdentifier = mArtifact.moduleVersion.id
            return mProject.file(
                "$explodedRootDir/${id.group}/${id.name}/${id.version}/$mVariantName"
            )
        }

    val aidlFolder: File get() = File(rootFolder, "aidl")
    val assetsFolder: File get() = File(rootFolder, "assets")
    val libsFolder: File get() = File(rootFolder, "libs")
    val classesJarFile: File get() = File(rootFolder, "classes.jar")

    val localJars: Collection<File>
        get() {
            val jarList = libsFolder.listFiles() ?: return emptyList()
            return jarList.filter { it.isFile && it.name.endsWith(".jar") }
        }

    val jniFolder: File get() = File(rootFolder, "jni")
    val resFolder: File get() = File(rootFolder, "res")
    val manifest: File get() = File(rootFolder, "AndroidManifest.xml")
    val lintJar: File get() = File(rootFolder, "lint.jar")
    val proguardRules: File get() = File(rootFolder, "proguard.txt")
    val symbolFile: File get() = File(rootFolder, "R.txt")
    val dataBindingFolder: File get() = File(rootFolder, "data-binding")
    val dataBindingLogFolder: File get() = File(rootFolder, "data-binding-base-class-log")

    @Synchronized
    fun getPackageName(): String {
        if (mPackageName == null) {
            val manifestFile = manifest
            if (manifestFile.exists()) {
                try {
                    val dbf = DocumentBuilderFactory.newInstance()
                    val doc = dbf.newDocumentBuilder().parse(manifestFile)
                    val element: Element = doc.documentElement
                    mPackageName = element.getAttribute("package")
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            } else {
                throw RuntimeException("$name module's AndroidManifest not found")
            }
        }
        return mPackageName!!
    }
}

