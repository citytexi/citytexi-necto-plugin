package io.github.citytexi.necto.networkinterceptor

public interface RuleStorage {
    public suspend fun read(): ByteArray?

    public suspend fun write(bytes: ByteArray)

    /** Called with the bytes of a stored file that could not be parsed, so the original is not lost. */
    public suspend fun preserveCorrupt(bytes: ByteArray) {}
}
