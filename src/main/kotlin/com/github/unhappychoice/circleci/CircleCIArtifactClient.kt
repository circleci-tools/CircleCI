package com.github.unhappychoice.circleci

import com.github.unhappychoice.circleci.v2.response.Artifact
import io.reactivex.rxjava3.core.Single
import java.io.InputStream

/** Downloads V2 job artifacts using the configured Cloud or Server client. */
interface CircleCIArtifactClient {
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
   * delivered on an artifact notification worker. If notification capacity is exhausted,
   * the subscription fails immediately on the subscribing thread before downloading.
   * Disposing a queued download frees its queue slot.
   * Disposing an active download cancels the call. The HTTP call timeout defaults to five
   * minutes and covers redirects and body reads after a download slot is acquired.
   */
  fun <T : Any> downloadArtifact(artifact: Artifact, consume: (InputStream) -> T): Single<T>
}
