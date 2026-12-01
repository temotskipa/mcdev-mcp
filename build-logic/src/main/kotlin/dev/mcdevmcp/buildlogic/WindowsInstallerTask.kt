package dev.mcdevmcp.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*
import org.gradle.process.ExecOperations
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import javax.inject.Inject

/**
 * Builds the Windows installer from the application image: an MSI that installs for the current user alone,
 * without administrator rights, below `%LOCALAPPDATA%\Programs`. What it does beyond copying the image, such as
 * starting the shared HTTP server at logon, is in the WiX source in [resources], which jpackage uses in place
 * of its own.
 */
abstract class WindowsInstallerTask @Inject constructor(
    private val execOperations: ExecOperations, private val fileOperations: FileSystemOperations
) : DefaultTask() {
    @get:Input
    abstract val jdkHome: Property<String>

    /** The directory the image was built into; the image itself is named after the application. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val image: DirectoryProperty

    @get:Input
    abstract val applicationName: Property<String>

    @get:Input
    abstract val applicationVersion: Property<String>

    @get:Input
    abstract val vendor: Property<String>

    @get:Input
    abstract val applicationDescription: Property<String>

    /** Identifies the product across versions, so that a newer installer replaces an installed older one. */
    @get:Input
    abstract val upgradeCode: Property<String>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val resources: DirectoryProperty

    @get:OutputFile
    abstract val installer: RegularFileProperty

    @TaskAction
    fun pack() {
        if (!PackagingTools.windows) {
            throw GradleException("jpackage builds Windows installers on Windows only")
        }
        val name = applicationName.get()
        val version = applicationVersion.get()
        val staged = temporaryDir.toPath().resolve("installer")
        fileOperations.delete { delete(staged) }
        execOperations.exec {
            commandLine(
                PackagingTools.executable(Path.of(jdkHome.get()), "jpackage"),
                "--type", "msi",
                "--app-image", image.get().asFile.toPath().resolve(name).toAbsolutePath().toString(),
                "--name", name,
                "--app-version", version,
                "--vendor", vendor.get(),
                "--description", applicationDescription.get(),
                "--win-per-user-install",
                "--install-dir", "Programs\\$name",
                "--win-upgrade-uuid", upgradeCode.get(),
                "--resource-dir", resources.get().asFile.absolutePath,
                "--dest", staged.toAbsolutePath().toString()
            )
        }
        val output = installer.get().asFile.toPath()
        Files.createDirectories(output.parent)
        Files.move(staged.resolve("$name-$version.msi"), output, StandardCopyOption.REPLACE_EXISTING)
    }
}
