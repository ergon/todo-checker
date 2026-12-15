package ch.ergon.todochecker

import com.atlassian.jira.rest.client.api.domain.Issue
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.net.URI
import java.util.Base64

class JiraRepositoryTest {
	private val jira = JiraStub()

	@AfterEach
	fun tearDown() {
		jira.close()
	}

	private fun repository(
		credentials: JiraCredentials = JiraCredentials.PersonalAccessToken("token"),
		resolvedStatuses: List<String> = emptyList(),
	) = JiraRepository(URI.create(jira.url), credentials, resolvedStatuses)

	private fun Map<JiraUser?, Set<Issue>>.keysByUser() =
		mapValues { (_, issues) -> issues.map { it.key }.toSet() }

	@Test
	fun `without configured statuses issues in status category Done are resolved`() {
		jira.stubIssue("PRJ-1", statusName = "Closed", statusCategory = StatusCategory.DONE)
		jira.stubIssue("PRJ-2", statusName = "In Progress", statusCategory = StatusCategory.IN_PROGRESS)
		jira.stubIssue("PRJ-3", statusName = "Open", statusCategory = StatusCategory.TO_DO)

		val result = repository().getUsersForTodo(keys("PRJ-1", "PRJ-2", "PRJ-3"))

		assertThat(result.keysByUser()).isEqualTo(mapOf(JiraUser("Rita Reporter") to setOf("PRJ-1")))
	}

	@Test
	fun `with configured statuses only issues in those statuses are resolved regardless of category`() {
		jira.stubIssue("PRJ-1", statusName = "Closed", statusCategory = StatusCategory.DONE)
		jira.stubIssue("PRJ-2", statusName = "Rejected", statusCategory = StatusCategory.DONE)
		jira.stubIssue("PRJ-3", statusName = "Deployed", statusCategory = StatusCategory.IN_PROGRESS)

		val result = repository(resolvedStatuses = listOf("Rejected", "Deployed"))
			.getUsersForTodo(keys("PRJ-1", "PRJ-2", "PRJ-3"))

		assertThat(result.keysByUser())
			.isEqualTo(mapOf(JiraUser("Rita Reporter") to setOf("PRJ-2", "PRJ-3")))
	}

	@Test
	fun `issues are grouped by owner and fall back to reporter`() {
		jira.stubIssue("PRJ-1", owner = Owner.User("Olga Owner"), reporter = "Rita Reporter")
		jira.stubIssue("PRJ-2", owner = Owner.User("Olga Owner"), reporter = null)
		jira.stubIssue("PRJ-3", owner = Owner.Absent, reporter = "Rita Reporter")
		jira.stubIssue("PRJ-4", owner = Owner.Empty, reporter = "Rita Reporter")

		val result = repository().getUsersForTodo(keys("PRJ-1", "PRJ-2", "PRJ-3", "PRJ-4"))

		assertThat(result.keysByUser()).isEqualTo(
			mapOf(
				JiraUser("Olga Owner") to setOf("PRJ-1", "PRJ-2"),
				JiraUser("Rita Reporter") to setOf("PRJ-3", "PRJ-4"),
			),
		)
	}

	@Test
	fun `issues without owner and reporter are grouped under null`() {
		jira.stubIssue("PRJ-1", owner = Owner.Absent, reporter = null)

		val result = repository().getUsersForTodo(keys("PRJ-1"))

		assertThat(result.keysByUser()).isEqualTo(mapOf(null to setOf("PRJ-1")))
	}

	@Test
	fun `no issues yield an empty result`() {
		assertThat(repository().getUsersForTodo(emptySet())).isEmpty()
	}

	@Test
	fun `personal access token is sent as bearer token`() {
		jira.stubIssue("PRJ-1")

		repository(JiraCredentials.PersonalAccessToken("my-token")).getUsersForTodo(keys("PRJ-1"))

		jira.server.verify(
			getRequestedFor(urlPathEqualTo("/rest/api/latest/issue/PRJ-1"))
				.withHeader("Authorization", equalTo("Bearer my-token")),
		)
	}

	@Test
	fun `username and password are sent as basic authentication`() {
		jira.stubIssue("PRJ-1")

		repository(JiraCredentials.UsernamePassword("user", "secret")).getUsersForTodo(keys("PRJ-1"))

		val expected = "Basic " + Base64.getEncoder().encodeToString("user:secret".toByteArray())
		jira.server.verify(
			getRequestedFor(urlPathEqualTo("/rest/api/latest/issue/PRJ-1"))
				.withHeader("Authorization", equalTo(expected)),
		)
	}

	private fun keys(vararg keys: String): Set<JiraIssueKey> = keys.map(::JiraIssueKey).toSet()
}
