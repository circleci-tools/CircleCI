package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact
import com.github.unhappychoice.circleci.v2.response.PipelineValues
import com.github.unhappychoice.circleci.v2.response.PipelineValuesAdapter
import com.google.gson.FieldNamingPolicy
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.SerialDisposable
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.apache.commons.codec.binary.Base64
import retrofit2.Invocation
import retrofit2.Retrofit
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import java.time.Duration
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit.MILLISECONDS

class CircleCIAPIClient private constructor(
  val token: String,
  private val baseUrl: String,
  private val asynchronous: Boolean,
  baseTransport: OkHttpClient? = null,
  private val allowCloudArtifactHosts: Boolean = true,
  private val artifactDownloadTimeout: Duration = DEFAULT_ARTIFACT_DOWNLOAD_TIMEOUT,
  privateArtifactOrigins: Set<String> = emptySet(),
  private val maxPendingCalls: Int = DEFAULT_MAX_PENDING_CALLS,
) {
  constructor(token: String) : this(token, BASE_URL)

  constructor(token: String, artifactDownloadTimeout: Duration) :
    this(token, BASE_URL, asynchronous = false, artifactDownloadTimeout = artifactDownloadTimeout)

  constructor(
    token: String,
    privateArtifactOrigins: Set<String>,
    artifactDownloadTimeout: Duration = DEFAULT_ARTIFACT_DOWNLOAD_TIMEOUT,
  ) : this(token, BASE_URL, false, artifactDownloadTimeout = artifactDownloadTimeout,
    privateArtifactOrigins = privateArtifactOrigins)

  init {
    require(maxPendingCalls >= 0) { "maxPendingCalls must be non-negative" }
    val maxTimeoutMillis = Int.MAX_VALUE.toLong()
    // OkHttp truncates to whole milliseconds. Comparing durations also avoids overflow.
    require(artifactDownloadTimeout >= Duration.ofMillis(1) &&
      artifactDownloadTimeout < Duration.ofMillis(maxTimeoutMillis + 1)
    ) {
      "Artifact download timeout must be between 1 and $maxTimeoutMillis ms after truncation to whole milliseconds"
    }
  }

  private val allowedArtifactOrigins = privateArtifactOrigins.map { httpsOrigin(it, "Private artifact destination").toHttpUrl() }

  internal constructor(token: String, baseUrl: String) :
    this(token, baseUrl, asynchronous = false)

  internal constructor(
    token: String,
    baseUrl: String,
    transport: OkHttpClient,
    artifactDownloadTimeout: Duration = DEFAULT_ARTIFACT_DOWNLOAD_TIMEOUT,
    privateArtifactOrigins: Set<String> = emptySet(),
  ) : this(token, baseUrl, false, transport, artifactDownloadTimeout = artifactDownloadTimeout,
    privateArtifactOrigins = privateArtifactOrigins)

  companion object {
    private const val DEFAULT_MAX_PENDING_CALLS = 256
    private const val BASE_URL = "https://circleci.com/api/"
    private const val DEFAULT_API_CALL_TIMEOUT_MILLIS = 30_000L
    private const val MAX_ERROR_BODY_BYTES = 64 * 1024L

    fun async(token: String): CircleCIAPIClient = async(token, BASE_URL)

    fun async(
      token: String,
      maxPendingCalls: Int,
      artifactDownloadTimeout: Duration = DEFAULT_ARTIFACT_DOWNLOAD_TIMEOUT,
      privateArtifactOrigins: Set<String> = emptySet(),
    ): CircleCIAPIClient =
      CircleCIAPIClient(token, BASE_URL, asynchronous = true,
        artifactDownloadTimeout = artifactDownloadTimeout, privateArtifactOrigins = privateArtifactOrigins,
        maxPendingCalls = maxPendingCalls)

    fun async(token: String, artifactDownloadTimeout: Duration): CircleCIAPIClient =
      CircleCIAPIClient(token, BASE_URL, asynchronous = true, artifactDownloadTimeout = artifactDownloadTimeout)

    /** Creates a synchronous client for an HTTPS CircleCI Server origin that also streams artifacts. */
    fun server(token: String, instanceUrl: String): CircleCIServerClient =
      server(token, instanceUrl, asynchronous = false)

    fun server(token: String, instanceUrl: String, artifactDownloadTimeout: Duration): CircleCIServerClient =
      server(token, instanceUrl, asynchronous = false, artifactDownloadTimeout = artifactDownloadTimeout)

    /** Creates an asynchronous client for an HTTPS CircleCI Server origin that also streams artifacts. */
    fun serverAsync(token: String, instanceUrl: String): CircleCIServerClient =
      server(token, instanceUrl, asynchronous = true)

    fun serverAsync(
      token: String,
      instanceUrl: String,
      maxPendingCalls: Int,
      artifactDownloadTimeout: Duration = DEFAULT_ARTIFACT_DOWNLOAD_TIMEOUT,
      privateArtifactOrigins: Set<String> = emptySet(),
    ): CircleCIServerClient =
      server(token, instanceUrl, asynchronous = true,
        artifactDownloadTimeout = artifactDownloadTimeout, privateArtifactOrigins = privateArtifactOrigins,
        maxPendingCalls = maxPendingCalls)

    fun serverAsync(token: String, instanceUrl: String, artifactDownloadTimeout: Duration): CircleCIServerClient =
      server(token, instanceUrl, asynchronous = true, artifactDownloadTimeout = artifactDownloadTimeout)

    fun async(
      token: String,
      privateArtifactOrigins: Set<String>,
      artifactDownloadTimeout: Duration = DEFAULT_ARTIFACT_DOWNLOAD_TIMEOUT,
    ): CircleCIAPIClient =
      CircleCIAPIClient(token, BASE_URL, true, artifactDownloadTimeout = artifactDownloadTimeout,
        privateArtifactOrigins = privateArtifactOrigins)

    fun server(
      token: String,
      instanceUrl: String,
      privateArtifactOrigins: Set<String>,
      artifactDownloadTimeout: Duration = DEFAULT_ARTIFACT_DOWNLOAD_TIMEOUT,
    ): CircleCIServerClient =
      server(token, instanceUrl, asynchronous = false, artifactDownloadTimeout = artifactDownloadTimeout,
        privateArtifactOrigins = privateArtifactOrigins)

    fun serverAsync(
      token: String,
      instanceUrl: String,
      privateArtifactOrigins: Set<String>,
      artifactDownloadTimeout: Duration = DEFAULT_ARTIFACT_DOWNLOAD_TIMEOUT,
    ): CircleCIServerClient =
      server(token, instanceUrl, asynchronous = true, artifactDownloadTimeout = artifactDownloadTimeout,
        privateArtifactOrigins = privateArtifactOrigins)

    internal fun async(
      token: String,
      baseUrl: String,
      transport: OkHttpClient? = null,
      privateArtifactOrigins: Set<String> = emptySet(),
      maxPendingCalls: Int = DEFAULT_MAX_PENDING_CALLS,
    ): CircleCIAPIClient =
      CircleCIAPIClient(token, baseUrl, asynchronous = true, baseTransport = transport,
        privateArtifactOrigins = privateArtifactOrigins, maxPendingCalls = maxPendingCalls)

    internal fun server(
      token: String,
      instanceUrl: String,
      asynchronous: Boolean,
      transport: OkHttpClient? = null,
      artifactDownloadTimeout: Duration = DEFAULT_ARTIFACT_DOWNLOAD_TIMEOUT,
      privateArtifactOrigins: Set<String> = emptySet(),
      maxPendingCalls: Int = DEFAULT_MAX_PENDING_CALLS,
    ): CircleCIServerClient {
      val baseUrl = httpsOrigin(instanceUrl, "CircleCI Server URL") + "api/"
      return CircleCIServerClientImpl(
        CircleCIAPIClient(
          token, baseUrl, asynchronous, transport,
          allowCloudArtifactHosts = false,
          artifactDownloadTimeout = artifactDownloadTimeout,
          privateArtifactOrigins = privateArtifactOrigins,
          maxPendingCalls = maxPendingCalls,
        )
      )
    }

    private fun httpsOrigin(url: String, label: String): String {
      val uri = try {
        URI(url)
      } catch (_: URISyntaxException) {
        throw IllegalArgumentException("$label must be an HTTPS origin")
      }
      require(uri.scheme.equals("https", ignoreCase = true) && uri.host != null &&
        (uri.port == -1 || uri.port in 1..65535) && uri.rawUserInfo == null &&
        uri.rawQuery == null && uri.rawFragment == null && uri.rawPath in listOf("", "/")) {
        "$label must be an HTTPS origin"
      }
      return "https://${uri.rawAuthority}/"
    }
  }

  @Deprecated("V1 API is deprecated. Use clientV2() instead", ReplaceWith("clientV2()"))
  fun client(): CircleCIAPIClientV1 = serviceV1
  @Deprecated("V1.1 API is deprecated. Use clientV2() instead", ReplaceWith("clientV2()"))
  fun clinet1_1(): CircleCIAPIClientV1_1 = serviceV1_1
  @Deprecated("V1.1 API is deprecated. Use clientV2() instead", ReplaceWith("clientV2()"))
  fun client1_1(): CircleCIAPIClientV1_1 = serviceV1_1
  fun clientV2(): CircleCIAPIClientV2 = serviceV2
  fun clientV3(): CircleCIAPIClientV3 = serviceV3

  /**
   * Consumes a V2 artifact with at most [ARTIFACT_DOWNLOAD_LIMIT] downloads, including [consume],
   * running at once. The shared queue holds up to [ARTIFACT_DOWNLOAD_PENDING_LIMIT] pending
   * top-level downloads. If the queue is full, the subscription receives a
   * [java.util.concurrent.RejectedExecutionException]. If rejection workers and their queue
   * are full, the subscribing thread may deliver the error inline. A rejection worker
   * that retries a download delivers any new queue rejection inline.
   * A download subscribed to directly from [consume] runs inline and uses an additional slot.
   * If all slots are busy, it receives a [java.util.concurrent.RejectedExecutionException].
   * The stream is valid only during [consume] and is closed before success or failure is
   * delivered on the RxJava I/O scheduler. Disposing a queued download frees its queue slot.
   * Disposing an active download cancels the call. The HTTP call timeout defaults to five
   * minutes and covers redirects and body reads after a download slot is acquired.
   */
  fun <T : Any> downloadArtifact(artifact: Artifact, consume: (InputStream) -> T): Single<T> =
    Single.defer { artifactDownloader.download(artifact, consume) }

  private val artifactDownloader by lazy {
    val apiUrl = baseUrl.toHttpUrl()
    val permittedOrigins = if (allowCloudArtifactHosts) allowedArtifactOrigins else allowedArtifactOrigins + apiUrl
    ArtifactDownloader(transport, apiUrl, headerToken(), allowCloudArtifactHosts, artifactDownloadTimeout, permittedOrigins)
  }

  private val asyncCalls by lazy { AsyncCallQueue(maxPendingCalls, baseTransport?.dispatcher) }
  private val transport by lazy {
    baseTransport ?: OkHttpClient.Builder().apply {
      if (asynchronous) dispatcher(asyncCalls.dispatcher)
    }.build()
  }
  private val callAdapterFactory = if (asynchronous) AsyncRxJavaCallAdapterFactory(maxPendingCalls)
    else RxJava3CallAdapterFactory.createSynchronous()

  private val serviceV1 by lazy {
    retrofitV1("${baseUrl}v1/").create(CircleCIAPIClientV1::class.java)
  }

  private val serviceV1_1 by lazy {
    client1_1("${baseUrl}v1.1/")
  }

  private val serviceV2 by lazy {
    clientV2("${baseUrl}v2/")
  }

  private val serviceV3 by lazy {
    val service = retrofitV3("${baseUrl}v3/").create(CircleCIAPIClientV3::class.java)
    if (asynchronous) AsyncV3Client(service) else SynchronousV3Client(service)
  }

  internal fun client1_1(baseUrl: String): CircleCIAPIClientV1_1 =
    retrofitV1(baseUrl).create(CircleCIAPIClientV1_1::class.java)

  internal fun clientV2(baseUrl: String): CircleCIAPIClientV2 {
    val service = retrofitV2(baseUrl).create(CircleCIAPIClientV2Service::class.java)
    return if (asynchronous) service else SynchronousV2Client(service)
  }

  internal val okHttpV1 by lazy {
    authenticatedClient("Authorization", "Basic ${encodedToken(headerToken())}")
  }
  internal val okHttpV2 by lazy {
    authenticatedClient(CIRCLE_TOKEN_HEADER, headerToken())
  }
  private val okHttpV3 by lazy {
    authenticatedClient("Authorization", "Bearer ${headerToken()}")
  }

  private fun headerToken(): String {
    require(token.all { it == '\t' || it in ' '..'~' }) {
      "CircleCI API token contains invalid header characters"
    }
    return token
  }

  private val apiDeadlineDns by lazy { DeadlineDns(transport.dns, apiDnsExecutor) }

  private fun authenticatedClient(header: String, value: String): OkHttpClient {
    val timeoutMillis = transport.callTimeoutMillis.takeIf { it > 0 }?.toLong() ?: DEFAULT_API_CALL_TIMEOUT_MILLIS
    return transport.newBuilder()
      .callTimeout(timeoutMillis, MILLISECONDS)
      .dns(apiDeadlineDns)
      .apply {
        interceptors().add(0, Interceptor { chain ->
          val pendingLookup = chain.call().pendingDnsLookup()
          apiDeadlineDns.withTimeout(timeoutMillis, pendingLookup) { deadline ->
            if (asynchronous) encodeRequestBody(chain, deadline) else chain.proceed(chain.request())
          }
        })
      }
      .followRedirects(false)
      .addInterceptor {
        val request = it.request().newBuilder()
          .addHeader("Content-Type", "application/json")
          .addHeader("Accept", "application/json")
          .addHeader(header, value)
          .build()
        val response = it.proceed(request).withoutRequestHeader(header)
        if (response.isSuccessful) response else response.use {
          val body = try {
            it.peekBody(MAX_ERROR_BODY_BYTES)
          } catch (_: IOException) {
            ByteArray(0).toResponseBody()
          }
          it.newBuilder().body(body).build()
        }
      }
      .addInterceptor(SameOriginRedirectInterceptor)
      .build()
  }

  private fun Call.pendingDnsLookup(): SerialDisposable {
    request().tag(SerialDisposable::class.java)?.let { return it }
    val pendingLookup = SerialDisposable()
    addEventListener(object : EventListener() {
      override fun canceled(call: Call) = pendingLookup.dispose()
    })
    // Cancellation may have raced with listener registration.
    if (isCanceled()) pendingLookup.dispose()
    return pendingLookup
  }

  private fun encodeRequestBody(chain: Interceptor.Chain, deadline: CallDeadline): Response {
    val request = chain.request()
    val body = request.body ?: return chain.proceed(request)
    if (body is FormBody) return chain.proceed(request)
    if (chain.call().isCanceled()) throw IOException("Canceled")

    // Buffer after admission so redirects can replay the body and the wire length stays known.
    val encoded = deadline.run(apiEncodingExecutor, "JSON encoding", "JSON encoder is busy", cancellationMessage = "Canceled") {
      try {
        val bytes = Buffer()
        body.writeTo(bytes)
        bytes.readByteString().toRequestBody(body.contentType())
      } catch (e: RuntimeException) {
        throw IOException("Failed to encode JSON request body", e)
      }
    }
    if (chain.call().isCanceled()) throw IOException("Canceled")
    return chain.proceed(request.newBuilder().method(request.method, encoded).build())
  }

  private fun encodedToken(token: String): String = String(Base64.encodeBase64("$token:".toByteArray()))

  internal fun retrofitV1(baseUrl: String): Retrofit = Retrofit.Builder()
    .callFactory(legacyApiCalls())
    .baseUrl(baseUrl)
    .addConverterFactory(converterV1())
    .addCallAdapterFactory(callAdapterFactory)
    .build()

  internal fun retrofitV2(baseUrl: String): Retrofit = Retrofit.Builder()
    .callFactory(apiCalls(okHttpV2))
    .baseUrl(baseUrl)
    .addConverterFactory(converterV2())
    .addCallAdapterFactory(callAdapterFactory)
    .build()

  private fun retrofitV3(baseUrl: String): Retrofit = Retrofit.Builder()
    .callFactory(apiCalls(okHttpV3))
    .baseUrl(baseUrl)
    .addConverterFactory(GsonConverterFactory.create().withAsyncStreaming())
    .addCallAdapterFactory(callAdapterFactory)
    .build()

  private fun apiCalls(client: OkHttpClient): Call.Factory =
    if (asynchronous) asyncCalls.callFactory(client) else client

  private fun legacyApiCalls(): Call.Factory {
    val delegate = apiCalls(okHttpV1)
    return Call.Factory { request ->
      val method = request.tag(Invocation::class.java)?.method()
      if (method?.name == "addHerokuKey" &&
        (method.declaringClass == CircleCIAPIClientV1::class.java || method.declaringClass == CircleCIAPIClientV1_1::class.java)
      ) {
        delegate.newCall(request.newBuilder().tag(Invocation::class.java, null).build())
      } else {
        delegate.newCall(request)
      }
    }
  }

  private fun converterV1() = GsonConverterFactory.create(
    GsonBuilder()
      .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
      .setDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX")
      .registerTypeAdapterFactory(StringMapAdapterFactory())
      .create()
  ).withAsyncStreaming()

  private fun converterV2() = GsonConverterFactory.create(
    GsonBuilder()
      .setDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSSSS'Z'")
      .registerTypeAdapter(PipelineValues::class.java, PipelineValuesAdapter().nullSafe())
      .registerTypeAdapterFactory(StringMapAdapterFactory())
      .registerTypeAdapter(
        OffsetDateTime::class.java,
        JsonDeserializer<OffsetDateTime> { json, _, _ -> OffsetDateTime.parse(json.asString) }
      )
      .create()
  ).withAsyncStreaming()

  private fun GsonConverterFactory.withAsyncStreaming(): GsonConverterFactory =
    if (asynchronous) withStreaming() else this
}

private const val CIRCLE_TOKEN_HEADER = "Circle-Token"

private fun Response.withoutRequestHeader(header: String): Response = newBuilder()
  .request(request.newBuilder().removeHeader(header).build())
  .networkResponse(networkResponse?.withoutRequestHeader(header))
  .cacheResponse(cacheResponse?.withoutRequestHeader(header))
  .priorResponse(priorResponse?.withoutRequestHeader(header))
  .build()

private val DEFAULT_ARTIFACT_DOWNLOAD_TIMEOUT = Duration.ofMinutes(5)

// Keep capacity for another dispatcher batch if timed-out workers remain blocked.
private val apiDnsExecutor = deadlineExecutor("CircleCI-api-dns", 128)
private val apiEncodingExecutor = deadlineExecutor("CircleCI-api-encoding", 128)
