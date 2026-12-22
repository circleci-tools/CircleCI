package com.github.unhappychoice.circleci.v2.request

internal fun requirePipelineParameterSizes(parameters: Map<String, Any>?) {
    if (parameters == null) return

    require(parameters.size <= 100) { "Specify at most 100 pipeline parameters." }
    require(parameters.keys.all { it.codePointCount(0, it.length) <= 128 }) {
        "Pipeline parameter keys must be at most 128 characters."
    }
    require(parameters.values.all { it !is String || it.codePointCount(0, it.length) <= 512 }) {
        "Pipeline parameter string values must be at most 512 characters."
    }
}
