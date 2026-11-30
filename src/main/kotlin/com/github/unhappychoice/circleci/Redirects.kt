package com.github.unhappychoice.circleci

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.net.ProtocolException

internal fun Interceptor.Chain.followRedirects(
  limitMessage: String,
  redirectRequest: (Request, Response) -> Request = { request, _ -> request },
  exchange: (Request) -> Response = ::proceed,
  followUp: (Request, Response, HttpUrl?) -> Request?,
): Response {
  var request = request()
  var redirects = 0
  while (true) {
    val response = exchange(request)
    if (!response.isRedirect) return response
    val next = try {
      val previous = redirectRequest(request, response)
      val target = response.header("Location")?.let(previous.url::resolve)
      followUp(previous, response, target)
    } catch (failure: Throwable) {
      response.use { throw failure }
    } ?: return response
    response.use {
      if (redirects == MAX_REDIRECTS) throw ProtocolException(limitMessage)
    }
    redirects++
    request = next
  }
}

private const val MAX_REDIRECTS = 20
