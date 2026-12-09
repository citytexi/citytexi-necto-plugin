package io.github.citytexi.necto.networkinterceptor

import android.content.Context
import io.github.citytexi.necto.networkinterceptor.internal.runCatchingNonFatal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Stores rules in one file; writes go to a temporary file that is then renamed over the target. */
public class FileRuleStorage(
    private val file: File,
) : RuleStorage {
    override suspend fun read(): ByteArray? =
        withContext(Dispatchers.IO) {
            if (file.exists()) file.readBytes() else null
        }

    override suspend fun write(bytes: ByteArray) {
        withContext(Dispatchers.IO) {
            file.absoluteFile.parentFile?.mkdirs()
            val temp = File(file.absolutePath + ".tmp")
            temp.writeBytes(bytes)
            runCatchingNonFatal { Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE) }
                .getOrElse { e ->
                    if (e !is AtomicMoveNotSupportedException) throw e
                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
        }
    }

    override suspend fun preserveCorrupt(bytes: ByteArray) {
        withContext(Dispatchers.IO) {
            file.absoluteFile.parentFile?.mkdirs()
            File(file.absolutePath + ".corrupt-" + currentEpochMilliseconds()).writeBytes(bytes)
        }
    }

    public companion object {
        public fun default(context: Context): FileRuleStorage =
            FileRuleStorage(File(File(context.noBackupFilesDir, "necto-network-interceptor"), "rules.json"))
    }
}
