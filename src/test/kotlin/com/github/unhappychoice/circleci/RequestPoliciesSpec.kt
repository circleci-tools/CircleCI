package com.github.unhappychoice.circleci

import okhttp3.ResponseBody
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import retrofit2.Call
import retrofit2.Invocation
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

object RequestPoliciesSpec : Spek({
    val client = CircleCIAPIClient("test-token")

    test("an inherited sensitive endpoint omits its invocation regardless of its name") {
        val service = client.retrofitV1("https://localhost/").create(PolicyService::class.java)

        assertNull(service.storeKey("secret").request().tag(Invocation::class.java))
    }

    test("a workflow deadline matches only a marked lookup with the polled ID") {
        val service = client.retrofitV2("https://localhost/").create(PolicyService::class.java)
        val condition = PollStopCondition({ true }, "polled")

        assertTrue(condition.matches(service.lookup("polled").request()))
        assertFalse(condition.matches(service.lookup("independent").request()))
        assertFalse(condition.matches(service.getWorkflowById("polled").request()))
    }
})

private interface SensitiveService {
    @OmitInvocation
    @FormUrlEncoded
    @POST("key")
    fun storeKey(@Field("key") key: String): Call<ResponseBody>
}

private interface PolicyService : SensitiveService {
    @WorkflowLookup
    @GET("workflow/{id}")
    fun lookup(@Path("id") id: String): Call<ResponseBody>

    @GET("workflow/{id}")
    fun getWorkflowById(@Path("id") id: String): Call<ResponseBody>
}
