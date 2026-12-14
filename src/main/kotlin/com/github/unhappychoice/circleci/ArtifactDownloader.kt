package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.core.SingleEmitter
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.exceptions.Exceptions
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.net.ProtocolException
import java.net.Proxy
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class ArtifactDownloader(
  transport: OkHttpClient,
  private val apiUrl: HttpUrl,
  private val token: String,
  private val allowCloudArtifactHosts: Boolean,
  private val timeout: Duration,
  privateArtifactOrigins: List<HttpUrl>,
) {
  fun <T : Any> download(artifact: Artifact, consume: (InputStream) -> T): Single<T> = Single.create<T> { emitter ->
    if (Thread.currentThread() is ArtifactDownloadThread) {
      download(artifact, consume, emitter, onDownloadWorker = true)
    } else {
      enqueueArtifactDownload(emitter) { download(artifact, consume, emitter, onDownloadWorker = false) }
    }
  }.observeOn(Schedulers.io())

  private fun <T : Any> download(
    artifact: Artifact,
    consume: (InputStream) -> T,
    emitter: SingleEmitter<T>,
    onDownloadWorker: Boolean,
  ) {
    val result = try {
      withDownloadSlot(onDownloadWorker) {
        if (emitter.isDisposed) return
        val call = client.newCall(artifactRequest(artifact))
        val pendingLookup = SerialDisposable()
        emitter.setCancellable {
          try {
            call.cancel()
          } finally {
            pendingLookup.dispose()
          }
        }
        if (emitter.isDisposed) return
        deadlineDns.withTimeout(timeout.toMillis(), pendingLookup, call::execute).use {
          if (emitter.isDisposed) return
          if (!it.isSuccessful) throw IOException("Artifact download failed with HTTP ${it.code}")
          consume(it.body.byteStream())
        }
      }
    } catch (error: Throwable) {
      Exceptions.throwIfFatal(error)
      emitter.tryOnError(error)
      return
    }
    emitter.onSuccess(result)
  }

  private fun artifactRequest(artifact: Artifact): Request {
    val url = artifact.url.toHttpUrlOrNull()
    require(url != null && url.isArtifactUrl()) { "Expected an HTTPS artifact URL without user credentials" }
    return Request.Builder().url(url).apply {
      if (canAuthenticateArtifact(url, apiUrl, allowCloudArtifactHosts)) header(TOKEN_HEADER, token)
    }.build()
  }

  private val deadlineDns = DeadlineDns(transport.dns, artifactDnsExecutor, "Artifact DNS")

  private val client = transport.newBuilder()
    // Keep synchronous downloads out of the dispatcher snapshot used for async poll admission.
    .dispatcher(Dispatcher())
    .callTimeout(timeout)
    .dns(deadlineDns)
    .followRedirects(false)
    .proxy(Proxy.NO_PROXY)
    .addInterceptor(ArtifactRedirectInterceptor(privateArtifactOrigins, PublicArtifactDns(deadlineDns)))
    .build()
}

internal const val ARTIFACT_DOWNLOAD_LIMIT = 8
internal const val ARTIFACT_DOWNLOAD_PENDING_LIMIT = 256

// Leave room for fresh lookups when a full batch of stalled resolvers ignores interruption.
private val artifactDnsExecutor = dnsExecutor("CircleCI-artifact-dns", ARTIFACT_DOWNLOAD_LIMIT * 2)

private val artifactDownloadSlots = Semaphore(ARTIFACT_DOWNLOAD_LIMIT)

private inline fun <T> withDownloadSlot(onDownloadWorker: Boolean, download: () -> T): T {
  if (!onDownloadWorker) {
    artifactDownloadSlots.acquire()
  } else if (!artifactDownloadSlots.tryAcquire()) {
    throw RejectedExecutionException(
      "Nested artifact download cannot start: all $ARTIFACT_DOWNLOAD_LIMIT download slots are in use",
    )
  }
  try {
    return download()
  } finally {
    artifactDownloadSlots.release()
  }
}

private val artifactDownloadExecutor by lazy {
  ThreadPoolExecutor(
    ARTIFACT_DOWNLOAD_LIMIT, ARTIFACT_DOWNLOAD_LIMIT, 0L, TimeUnit.MILLISECONDS,
    ArrayBlockingQueue(ARTIFACT_DOWNLOAD_PENDING_LIMIT),
  ) { task ->
    ArtifactDownloadThread(task).apply { isDaemon = true }
  }
}

private fun enqueueArtifactDownload(emitter: SingleEmitter<*>, download: () -> Unit) {
  if (emitter.isDisposed) return
  val executor = artifactDownloadExecutor
  val task = FutureTask(Runnable { download() }, Unit)
  emitter.setCancellable {
    task.cancel(false)
    executor.remove(task)
  }
  try {
    if (!task.isCancelled) executor.execute(task)
  } catch (_: RejectedExecutionException) {
    emitter.tryOnError(RejectedExecutionException("Artifact download queue is full"))
  }
  // Disposal can remove the task before execute puts it in the queue.
  if (task.isCancelled) executor.remove(task)
}

private class ArtifactDownloadThread(task: Runnable) : Thread(task, "CircleCI-artifact-download")

internal fun canAuthenticateArtifact(url: HttpUrl, apiUrl: HttpUrl, allowCloudArtifactHosts: Boolean = true): Boolean =
  url.isArtifactUrl() && (url.hasSameOrigin(apiUrl) || (allowCloudArtifactHosts && url.port == 443 &&
    (url.host == "dl.circleci.com" || url.host.endsWith(".circle-artifacts.com"))))

private const val TOKEN_HEADER = "Circle-Token"

private class ArtifactRedirectInterceptor(
  private val privateArtifactOrigins: List<HttpUrl>,
  private val publicDns: Dns,
) : Interceptor {
  override fun intercept(chain: Interceptor.Chain): Response = chain.followRedirects(
    "Too many artifact redirects",
    exchange = { request ->
      if (privateArtifactOrigins.any(request.url::hasSameOrigin)) {
        chain.proceed(request)
      } else {
        checkPublicArtifactLiteral(request.url.host)
        chain.withDns(publicDns).proceed(request)
      }
    },
  ) { request, _, target ->
    if (target == null || !target.isArtifactUrl()) throw ProtocolException("Invalid artifact redirect URL")
    request.newBuilder().url(target).apply {
      if (!request.url.hasSameOrigin(target)) removeHeader(TOKEN_HEADER)
    }.build()
  }
}

private fun HttpUrl.isArtifactUrl(): Boolean = isHttps && username.isEmpty() && password.isEmpty()

private fun HttpUrl.hasSameOrigin(other: HttpUrl): Boolean =
  scheme == other.scheme && host == other.host && port == other.port
