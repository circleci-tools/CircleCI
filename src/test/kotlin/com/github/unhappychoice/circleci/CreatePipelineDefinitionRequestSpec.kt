package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.request.CreatePipelineDefinitionRequest.ConfigSource
import com.github.unhappychoice.circleci.v2.request.PipelineDefinitionRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object CreatePipelineDefinitionRequestSpec : Spek({
    listOf("github_app", "github_server").forEach { provider ->
        test("rejects a $provider config source without a repository at construction") {
            assertThrows(IllegalArgumentException::class.java) {
                ConfigSource(provider, ".circleci/config.yml")
            }
        }
    }

    test("rejects a CircleCI-managed config source with a repository at construction") {
        assertThrows(IllegalArgumentException::class.java) {
            ConfigSource("circleci", ".circleci/config.yml", PipelineDefinitionRepository("repo-id"))
        }
    }

    test("preserves the repository for a provider without a repository rule") {
        val repository = PipelineDefinitionRepository("repo-id")
        val source = ConfigSource("other_provider", ".circleci/config.yml", repository)
        assertEquals(repository, source.repo)
    }
})
