package ch.ergon.todochecker

import com.atlassian.jira.rest.client.api.domain.Issue
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

class CreateOutputTest {
	private val nl = System.lineSeparator()

	private fun issue(key: String): Issue = mockk { every { this@mockk.key } returns key }

	@Test
	fun `lists issues with their files per user`() {
		val users = linkedMapOf<JiraUser?, Set<Issue>>(
			JiraUser("Olga Owner") to linkedSetOf(issue("PRJ-1"), issue("PRJ-2")),
			JiraUser("Rita Reporter") to linkedSetOf(issue("PRJ-3")),
		)
		val todos = mapOf(
			JiraIssueKey("PRJ-1") to linkedSetOf(Path.of("a.kt"), Path.of("dir", "b.kt")),
			JiraIssueKey("PRJ-2") to setOf(Path.of("c.kt")),
			JiraIssueKey("PRJ-3") to setOf(Path.of("d.kt")),
		)

		val output = createOutput(users, todos)

		assertThat(output).isEqualTo(
			listOf(
				"Olga Owner:",
				"- PRJ-1",
				"  - a.kt",
				"  - ${Path.of("dir", "b.kt")}",
				"- PRJ-2",
				"  - c.kt",
				"",
				"Rita Reporter:",
				"- PRJ-3",
				"  - d.kt",
			).joinToString(nl),
		)
	}

	@Test
	fun `issues without user are listed under unknown user`() {
		val output = createOutput(
			mapOf(null to setOf(issue("PRJ-1"))),
			mapOf(JiraIssueKey("PRJ-1") to setOf(Path.of("a.kt"))),
		)

		assertThat(output).isEqualTo("Unknown User:$nl- PRJ-1$nl  - a.kt")
	}

	@Test
	fun `no users yield empty output`() {
		assertThat(createOutput(emptyMap(), emptyMap())).isEmpty()
	}
}
