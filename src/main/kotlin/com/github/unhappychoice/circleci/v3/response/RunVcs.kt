package com.github.unhappychoice.circleci.v3.response

internal fun <References, Event, Attributes> runVcs(
    references: References?,
    event: (References) -> Event?,
    attributes: (Event) -> Attributes?,
    vcs: (Attributes) -> RunListResponse.Vcs?
): RunListResponse.Vcs? = references?.let(event)?.let(attributes)?.let(vcs)
