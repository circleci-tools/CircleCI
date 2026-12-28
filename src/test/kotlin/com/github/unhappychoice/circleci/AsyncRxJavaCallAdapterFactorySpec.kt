package com.github.unhappychoice.circleci

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.SerialDisposable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.spekframework.spek2.Spek
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.http.GET
import java.io.IOException
import java.util.concurrent.TimeUnit.SECONDS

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

  test("restores the enclosing admission after request preparation fails") {
    withSerialIo { io ->
      val enclosing = SerialDisposable()
      val service = retrofit.newBuilder().callFactory {
        assertNotSame(enclosing, checkNotNull(pendingAdmission.get()))
        throw IOException("Request creation failed")
      }.build().create(AsyncAdapterTestService::class.java)

      io.scheduleDirect { pendingAdmission.set(enclosing) }
      service.completableCall().test().awaitDone(5, SECONDS).assertFailure(IOException::class.java)
      Single.fromCallable { checkNotNull(pendingAdmission.get()) }.subscribeOn(io)
        .test().awaitDone(5, SECONDS).assertResult(enclosing)
    }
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
  fun completableCall(): Completable

  @GET("user")
  fun singleCall(): Single<Void>
}
