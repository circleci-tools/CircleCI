package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v3.response.ProjectListResponse
import com.github.unhappychoice.circleci.v3.response.ResponseAdapterFactory
import com.github.unhappychoice.circleci.v3.response.RunListResponse
import com.github.unhappychoice.circleci.v3.response.RunResponse
import com.github.unhappychoice.circleci.v3.response.TriggerRunResponse
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek

object ResponseAdapterFactorySpec : Spek({
    val gson = Gson()

    test("leaves run detail references to Gson") {
        assertNull(ResponseAdapterFactory().create(gson, TypeToken.get(RunResponse.References::class.java)))
    }

    test("skips unknown fields before run data and the run ID") {
        val json = """{"meta":{"ids":[1]},"data":{"attributes":{"id":"ignored"},"id":"run"}}"""
        assertEquals(TriggerRunResponse.Data("run"), gson.fromJson(json, TriggerRunResponse::class.java).data)
    }

    test("skips event and project metadata before the triggered run's project ID") {
        val json = """
            {"data":{"id":"run","references":{
              "event":{"id":"event"},
              "project":{"attributes":{"id":"ignored"},"id":"project"}
            }}}
        """
        val run = gson.fromJson(json, TriggerRunResponse::class.java)
        assertEquals("project", run.data.references?.project?.id)
    }

    test("reads a run ID after unknown fields and nullable references") {
        val json = """
            {"attributes":{"phase":"queued","number":1,"created_at":"2025-01-02T03:04:05Z"},
             "extra":[{"id":"ignored"}],"references":null,"id":"run"}
        """
        val run = gson.fromJson(json, RunListResponse.RunSummary::class.java)
        assertEquals("run", run.id)
        assertNull(run.references)
        assertEquals(run, gson.fromJson(gson.toJson(run), RunListResponse.RunSummary::class.java))
    }

    test("skips unknown project and attribute fields without losing subsequent values") {
        val json = """
            {"meta":[{"id":"ignored"}],"id":"project",
             "attributes":{"name":"app","extra":{"is_followed":false},"is_followed":true},
             "references":{"org":{"id":"org","attributes":{"name":"team"}}}}
        """
        val project = gson.fromJson(json, ProjectListResponse.ProjectSummary::class.java)
        assertEquals("project", project.id)
        assertEquals(ProjectListResponse.Attributes("app", true), project.attributes)
        assertEquals("org", project.references.org.id)
    }

    val attributes = """"attributes":{"name":"app","is_followed":true}"""
    val references = """"references":{"org":{"id":"org","attributes":{"name":"team"}}}"""
    listOf(
        "project ID" to """{$attributes,$references}""",
        "attributes" to """{"id":"project",$references}""",
        "project name" to """{"id":"project","attributes":{"is_followed":true},$references}""",
        "references" to """{"id":"project",$attributes}"""
    ).forEach { (field, json) ->
        test("rejects a project missing $field") {
            assertThrows(JsonSyntaxException::class.java) {
                gson.fromJson(json, ProjectListResponse.ProjectSummary::class.java)
            }
        }
    }

    listOf(
        TriggerRunResponse::class.java to """{"data":{"id":"run"}}""",
        TriggerRunResponse::class.java to """{"data":{"id":"run","references":{"project":{"id":"project"}}}}""",
        RunListResponse.References::class.java to """
            {"project":{"id":"project"},"event":{"attributes":{"vcs":{"tag":"v1"}}}}
        """,
        ProjectListResponse.ProjectSummary::class.java to """
            {"id":"project","attributes":{"name":"app","is_followed":false},
             "references":{"org":{"id":"org","attributes":{"name":"team"}}}}
        """
    ).forEach { (type, json) ->
        test("round trips ${type.simpleName} with $json") {
            assertEquals(JsonParser.parseString(json), gson.toJsonTree(gson.fromJson(json, type)))
        }
    }
})
