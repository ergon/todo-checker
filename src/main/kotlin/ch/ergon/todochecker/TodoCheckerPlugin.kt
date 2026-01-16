package ch.ergon.todochecker

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider

private const val EXTENSION_NAME = "todoChecker"
private const val TASK_NAME = "checkTodo"
private const val OUTPUT_FILE_NAME = "todochecker.txt"

class TodoCheckerPlugin : Plugin<Project> {
	override fun apply(project: Project) = with(project) {
		val extension = createExtension()
		createTask(extension)
	}
}

private fun Project.createExtension(): TodoCheckerExtension {
	val extension = extensions.create(EXTENSION_NAME, TodoCheckerExtension::class.java)
	extension.directory.convention(layout.projectDirectory)
	return extension
}

private fun Project.createTask(extension: TodoCheckerExtension) {
	tasks.register(TASK_NAME, TodoCheckerTask::class.java) {
		it.jiraConfiguration.from(createConfiguration())
		it.directory.set(extension.directory)
		it.exclusions.set(extension.exclusions)
		it.inclusions.set(extension.inclusions)
		it.jiraUrl.set(extension.jiraUrl)
		it.jiraCredentials.set(project.getCredentials(extension))
		it.jiraProject.set(extension.jiraProject)
		it.jiraResolvedStatuses.set(extension.jiraResolvedStatuses)
		it.todoRegex.set(extension.todoRegex)
		it.failOnResolvedTodos.set(extension.failOnResolvedTodos)
		it.outputFile.convention(outputFile())
	}
}

private fun Project.createConfiguration(): Configuration =
	configurations.create("jira") {
		it.isCanBeConsumed = false
		it.isCanBeResolved = true
		it.defaultDependencies { dependencies ->
			dependencies.add(project.dependencies.create("com.atlassian.jira:jira-rest-java-client-core:5.2.6"))
			dependencies.add(project.dependencies.create("io.atlassian.fugue:fugue:4.7.2"))
		}
	}

private fun Project.getCredentials(extension: TodoCheckerExtension): Provider<JiraCredentials> =
	provider {
		val token = findProperty("jiraPersonalAccessToken") as String?
			?: extension.jiraPersonalAccessToken.getOrNull()
		if (token != null) {
			JiraCredentials.PersonalAccessToken(token)
		} else {
			JiraCredentials.UsernamePassword(
				username = findProperty("jiraUsername") as String? ?: extension.jiraUsername.get(),
				password = findProperty("jiraPassword") as String? ?: extension.jiraPassword.get(),
			)
		}
	}

private fun Project.outputFile(): Provider<RegularFile> =
	layout.buildDirectory.file(OUTPUT_FILE_NAME)
