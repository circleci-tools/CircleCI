package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v1.response.FollowProjectResponse
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.spekframework.spek2.Spek

object FollowProjectResponseSpec : Spek({
    test("preserves the follow result when no first build exists") {
        val response = FollowProjectResponse(followed = false, firstBuild = null)

        assertFalse(response.followed)
        assertNull(response.firstBuild)
    }
})
