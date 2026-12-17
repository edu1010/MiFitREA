package dev.mifitrea.data.local

import dev.mifitrea.domain.Energy
import dev.mifitrea.domain.FragmentKind
import dev.mifitrea.domain.Lap
import dev.mifitrea.domain.Pauses
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.Route
import dev.mifitrea.domain.RouteOrigin
import dev.mifitrea.domain.RoutePoint
import dev.mifitrea.domain.Sample
import dev.mifitrea.domain.SampleSeries
import dev.mifitrea.domain.SampleType
import dev.mifitrea.domain.SessionFragment
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.domain.Totals
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * Codificación binaria propia, sin Android, para lo que no cabe razonablemente en columnas: puntos de series,
 * puntos de ruta y fragmentos pendientes completos.
 *
 * Precisión completa: instantes como (segundos Long, nanos Int), dobles por sus bits crudos
 * (doubleToRawLongBits), de modo que -0.0, subnormales y NaN vuelven idénticos.
 *
 * Tamaño de fila acotado: cada trozo lleva como mucho [SAMPLES_PER_CHUNK] muestras (20 B cada una, ≈80 KB),
 * [ROUTE_POINTS_PER_CHUNK] puntos (≤ 46 B cada uno, ≈94 KB) o [PENDING_BYTES_PER_CHUNK] bytes de fragmento.
 * Una serie larga ocupa más filas, nunca una fila mayor; queda lejos de los 2 MB de CursorWindow.
 */
internal object BinaryCodec {
    const val SAMPLES_PER_CHUNK = 4096
    const val ROUTE_POINTS_PER_CHUNK = 2048
    const val PENDING_BYTES_PER_CHUNK = 64 * 1024

    /** Versión del formato de fragmentos pendientes; un cambio exige migración. */
    private const val FRAGMENT_FORMAT: Int = 1
    private const val ROUTE_HAS_ALT = 1
    private const val ROUTE_HAS_ACC = 2

    // ---------- muestras ----------

    fun encodeSamples(points: List<Sample>): List<Pair<Int, ByteArray>> =
        points.chunked(SAMPLES_PER_CHUNK).map { chunk ->
            chunk.size to bytes(chunk.size * 20) { chunk.forEach { writeInstant(it.time); writeRawDouble(it.value) } }
        }

    /** [chunks] en orden; cada par es (número de puntos declarado, datos). */
    fun decodeSamples(chunks: List<Pair<Int, ByteArray>>): List<Sample> {
        val out = ArrayList<Sample>(chunks.sumOf { it.first })
        for ((count, data) in chunks) read(data) {
            repeat(count) { out += Sample(readInstant(), readRawDouble()) }
        }
        return out
    }

    // ---------- ruta ----------

    fun encodeRoute(points: List<RoutePoint>): List<Pair<Int, ByteArray>> =
        points.chunked(ROUTE_POINTS_PER_CHUNK).map { chunk ->
            chunk.size to bytes(chunk.size * 46) { chunk.forEach { writePoint(it) } }
        }

    fun decodeRoute(chunks: List<Pair<Int, ByteArray>>): List<RoutePoint> {
        val out = ArrayList<RoutePoint>(chunks.sumOf { it.first })
        for ((count, data) in chunks) read(data) { repeat(count) { out += readPoint() } }
        return out
    }

    // ---------- fragmentos pendientes ----------

    fun encodeFragment(f: SessionFragment): ByteArray = bytes(256) {
        writeInt(FRAGMENT_FORMAT)
        writeStr(f.key.sourceId); writeStr(f.key.externalId); writeStr(f.kind.name)
        when (f) {
            is SessionFragment.Summary -> {
                writeSource(f.source)
                writeStr(f.sport.name)
                writeInterval(f.interval)
                writeStr(f.zone.id)
                writePauses(f.pauses)
                writeTotals(f.totals)
                writeInt(f.laps.size); f.laps.forEach { writeLap(it) }
                writeKinds(f.expectedExtra)
            }
            is SessionFragment.Samples -> writeSeries(f.series)
            is SessionFragment.RouteData -> {
                writeStr(f.route.origin.name)
                writeInt(f.route.points.size); f.route.points.forEach { writePoint(it) }
            }
        }
    }

