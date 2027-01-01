package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.ProjectBranches
import com.google.gson.JsonSyntaxException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.spekframework.spek2.Spek

object InsightsBranchesHttpSpec : Spek({
    test("preserves null identifiers and the branch list") {
        decodeInsightsBranches(
            """{"org_id":null,"project_id":null,"branches":["main","feature/example"]}"""
        ).assertResult(ProjectBranches(null, null, listOf("main", "feature/example")))
    }

    test("preserves populated identifiers and the branch list") {
        decodeInsightsBranches(
            """{"org_id":"example-org","project_id":"example-project","branches":["main"]}"""
        ).assertResult(ProjectBranches("example-org", "example-project", listOf("main")))
    }

    test("preserves an empty branch list") {
        decodeInsightsBranches("""{"branches":[]}""")
            .assertResult(ProjectBranches(null, null, emptyList()))
    }

    listOf(
        "null",
        "[]",
        """{"org_id":null,"project_id":null}""",
        """{"branches":null}""",
        """{"branches":"main"}""",
        """{"branches":{}}""",
        """{"branches":["main",null]}""",
        """{"branches":[42]}""",
        """{"branches":[true]}""",
        """{"branches":[{}]}""",
        """{"branches":[[]]}"""
    ).forEach { body ->
        test("rejects malformed branches in $body") {
            decodeInsightsBranches(body).assertFailure(JsonSyntaxException::class.java)
        }
    }
})

private fun decodeInsightsBranches(body: String) = MockWebServer().use { server ->
    server.start()
    server.enqueue(MockResponse(body = body))
    CircleCIAPIClient("test-token", server.url("/api/").toString()).clientV2()
        .getAllInsightsBranches("gh/example/project")
        .test()
}
