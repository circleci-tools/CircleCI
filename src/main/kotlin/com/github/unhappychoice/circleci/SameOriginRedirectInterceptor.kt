package com.github.unhappychoice.circleci

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

internal object SameOriginRedirectInterceptor : Interceptor {
  override fun intercept(chain: Interceptor.Chain): Response = chain.followRedirects(
    "Too many redirects",
    redirectRequest = { request, response ->
      val sent = response.request
      // OkHttp only decompresses gzip transparently when it adds Accept-Encoding itself.
      if (request.header("Accept-Encoding") == null && sent.header("Accept-Encoding") == "gzip") {
        sent.newBuilder().removeHeader("Accept-Encoding").build()
      } else {
        sent
      }
    },
    followUp = ::followUp,
  )

  private fun followUp(request: Request, response: Response, target: HttpUrl?): Request? {
    val url = request.url
    if (target == null) return null
    if (!url.isHttps || !target.isHttps || target.host != url.host || target.port != url.port) return null

    val builder = request.newBuilder().url(target)
    val body = request.body
    if (response.code == 307 || response.code == 308 || request.method == "PROPFIND") {
      if (body?.isOneShot() == true || body?.isDuplex() == true) return null
    } else if (request.method != "GET" && request.method != "HEAD") {
      builder.method("GET", null)
        .removeHeader("Transfer-Encoding")
        .removeHeader("Content-Length")
        .removeHeader("Content-Type")
    }
    return builder.build()
  }
}