    fun decodeFragment(data: ByteArray): SessionFragment = read(data) {
        val format = readInt()
        require(format == FRAGMENT_FORMAT) { "formato de fragmento desconocido: $format" }
        val key = SessionKey(readStr(), readStr())
        when (FragmentKind.valueOf(readStr())) {
            FragmentKind.SUMMARY -> SessionFragment.Summary(
                key = key,
                source = readSource(),
                sport = Sport.valueOf(readStr()),
                interval = readInterval(),
                zone = ZoneId.of(readStr()),
                pauses = readPauses(),
                totals = readTotals(),
                laps = List(readInt()) { readLap() },
                expectedExtra = readKinds(),
            )
            FragmentKind.SAMPLES -> SessionFragment.Samples(key, readSeries())
            FragmentKind.ROUTE -> SessionFragment.RouteData(
                key, Route(RouteOrigin.valueOf(readStr()), List(readInt()) { readPoint() }),
            )
        }.also { if (available() != 0) throw IllegalStateException("datos sobrantes en fragmento") }
    }

    /** Parte un fragmento codificado en trozos de tamaño acotado. Un fragmento vacío no existe (lleva cabecera). */
    fun split(data: ByteArray): List<ByteArray> =
        (data.indices step PENDING_BYTES_PER_CHUNK).map { data.copyOfRange(it, minOf(it + PENDING_BYTES_PER_CHUNK, data.size)) }

    fun join(parts: List<ByteArray>): ByteArray {
        val out = ByteArray(parts.sumOf { it.size }); var at = 0
        parts.forEach { System.arraycopy(it, 0, out, at, it.size); at += it.size }
        return out
    }

    // ---------- primitivas ----------

    private inline fun bytes(hint: Int, block: DataOutputStream.() -> Unit): ByteArray {
        val bos = ByteArrayOutputStream(hint.coerceIn(32, 1 shl 20))
        DataOutputStream(bos).use { it.block() }
        return bos.toByteArray()
    }

    private inline fun <T> read(data: ByteArray, block: DataInputStream.() -> T): T =
        try { DataInputStream(ByteArrayInputStream(data)).use { it.block() } }
        catch (e: EOFException) { throw IllegalStateException("datos truncados", e) }

    private fun DataOutputStream.writeStr(s: String) { val b = s.toByteArray(Charsets.UTF_8); writeInt(b.size); write(b) }
    private fun DataInputStream.readStr(): String { val n = readInt(); require(n >= 0); return String(ByteArray(n).also { readFully(it) }, Charsets.UTF_8) }

    private fun DataOutputStream.writeNullableStr(s: String?) { writeBoolean(s != null); s?.let { writeStr(it) } }
    private fun DataInputStream.readNullableStr(): String? = if (readBoolean()) readStr() else null

    private fun DataOutputStream.writeRawDouble(d: Double) = writeLong(java.lang.Double.doubleToRawLongBits(d))
    private fun DataInputStream.readRawDouble(): Double = java.lang.Double.longBitsToDouble(readLong())

    private fun DataOutputStream.writeNullableDouble(d: Double?) { writeBoolean(d != null); d?.let { writeRawDouble(it) } }
    private fun DataInputStream.readNullableDouble(): Double? = if (readBoolean()) readRawDouble() else null

    private fun DataOutputStream.writeNullableInt(v: Int?) { writeBoolean(v != null); v?.let { writeInt(it) } }
    private fun DataInputStream.readNullableInt(): Int? = if (readBoolean()) readInt() else null

    private fun DataOutputStream.writeNullableLong(v: Long?) { writeBoolean(v != null); v?.let { writeLong(it) } }
    private fun DataInputStream.readNullableLong(): Long? = if (readBoolean()) readLong() else null

    private fun DataOutputStream.writeInstant(t: Instant) { writeLong(t.epochSecond); writeInt(t.nano) }
    private fun DataInputStream.readInstant(): Instant = Instant.ofEpochSecond(readLong(), readInt().toLong())

