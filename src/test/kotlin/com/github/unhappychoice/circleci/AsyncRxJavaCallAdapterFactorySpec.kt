package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Single
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.http.GET

object AsyncRxJavaCallAdapterFactorySpec : Spek({
  val factory = AsyncRxJavaCallAdapterFactory(maxPendingCalls = 0)
  val retrofit = Retrofit.Builder()
    .baseUrl("http://localhost/")
    .addCallAdapterFactory(factory)
    .build()

  test("leaves plain Retrofit calls for the next adapter") {
    val returnType = AsyncAdapterTestService::class.java.getMethod("plainCall").genericReturnType

    assertNull(factory.get(returnType, emptyArray(), retrofit))
  }

  test("rejects RxJava return types without scheduled notifications") {
    val service = retrofit.create(AsyncAdapterTestService::class.java)

    val error = assertThrows(IllegalStateException::class.java) { service.singleCall() }

    assertEquals("Unsupported async RxJava return type", error.message)
  }
})

private interface AsyncAdapterTestService {
  @GET("user")
  fun plainCall(): Call<Void>

  @GET("user")
  fun singleCall(): Single<Void>
}
