package com.github.unhappychoice.circleci.v2.response

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter

internal class OrgSummaryDataAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T> {
        val delegate = gson.getDelegateAdapter(this, type)
        return object : TypeAdapter<T>() {
            override fun read(reader: JsonReader): T {
                val summary = delegate.read(reader)
                if (summary !is OrgSummaryData) throw JsonSyntaxException("Expected an organization summary")
                validate(summary.orgData, summary.orgProjectData)
                return summary
            }

            override fun write(writer: JsonWriter, value: T) = delegate.write(writer, value)
        }
    }

    private fun validate(org: OrgSummaryData.OrgData?, projects: List<OrgSummaryData.OrgProjectData?>?) {
        if (org == null) throw JsonSyntaxException("Expected an org_data object")
        if (projects == null) throw JsonSyntaxException("Expected an org_project_data array")
        validateMetrics("org_data", org.metrics, org.trends)
        projects.forEachIndexed { index, project ->
            if (project == null) throw JsonSyntaxException("Expected an object at org_project_data[$index]")
            validateMetrics("org_project_data[$index]", project.metrics, project.trends)
        }
    }

    private fun validateMetrics(path: String, metrics: Any?, trends: Any?) {
        if (metrics == null) throw JsonSyntaxException("Expected a $path.metrics object")
        if (trends == null) throw JsonSyntaxException("Expected a $path.trends object")
    }
}
