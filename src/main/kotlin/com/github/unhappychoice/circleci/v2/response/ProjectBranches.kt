package com.github.unhappychoice.circleci.v2.response

import com.google.gson.JsonArray
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

@JsonAdapter(ProjectBranchesDeserializer::class, nullSafe = false)
data class ProjectBranches(
    @SerializedName("org_id") val org_id: String?,
    @SerializedName("project_id") val project_id: String?,
    val branches: List<String>
) {
    val orgId: String? get() = org_id
    val projectId: String? get() = project_id
}

internal class ProjectBranchesDeserializer : JsonDeserializer<ProjectBranches> {
    override fun deserialize(json: JsonElement, type: Type, context: JsonDeserializationContext): ProjectBranches {
        val project = json as? JsonObject ?: throw JsonSyntaxException("Expected a project branches object")
        val branches = project.get("branches") as? JsonArray ?: throw JsonSyntaxException("Expected a branches array")
        return ProjectBranches(
            org_id = context.deserialize(project.get("org_id"), String::class.java),
            project_id = context.deserialize(project.get("project_id"), String::class.java),
            branches = branches.map { branch ->
                if (!branch.isJsonPrimitive || !branch.asJsonPrimitive.isString) {
                    throw JsonSyntaxException("Expected a string in branches")
                }
                branch.asString
            }
        )
    }
}
