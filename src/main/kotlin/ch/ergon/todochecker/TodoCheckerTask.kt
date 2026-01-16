package ch.ergon.todochecker

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.workers.WorkerExecutor
import java.net.URI
import javax.inject.Inject

@UntrackedTask(because = "We always want to run this task")
abstract class TodoCheckerTask @Inject constructor(
	private val workerExecutor: WorkerExecutor,
) : DefaultTask() {

	@get:InputFiles
	abstract val jiraConfiguration: ConfigurableFileCollection

	@get:InputDirectory
	@get:Optional
	abstract val directory: DirectoryProperty

	@get:InputFile
	@get:Optional
	abstract val exclusions: RegularFileProperty

	@get:InputFile
	@get:Optional
	abstract val inclusions: RegularFileProperty

	@get:Input
	abstract val jiraUrl: Property<URI>

	@get:Input
	abstract val jiraCredentials: Property<JiraCredentials>

	@get:Input
	abstract val jiraProject: Property<String>

	@get:Input
	@get:Optional
	abstract val jiraResolvedStatuses: ListProperty<String>

	@get:Input
	@get:Optional
	abstract val todoRegex: Property<String>

	@get:Input
	@get:Optional
	abstract val failOnResolvedTodos: Property<Boolean>

	@get:OutputFile
	abstract val outputFile: RegularFileProperty

	@TaskAction
	fun checkTodo() {
		val workQueue = workerExecutor.classLoaderIsolation {
			it.classpath.from(jiraConfiguration)
		}

		workQueue.submit(TodoCheckerWorkAction::class.java) {
			it.outputFile.set(outputFile)
			it.directory.set(directory)
			it.exclusions.set(exclusions)
			it.inclusions.set(inclusions)
			it.jiraUrl.set(jiraUrl)
			it.jiraCredentials.set(jiraCredentials)
			it.jiraProject.set(jiraProject)
			it.jiraResolvedStatuses.set(jiraResolvedStatuses)
			it.todoRegex.set(todoRegex)
			it.failOnResolvedTodos.set(failOnResolvedTodos)
		}
	}
}
