import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
	`java-gradle-plugin`
	alias(libs.plugins.detekt)
	alias(libs.plugins.kotlin.jvm)
	alias(libs.plugins.spotless)
	alias(libs.plugins.plugin.publish)
}

group = "ch.ergon.todochecker"

gradlePlugin {
	website = "https://github.com/ergon/todo-checker"
	vcsUrl = "https://github.com/ergon/todo-checker"
	plugins {
		create("todoChecker") {
			id = "ch.ergon.todochecker"
			implementationClass = "ch.ergon.todochecker.TodoCheckerPlugin"
			displayName = "ToDo Checker Plug-In for JIRA"
			description = "The Plug-In checks the source code for dangling TODO/FIXME-comments that refer to resolved JIRA tickets."
			tags = listOf("kotlin", "java", "jira", "todo", "fixme")
		}
	}
}

dependencies {
	compileOnly(libs.jira.rest.java.client)
}

testing {
	suites {
		withType<JvmTestSuite>().configureEach {
			useJUnitJupiter(libs.versions.junit)
			sources {
				// Helpers shared by unit and functional tests (e.g. the Jira WireMock stubs).
				kotlin.srcDir("src/testCommon/kotlin")
			}
			dependencies {
				implementation(libs.assertj)
				implementation(libs.wiremock)
			}
		}

		val test by getting(JvmTestSuite::class) {
			dependencies {
				// The Jira client is compileOnly for the plugin, but unit tests call it directly.
				implementation(libs.jira.rest.java.client)
				implementation(libs.fugue)
				implementation(libs.mockk)
			}
			targets.configureEach {
				testTask.configure {
					// MockK attaches a Java agent at runtime, which the JDK otherwise warns about.
					jvmArgs("-XX:+EnableDynamicAgentLoading")
				}
			}
		}

		val functionalTest by registering(JvmTestSuite::class) {
			// Puts the plugin under test on the TestKit classpath (GradleRunner.withPluginClasspath()).
			gradlePlugin.testSourceSets(sources)
			targets.configureEach {
				testTask.configure {
					shouldRunAfter(test)
					// The plugin hardcodes the Jira client version of the "jira" configuration; it must match the catalog.
					systemProperty("jiraRestJavaClientVersion", libs.versions.jira.rest.java.client.get())
					systemProperty("fugueVersion", libs.versions.fugue.get())
				}
			}
		}
	}
}

tasks.named("check") {
	dependsOn(testing.suites.named("functionalTest"))
}

dependencyLocking {
	lockAllConfigurations()
}

kotlin {
	jvmToolchain(21)
}

tasks.withType<KotlinJvmCompile> {
	compilerOptions {
		allWarningsAsErrors.set(true)
	}
}

java {
	consistentResolution {
		useCompileClasspathVersions()
	}
}

detekt {
	buildUponDefaultConfig = true
	config.from("config/detekt/detekt.yml")
	source.from("src/functionalTest/kotlin", "src/testCommon/kotlin")
}

spotless {
	kotlin {
		ktlint()
	}
}

tasks.register("resolveAndLockAll") {
	doFirst {
		require(gradle.startParameter.isWriteDependencyLocks)
	}

	doLast {
		configurations.filter { it.isCanBeResolved }.forEach { it.resolve() }
	}
}
