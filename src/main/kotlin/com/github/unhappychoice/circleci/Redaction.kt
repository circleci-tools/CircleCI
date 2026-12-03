package com.github.unhappychoice.circleci

import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

/**
 * Marks a primary constructor property as sensitive so [redactedToString] replaces its value
 * with `[REDACTED]` instead of printing it.
 */
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
annotation class Redacted

/** Marks a legacy Retrofit method whose arguments must be omitted from request diagnostics. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
internal annotation class OmitInvocation

/**
 * The per-field metadata [redactedToString] needs, resolved once per [KClass] and reused across
 * every instance of that class.
 */
internal class RedactionField(val name: String, val property: KProperty1<*, *>, val isRedacted: Boolean)

/**
 * Associates metadata with its runtime class, allowing both to be collected together.
 */
internal val redactionMetadataCache: ClassValue<List<RedactionField>> = object : ClassValue<List<RedactionField>>() {
    override fun computeValue(type: Class<*>): List<RedactionField> = resolveRedactionFields(type.kotlin)
}

private fun resolveRedactionFields(kClass: KClass<*>): List<RedactionField> {
    val properties = kClass.memberProperties.associateBy { it.name }
    val orderedProperties = kClass.primaryConstructor?.let { constructor ->
        constructor.parameters.mapNotNull { properties[it.name] }
    } ?: properties.values

    return orderedProperties.map { property ->
        property.isAccessible = true
        RedactionField(property.name, property, property.annotations.any { it is Redacted })
    }
}

/**
 * Renders member properties matching primary constructor parameters in parameter order.
 * Parameters without a matching property are skipped. For classes without a primary
 * constructor, all member properties are rendered. Properties annotated with [Redacted]
 * are rendered as `[REDACTED]`.
 */
fun redactedToString(instance: Any): String {
    val kClass = instance::class
    val fields = redactionMetadataCache.get(instance.javaClass)

    val rendered = fields.joinToString(", ") { field ->
        val value = if (field.isRedacted) "[REDACTED]" else field.property.call(instance)
        "${field.name}=$value"
    }

    return "${kClass.simpleName}($rendered)"
}
