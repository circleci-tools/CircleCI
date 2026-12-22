package com.github.unhappychoice.circleci

/**
 * A V2 client for a CircleCI Server instance that streams artifacts using the same validated
 * instance origin and token used for V2 requests.
 */
interface CircleCIServerClient : CircleCIAPIClientV2, CircleCIArtifactClient

internal class CircleCIServerClientImpl(client: CircleCIAPIClient) :
  CircleCIServerClient, CircleCIAPIClientV2 by client.clientV2(), CircleCIArtifactClient by client