    private fun DataOutputStream.writeDuration(d: Duration?) { writeBoolean(d != null); d?.let { writeLong(it.seconds); writeInt(it.nano) } }
    private fun DataInputStream.readDuration(): Duration? = if (readBoolean()) Duration.ofSeconds(readLong(), readInt().toLong()) else null

    private fun DataOutputStream.writeInterval(i: TimeInterval) { writeInstant(i.start); writeInstant(i.end) }
    private fun DataInputStream.readInterval() = TimeInterval(readInstant(), readInstant())

    private fun DataOutputStream.writeSource(s: Source) { writeStr(s.id); writeStr(s.provenance.name); writeNullableStr(s.intermediary) }
    private fun DataInputStream.readSource() = Source(readStr(), Provenance.valueOf(readStr()), readNullableStr())

    private fun DataOutputStream.writePauses(p: Pauses) = when (p) {
        Pauses.Unknown -> writeInt(-1)
        is Pauses.Documented -> { writeInt(p.intervals.size); p.intervals.forEach { writeInterval(it) } }
    }
    private fun DataInputStream.readPauses(): Pauses = when (val n = readInt()) {
        -1 -> Pauses.Unknown
        else -> { require(n >= 0); Pauses.Documented(List(n) { readInterval() }) }
    }

    private fun DataOutputStream.writeEnergy(e: Energy) { writeNullableDouble(e.activeKcal); writeNullableDouble(e.totalKcal) }
    private fun DataInputStream.readEnergy() = Energy(readNullableDouble(), readNullableDouble())

    private fun DataOutputStream.writeTotals(t: Totals) {
        writeNullableDouble(t.distanceM); writeNullableLong(t.steps); writeEnergy(t.energy)
        writeNullableInt(t.avgHeartRate); writeNullableInt(t.maxHeartRate); writeDuration(t.activeDuration)
    }
    private fun DataInputStream.readTotals() = Totals(
        distanceM = readNullableDouble(), steps = readNullableLong(), energy = readEnergy(),
        avgHeartRate = readNullableInt(), maxHeartRate = readNullableInt(), activeDuration = readDuration(),
    )

    private fun DataOutputStream.writeLap(l: Lap) {
        writeInt(l.index); writeInterval(l.interval); writeNullableDouble(l.distanceM); writeEnergy(l.energy); writeNullableInt(l.avgHeartRate)
    }
    private fun DataInputStream.readLap() = Lap(readInt(), readInterval(), readNullableDouble(), readEnergy(), readNullableInt())

    private fun DataOutputStream.writeKinds(k: Set<FragmentKind>) { writeInt(k.size); k.sortedBy { it.ordinal }.forEach { writeStr(it.name) } }
    private fun DataInputStream.readKinds(): Set<FragmentKind> = List(readInt()) { FragmentKind.valueOf(readStr()) }.toSet()

    private fun DataOutputStream.writeSeries(s: SampleSeries) {
        writeStr(s.type.name); writeDuration(s.nominalPeriod)
        writeInt(s.points.size); s.points.forEach { writeInstant(it.time); writeRawDouble(it.value) }
    }
    private fun DataInputStream.readSeries(): SampleSeries {
        val type = SampleType.valueOf(readStr()); val period = readDuration()
        return SampleSeries(type, period, List(readInt()) { Sample(readInstant(), readRawDouble()) })
    }

    private fun DataOutputStream.writePoint(p: RoutePoint) {
        writeInstant(p.time); writeRawDouble(p.lat); writeRawDouble(p.lon)
        writeByte((if (p.altitudeM != null) ROUTE_HAS_ALT else 0) or (if (p.accuracyM != null) ROUTE_HAS_ACC else 0))
        p.altitudeM?.let { writeRawDouble(it) }
        p.accuracyM?.let { writeRawDouble(it) }
    }
    private fun DataInputStream.readPoint(): RoutePoint {
        val t = readInstant(); val lat = readRawDouble(); val lon = readRawDouble()
        val flags = readUnsignedByte()
        val alt = if (flags and ROUTE_HAS_ALT != 0) readRawDouble() else null
        val acc = if (flags and ROUTE_HAS_ACC != 0) readRawDouble() else null
        return RoutePoint(t, lat, lon, alt, acc)
    }
}
