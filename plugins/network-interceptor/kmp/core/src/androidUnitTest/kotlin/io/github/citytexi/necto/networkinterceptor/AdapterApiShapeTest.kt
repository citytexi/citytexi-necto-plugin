package io.github.citytexi.necto.networkinterceptor

import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A public constructor would turn every field added later into a binary break for adapters compiled against the
 * old one. The values adapters build are made only through their builders.
 */
class AdapterApiShapeTest {
    @Test
    fun adapterBuiltValuesHaveNoPublicConstructor() {
        for (type in listOf(Header::class.java, RequestHead::class.java, ResponseHead::class.java, CapturedBody::class.java)) {
            // The builder reaches the private constructor through a synthetic accessor, which source code cannot call.
            val public = type.declaredConstructors.filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic }
            assertEquals(emptyList(), public.map { it.toString() }, type.name)
        }
    }

    @Test
    fun valuesAreNotDataClasses() {
        // A data class gains componentN/copy signatures with every field, which breaks callers on a field add.
        for (type in listOf(Header::class.java, RequestHead::class.java, ResponseHead::class.java, CapturedBody::class.java)) {
            assertEquals(
                emptyList(),
                type.declaredMethods.filter { it.name == "copy" || it.name.startsWith("component") }.map { it.name },
                type.name,
            )
        }
    }
}
