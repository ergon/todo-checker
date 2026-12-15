package ch.ergon.todochecker

import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.Base64
import kotlin.io.path.createParentDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Runs the `checkTodo` task end to end in a temporary Gradle project against a fake Jira server.
 * The configuration cache is always enabled because the plugin must be compatible with it.
 */
class TodoCheckerPluginFunctionalTest {
	@TempDir
	lateinit var projectDir: Path

	private val jira = JiraStub()
	private val nl = System.lineSeparator()

	private val reportFile: Path
		get() = projectDir.resolve("build/todochecker.txt")

	@BeforeEach
	fun setUp() {
		file(
			"settings.gradle.kts",
			"""
			rootProject.name = "sample"

			dependencyResolutionManagement {
				repositories {
					mavenCentral()
					maven { url = uri("https://packages.atlassian.com/mvn/maven-external/") }
				}
			}
			""".trimIndent(),
		)
	}

	@AfterEach
	fun tearDown() {
		jira.close()
	}

	@Test
	fun `reports TODOs of resolved issues grouped by user`() {
		buildFile()
		file("src/a.txt", "// TODO PRJ-1 resolved\n// TODO PRJ-2 not resolved")
		file("src/sub/b.txt", "// FIXME PRJ-1 resolved\n// FIXME PRJ-3 resolved with owner")
		jira.stubIssue("PRJ-1", statusCategory = StatusCategory.DONE, reporter = "Rita Reporter")
		jira.stubIssue("PRJ-2", statusName = "Open", statusCategory = StatusCategory.TO_DO)
		jira.stubIssue("PRJ-3", statusCategory = StatusCategory.DONE, owner = Owner.User("Olga Owner"))

		val result = run()

		assertThat(result.task(":checkTodo")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
		assertThat(result.output).contains("Todo for resolved issues found:")
		// The order of users and of files within an issue is not specified, so compare line sets per user.
		val report = reportFile.readText()
		assertThat(report.split(nl + nl).map { it.lines().toSet() }).containsExactlyInAnyOrder(
			setOf("Olga Owner:", "- PRJ-3", "  - ${Path.of("sub", "b.txt")}"),
			setOf("Rita Reporter:", "- PRJ-1", "  - a.txt", "  - ${Path.of("sub", "b.txt")}"),
		)
		assertThat(report).doesNotContain("PRJ-2")
	}

	@Test
	fun `reports nothing when no TODO refers to a resolved issue`() {
		buildFile()
		file("src/a.txt", "// TODO PRJ-1")
		jira.stubIssue("PRJ-1", statusName = "In Progress", statusCategory = StatusCategory.IN_PROGRESS)

		val result = run()

		assertThat(result.task(":checkTodo")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
		assertThat(result.output).contains("No Todo for resolved issues found")
		assertThat(reportFile).doesNotExist()
	}

	@Test
	@Disabled("Bug: the report file is only written when findings exist, so a stale report of an earlier run remains")
	fun `removes the report of an earlier run when nothing is found anymore`() {
		buildFile()
		val todo = file("src/a.txt", "// TODO PRJ-1")
		jira.stubIssue("PRJ-1")
		run()
		assertThat(reportFile).exists()

		todo.deleteExisting()
		run()

		if (reportFile.exists()) {
			assertThat(reportFile.readText()).isBlank()
		}
	}

	@Test
	fun `scans the project directory by default`() {
		buildFile(directory = null)
		file("docs/a.txt", "// TODO PRJ-1")
		jira.stubIssue("PRJ-1")

		run()

		assertThat(reportFile.readText()).contains("- PRJ-1", "  - ${Path.of("docs", "a.txt")}")
	}

	@Test
	fun `fails the build on resolved TODOs when failOnResolvedTodos is set`() {
		buildFile(extra = "failOnResolvedTodos.set(true)")
		file("src/a.txt", "// TODO PRJ-1")
		jira.stubIssue("PRJ-1")

		val result = runner().buildAndFail()

		assertThat(result.task(":checkTodo")?.outcome).isEqualTo(TaskOutcome.FAILED)
		assertThat(result.output).contains("Todos with resolved issues found")
		assertThat(reportFile.readText()).contains("- PRJ-1")
	}

	@Test
	fun `does not fail the build without resolved TODOs when failOnResolvedTodos is set`() {
		buildFile(extra = "failOnResolvedTodos.set(true)")
		file("src/a.txt", "// TODO PRJ-1")
		jira.stubIssue("PRJ-1", statusName = "Open", statusCategory = StatusCategory.TO_DO)

		val result = run()

		assertThat(result.task(":checkTodo")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
	}

	@Test
	fun `reuses the configuration cache and still runs the task every time`() {
		buildFile()
		file("src/a.txt", "// TODO PRJ-1")
		jira.stubIssue("PRJ-1")

		val first = run()
		val second = run()

		assertThat(first.output).contains("Configuration cache entry stored")
		assertThat(second.output).contains("Configuration cache entry reused")
		assertThat(second.task(":checkTodo")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
		jira.server.verify(2, getRequestedFor(urlPathEqualTo("/rest/api/latest/issue/PRJ-1")))
	}

	@Test
	fun `uses jiraResolvedStatuses instead of the status category`() {
		buildFile(extra = """jiraResolvedStatuses.set(listOf("Deployed"))""")
		file("src/a.txt", "// TODO PRJ-1\n// TODO PRJ-2")
		jira.stubIssue("PRJ-1", statusName = "Deployed", statusCategory = StatusCategory.IN_PROGRESS)
		jira.stubIssue("PRJ-2", statusName = "Closed", statusCategory = StatusCategory.DONE)

		run()

		assertThat(reportFile.readText()).contains("PRJ-1").doesNotContain("PRJ-2")
	}

	@Test
	fun `uses a custom todoRegex`() {
		buildFile(extra = """todoRegex.set("@Ticket\\((?<ticket>PRJ-\\d+)\\)")""")
		file("src/a.txt", "// @Ticket(PRJ-1)\n// TODO PRJ-2")
		jira.stubIssue("PRJ-1")
		jira.stubIssue("PRJ-2")

		run()

		assertThat(reportFile.readText()).contains("PRJ-1").doesNotContain("PRJ-2")
	}

	@Test
	fun `applies exclusion and inclusion files ignoring comments`() {
		buildFile(
			extra = """
				exclusions.set(file("exclusions.txt"))
				inclusions.set(file("inclusions.txt"))
			""".trimIndent(),
		)
		// "#commented-out.txt" would exclude the file of the same name if the comment were used as a glob.
		file("exclusions.txt", "# generated code\n\ngenerated/**\n#commented-out.txt\n")
		file("inclusions.txt", "# images are scanned too\n  **.png  \n")
		file("src/a.txt", "// TODO PRJ-1")
		file("src/#commented-out.txt", "// TODO PRJ-4")
		file("src/image.png", "// TODO PRJ-2")
		file("src/generated/b.txt", "// TODO PRJ-3")
		jira.stubIssue("PRJ-1")
		jira.stubIssue("PRJ-2")
		jira.stubIssue("PRJ-3")
		jira.stubIssue("PRJ-4")

		run()

		assertThat(reportFile.readText()).contains("PRJ-1", "PRJ-2", "PRJ-4").doesNotContain("PRJ-3")
	}

	@Test
	fun `personal access token from gradle property takes precedence over extension credentials`() {
		buildFile(credentials = USERNAME_PASSWORD + """jiraPersonalAccessToken.set("extension-token")""")
		file("src/a.txt", "// TODO PRJ-1")
		jira.stubIssue("PRJ-1")

		run("-PjiraPersonalAccessToken=property-token")

		verifyAuthorization("Bearer property-token")
	}

	@Test
	fun `personal access token from extension takes precedence over username and password`() {
		buildFile(credentials = USERNAME_PASSWORD + """jiraPersonalAccessToken.set("extension-token")""")
		file("src/a.txt", "// TODO PRJ-1")
		jira.stubIssue("PRJ-1")

		run()

		verifyAuthorization("Bearer extension-token")
	}

	@Test
	fun `username and password from extension are used without token`() {
		buildFile(credentials = USERNAME_PASSWORD)
		file("src/a.txt", "// TODO PRJ-1")
		jira.stubIssue("PRJ-1")

		run()

		verifyAuthorization(basic("extension-user", "extension-password"))
	}

	@Test
	fun `username and password from gradle properties take precedence over extension`() {
		buildFile(credentials = USERNAME_PASSWORD)
		file("src/a.txt", "// TODO PRJ-1")
		jira.stubIssue("PRJ-1")

		run("-PjiraUsername=property-user", "-PjiraPassword=property-password")

		verifyAuthorization(basic("property-user", "property-password"))
	}

	@Test
	fun `fails naming the missing jiraUsername when no credentials are configured`() {
		buildFile(credentials = "")
		file("src/a.txt", "// TODO PRJ-1")

		val result = runner().buildAndFail()

		assertThat(result.output).contains("jiraUsername")
	}

	@Test
	fun `fails when Jira rejects the credentials`() {
		buildFile()
		file("src/a.txt", "// TODO PRJ-1")
		jira.stubError("PRJ-1", status = 401)

		val result = runner().buildAndFail()

		assertThat(result.task(":checkTodo")?.outcome).isEqualTo(TaskOutcome.FAILED)
		assertThat(result.output).contains("401")
	}

	@Test
	fun `jira configuration uses the Jira client versions of the version catalog`() {
		// The plugin creates the "jira" configuration only when the checkTodo task is realized.
		buildFile(script = """tasks.named("checkTodo").get()""")

		val result = GradleRunner.create()
			.withProjectDir(projectDir.toFile())
			.withPluginClasspath()
			.withArguments("dependencies", "--configuration", "jira")
			.build()

		assertThat(result.output).contains(
			"com.atlassian.jira:jira-rest-java-client-core:${System.getProperty("jiraRestJavaClientVersion")}",
			"io.atlassian.fugue:fugue:${System.getProperty("fugueVersion")}",
		)
	}

	private fun verifyAuthorization(expected: String) {
		jira.server.verify(
			getRequestedFor(urlPathEqualTo("/rest/api/latest/issue/PRJ-1"))
				.withHeader("Authorization", equalTo(expected)),
		)
	}

	private fun basic(username: String, password: String): String =
		"Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray())

	private fun buildFile(
		directory: String? = "src",
		credentials: String = """jiraPersonalAccessToken.set("token")""",
		extra: String = "",
		script: String = "",
	) {
		file(
			"build.gradle.kts",
			"""
			plugins {
				id("ch.ergon.todochecker")
			}

			todoChecker {
				jiraUrl.set(uri("${jira.url}"))
				jiraProject.set("PRJ")
				${directory?.let { """directory.set(layout.projectDirectory.dir("$it"))""" } ?: ""}
				$credentials
				$extra
			}

			$script
			""".trimIndent(),
		)
	}

	private fun file(relativePath: String, content: String): Path =
		projectDir.resolve(relativePath).createParentDirectories().apply { writeText(content) }

	private fun runner(vararg arguments: String): GradleRunner =
		GradleRunner.create()
			.withProjectDir(projectDir.toFile())
			.withPluginClasspath()
			.withArguments("checkTodo", "--configuration-cache", "--stacktrace", *arguments)
			.forwardOutput()

	private fun run(vararg arguments: String): BuildResult = runner(*arguments).build()

	private companion object {
		val USERNAME_PASSWORD = """
			jiraUsername.set("extension-user")
			jiraPassword.set("extension-password")
		""".trimIndent() + "\n"
	}
}
