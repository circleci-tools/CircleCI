package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class FlakyTestsAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        val body = gson.getAdapter(FlakyTestsBody::class.java)
        return object : TypeAdapter<T>() {
            @Suppress("UNCHECKED_CAST")
            override fun read(reader: JsonReader): T = required("response", body.read(reader)).toResult() as T

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }
}

private class FlakyTestsBody {
    private var `flaky-tests`: List<FlakyTestBody?>? = null
    private var `total-flaky-tests`: Double? = null

    fun toResult() = FlakyTests(
        required("flaky-tests", `flaky-tests`).mapIndexed { index, test ->
            required("flaky-tests[$index]", test).toResult()
        },
        required("total-flaky-tests", `total-flaky-tests`)
    )
}

private class FlakyTestBody {
    private var `time-wasted`: Long? = null
    private var `workflow-created-at`: String? = null
    private var `workflow-id`: String? = null
    private var classname: String? = null
    private var `pipeline-number`: Long? = null
    private var `workflow-name`: String? = null
    private var `test-name`: String? = null
    private var `job-name`: String? = null
    private var `job-number`: Long? = null
    private var `pipeline-id`: String? = null
    private var `rerun-workflow-id`: String? = null
    private var `test-result`: String? = null
    private var `workflow-rerun-number`: Long? = null
    private var `times-flaked`: Long? = null
    private var source: String? = null
    private var file: String? = null

    fun toResult() = FlakyTests.FlakyTest(
        `time-wasted`,
        required("workflow-created-at", `workflow-created-at`),
        `workflow-id`,
        classname,
        required("pipeline-number", `pipeline-number`),
        required("workflow-name", `workflow-name`),
        required("test-name", `test-name`),
        required("job-name", `job-name`),
        required("job-number", `job-number`),
        `pipeline-id`,
        `rerun-workflow-id`,
        `test-result`,
        `workflow-rerun-number`,
        required("times-flaked", `times-flaked`),
        source,
        file
    )
}

private fun <T : Any> required(field: String, value: T?): T =
    value ?: throw JsonParseException("Expected a non-null flaky-test field: $field")
