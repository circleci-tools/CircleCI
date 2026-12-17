package com.github.unhappychoice.circleci

import java.io.IOException

/** Indicates that a client's request preparation or HTTP admission queue is full. */
class AsyncCallOverloadException internal constructor(maxPendingCalls: Int) :
    IOException("Async HTTP pending-call limit reached ($maxPendingCalls)")
