@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.citytexi.necto.networkinterceptor

import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy

/** Stores rules in one file; `atomically = true` writes a temporary file and renames it over the target. */
public class FileRuleStorage internal constructor(
    private val path: String,
    /** Foundation file calls block their thread, so they run on the IO pool, not the CPU-bound Default pool. */
    internal val dispatcher: CoroutineDispatcher,
) : RuleStorage {
    public constructor(path: String) : this(path, Dispatchers.IO)

    override suspend fun read(): ByteArray? =
        withContext(dispatcher) {
            if (!NSFileManager.defaultManager.fileExistsAtPath(path)) return@withContext null
            memScoped {
                val error = alloc<ObjCObjectVar<NSError?>>()
                val data = NSData.dataWithContentsOfFile(path, options = 0u, error = error.ptr)
                checkNotNull(data?.toByteArray()) { "could not read $path: ${error.value?.localizedDescription}" }
            }
        }

    override suspend fun write(bytes: ByteArray) {
        withContext(dispatcher) {
            ensureParent()
            check(bytes.toNSData().writeToFile(path, atomically = true)) { "could not write $path" }
        }
    }

    override suspend fun preserveCorrupt(bytes: ByteArray) {
        withContext(dispatcher) {
            ensureParent()
            val target = "$path.corrupt-${currentEpochMilliseconds()}"
            check(bytes.toNSData().writeToFile(target, atomically = true)) { "could not write $target" }
        }
    }

    private fun ensureParent() {
        val parent = path.substringBeforeLast('/', "")
        if (parent.isNotEmpty()) {
            NSFileManager.defaultManager.createDirectoryAtPath(parent, withIntermediateDirectories = true, attributes = null, error = null)
        }
    }

    public companion object {
        public fun default(): FileRuleStorage {
            val base = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
            return FileRuleStorage("$base/necto-network-interceptor/rules.json")
        }
    }
}

private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
