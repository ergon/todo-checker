package ch.ergon.todochecker

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig

/**
 * Jira status categories as returned by the Jira REST API.
 */
internal enum class StatusCategory(val key: String, val displayName: String, val colorName: String) {
	TO_DO("new", "To Do", "blue-gray"),
	IN_PROGRESS("indeterminate", "In Progress", "yellow"),
	DONE("done", "Done", "green"),
}

/**
 * Value of the custom "Owner" field of a stubbed issue.
 */
internal sealed interface Owner {
	/** The issue has no "Owner" field at all. */
	data object Absent : Owner

	/** The issue has an "Owner" field whose value is JSON null. */
	data object Empty : Owner

	data class User(val displayName: String) : Owner
}

/**
 * A fake Jira server serving issues in the format of the Jira REST API v2, which is what
 * jira-rest-java-client expects.
 */
internal class JiraStub : AutoCloseable {
	val server = WireMockServer(wireMockConfig().dynamicPort()).apply { start() }

	val url: String
		get() = server.baseUrl()

	fun stubIssue(
		key: String,
		statusName: String = "Done",
		statusCategory: StatusCategory = StatusCategory.DONE,
		owner: Owner = Owner.Absent,
		reporter: String? = "Rita Reporter",
	) {
		server.stubFor(
			get(urlPathEqualTo("/rest/api/latest/issue/$key"))
				.willReturn(
					aResponse()
						.withStatus(200)
						.withHeader("Content-Type", "application/json")
						.withBody(issueJson(key, statusName, statusCategory, owner, reporter)),
				),
		)
	}

	fun stubError(key: String, status: Int) {
		server.stubFor(
			get(urlPathEqualTo("/rest/api/latest/issue/$key"))
				.willReturn(aResponse().withStatus(status)),
		)
	}

	override fun close() {
		server.stop()
	}

	private fun issueJson(
		key: String,
		statusName: String,
		statusCategory: StatusCategory,
		owner: Owner,
		reporter: String?,
	): String {
		val ownerField = when (owner) {
			Owner.Absent -> ""
			Owner.Empty -> """"$OWNER_FIELD_ID": null,"""
			is Owner.User -> """"$OWNER_FIELD_ID": ${userJson(owner.displayName)},"""
		}
		val reporterField = reporter?.let { """"reporter": ${userJson(it)},""" } ?: ""
		return """
			{
				"expand": "names,schema,transitions",
				"id": "${key.hashCode().toLong() and Int.MAX_VALUE.toLong()}",
				"self": "$url/rest/api/2/issue/$key",
				"key": "$key",
				"names": {
					"summary": "Summary",
					"$OWNER_FIELD_ID": "Owner"
				},
				"schema": {},
				"fields": {
					$ownerField
					$reporterField
					"summary": "Summary of $key",
					"issuetype": {
						"self": "$url/rest/api/2/issuetype/1",
						"id": "1",
						"name": "Task",
						"subtask": false
					},
					"project": {
						"self": "$url/rest/api/2/project/10000",
						"id": "10000",
						"key": "${key.substringBefore('-')}",
						"name": "Test Project"
					},
					"status": {
						"self": "$url/rest/api/2/status/1",
						"id": "1",
						"name": "$statusName",
						"description": "",
						"iconUrl": "$url/images/status.png",
						"statusCategory": {
							"self": "$url/rest/api/2/statuscategory/1",
							"id": 1,
							"key": "${statusCategory.key}",
							"name": "${statusCategory.displayName}",
							"colorName": "${statusCategory.colorName}"
						}
					},
					"created": "2024-01-01T10:00:00.000+0100",
					"updated": "2024-01-02T10:00:00.000+0100"
				}
			}
		""".trimIndent()
	}

	private fun userJson(displayName: String): String =
		"""
			{
				"self": "$url/rest/api/2/user?username=${displayName.replace(' ', '.')}",
				"name": "${displayName.replace(' ', '.')}",
				"displayName": "$displayName",
				"active": true,
				"avatarUrls": {
					"48x48": "$url/secure/useravatar?avatarId=1"
				}
			}
		""".trimIndent()

	private companion object {
		const val OWNER_FIELD_ID = "customfield_10100"
	}
}
