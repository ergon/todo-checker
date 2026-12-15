package ch.ergon.todochecker

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

class TodoScannerTest {
	@TempDir
	lateinit var dir: Path

	private fun file(relativePath: String, content: String): Path =
		dir.resolve(relativePath).createParentDirectories().apply { writeText(content) }

	private fun scan(
		exclusions: List<String> = emptyList(),
		inclusions: List<String> = emptyList(),
		jiraProject: String = "PRJ",
		todoRegex: String? = null,
	): Map<JiraIssueKey, Set<Path>> =
		todoScannerFor(dir, exclusions, inclusions, jiraProject, todoRegex).scan()

	private fun result(vararg entries: Pair<String, Set<String>>): Map<JiraIssueKey, Set<Path>> =
		entries.associate { (key, paths) -> JiraIssueKey(key) to paths.map { Path.of(it) }.toSet() }

	@Test
	fun `finds TODO and FIXME markers case insensitively`() {
		file(
			"notes.txt",
			"""
			// TODO PRJ-1 upper case
			// todo PRJ-2 lower case
			// FIXME PRJ-3
			// Fixme	PRJ-4 tab separated
			""".trimIndent(),
		)

		assertThat(scan()).isEqualTo(
			result(
				"PRJ-1" to setOf("notes.txt"),
				"PRJ-2" to setOf("notes.txt"),
				"PRJ-3" to setOf("notes.txt"),
				"PRJ-4" to setOf("notes.txt"),
			),
		)
	}

	@Test
	fun `ignores markers of other projects and malformed markers`() {
		file(
			"notes.txt",
			"""
			// TODO OTHER-1
			// TODO PRJ-
			// TODO: PRJ-2
			// TODOPRJ-3
			// see PRJ-4
			""".trimIndent(),
		)

		assertThat(scan()).isEmpty()
	}

	@Test
	fun `finds several markers on one line and the same issue in several files`() {
		file("a.txt", "// TODO PRJ-1 and FIXME PRJ-2")
		file("sub/dir/b.txt", "// TODO PRJ-1\n// TODO PRJ-1 again")

		assertThat(scan()).isEqualTo(
			result(
				"PRJ-1" to setOf("a.txt", "sub/dir/b.txt"),
				"PRJ-2" to setOf("a.txt"),
			),
		)
	}

	@Test
	fun `returns empty result for directory without markers`() {
		file("a.txt", "nothing to see here")

		assertThat(scan()).isEmpty()
	}

	@Test
	fun `excluded files are not scanned`() {
		file("a.txt", "// TODO PRJ-1")
		file("generated/b.txt", "// TODO PRJ-2")
		file("sub/generated/c.txt", "// TODO PRJ-3")

		assertThat(scan(exclusions = listOf("generated/**", "**/generated/**")))
			.isEqualTo(result("PRJ-1" to setOf("a.txt")))
	}

	@Test
	fun `exclusions take precedence over inclusions`() {
		file("a.kt", "// TODO PRJ-1")
		file("generated/b.kt", "// TODO PRJ-2")

		assertThat(scan(exclusions = listOf("generated/**"), inclusions = listOf("**.kt")))
			.isEqualTo(result("PRJ-1" to setOf("a.kt")))
	}

	@Test
	fun `files without text content type are skipped unless included`() {
		// image/png on every platform, so the content type probe rejects it
		file("image.png", "// TODO PRJ-1")

		assertThat(scan()).isEmpty()
		assertThat(scan(inclusions = listOf("**.png"))).isEqualTo(result("PRJ-1" to setOf("image.png")))
	}

	@Test
	fun `files with invalid UTF-8 content do not break the scan`() {
		file("a.txt", "// TODO PRJ-1")
		dir.resolve("broken.txt").writeBytes(byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte()))

		assertThat(scan()).isEqualTo(result("PRJ-1" to setOf("a.txt")))
	}

	@Test
	@Disabled("Bug: files are read as UTF-8 only; a MalformedInputException makes the scanner skip the whole file")
	fun `markers in ISO-8859-1 encoded files are found`() {
		dir.resolve("legacy.txt").writeBytes("// TODO PRJ-1 Grüsse".toByteArray(Charsets.ISO_8859_1))

		assertThat(scan()).isEqualTo(result("PRJ-1" to setOf("legacy.txt")))
	}

	@Test
	fun `source files are scanned when matched by an inclusion glob`() {
		// Without inclusions, whether e.g. .kt files are scanned depends on the content types the OS knows.
		file("Main.kt", "// TODO PRJ-1")
		file("build.gradle.kts", "// TODO PRJ-2")

		assertThat(scan(inclusions = listOf("**.kt", "**.kts"))).isEqualTo(
			result(
				"PRJ-1" to setOf("Main.kt"),
				"PRJ-2" to setOf("build.gradle.kts"),
			),
		)
	}

	@Test
	fun `custom regex uses the ticket group`() {
		file("a.txt", "// @Ticket(PRJ-1)\n// TODO PRJ-2\n// @Ticket(OTHER-3)")

		assertThat(scan(todoRegex = """@Ticket\((?<ticket>[A-Z]+-\d+)\)"""))
			.isEqualTo(result("PRJ-1" to setOf("a.txt"), "OTHER-3" to setOf("a.txt")))
	}

	@Test
	fun `directories and empty files are handled`() {
		Files.createDirectories(dir.resolve("empty/dir"))
		file("empty.txt", "")

		assertThat(scan()).isEmpty()
	}
}
