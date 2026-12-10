@file:kotlin.jvm.JvmName("AdapterApiKt")

package io.github.citytexi.necto.networkinterceptor

/*
 * Adapter functions (contract section 8). How these types evolve without breaking adapters compiled against an
 * older core:
 * - Values an adapter builds ([Header], [RequestHead], [ResponseHead], [CapturedBody]) have a private constructor and
 *   are made with their builder: the `Header { ... }` style function in Kotlin, or `Builder().build()` from Java and
 *   Swift. A field added later is a new builder property with a default, so no existing constructor, method or
 *   synthetic signature changes. Fields that exist now never become optional-with-a-different-meaning.
 * - Values only the core builds (the decisions, [BodyChoice.Replaced], [AbortReason]) have internal constructors:
 *   adapters only read them, so a field added later is just a new getter.
 * - None of them is a data class: `componentN` and `copy` would change with every added field.
 */

/** Builds a [Header]; [Header.Builder.name] and [Header.Builder.value] are required. */
public fun Header(block: Header.Builder.() -> Unit): Header = Header.Builder().apply(block).build()

/** Builds a [RequestHead]; method, url and body are required, headers default to none. */
public fun RequestHead(block: RequestHead.Builder.() -> Unit): RequestHead = RequestHead.Builder().apply(block).build()

/** Builds a [ResponseHead]; status and body are required, headers default to none. */
public fun ResponseHead(block: ResponseHead.Builder.() -> Unit): ResponseHead = ResponseHead.Builder().apply(block).build()

/** Builds a [CapturedBody]; bytes is required, byteCount defaults to `bytes.size`, isTruncated to false. */
public fun CapturedBody(block: CapturedBody.Builder.() -> Unit): CapturedBody = CapturedBody.Builder().apply(block).build()
