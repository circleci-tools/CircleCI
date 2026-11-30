package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Single
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.spekframework.spek2.Spek
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.http.GET

object AsyncCallAdapterFactorySpec : Spek({
    test("lets Retrofit handle return types outside the RxJava adapter") {
        withAdapterService { service ->
            val response = service.getCall().execute()
            assertEquals("response", response.body()?.use { it.string() })
        }
    }

    test("preserves Single responses without marking them as direct await sources") {
        withAdapterService { service ->
            val single = service.getSingle()
            assertFalse(single is AsyncCallSource)
            single.map { body -> body.use { it.string() } }
                .test()
                .awaitDone(5, TimeUnit.SECONDS)
                .assertResult("response")
        }
    }
})

private interface AdapterService {
    @GET("response")
    fun getCall(): Call<ResponseBody>

    @GET("response")
    fun getSingle(): Single<ResponseBody>
}

private fun withAdapterService(test: (AdapterService) -> Unit) {
    MockWebServer().use { server ->
        server.start()
        server.enqueue(MockResponse(body = "response"))
        val service = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addCallAdapterFactory(AsyncCallAdapterFactory)
            .build()
            .create(AdapterService::class.java)
        test(service)
    }
}
