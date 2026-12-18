package dev.mifitrea.data.scale

import dev.mifitrea.data.scaleprotocol.BindKey
import dev.mifitrea.data.scaleprotocol.BodyCompositionCalculator
import dev.mifitrea.data.scaleprotocol.BodyProfile
import dev.mifitrea.data.scaleprotocol.MiBeaconDecryptResult
import dev.mifitrea.data.scaleprotocol.MiBeaconDecryptor
import dev.mifitrea.data.scaleprotocol.MiBeaconParseResult
import dev.mifitrea.data.scaleprotocol.MiBeaconParser
import dev.mifitrea.data.scaleprotocol.ValueProvenance
import dev.mifitrea.data.scaleprotocol.strict.*
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface ScanOutcome {
    enum class Issue : ScanOutcome { PERMISSION, UNAVAILABLE, TIMEOUT, AUTH, FORMAT, CONFLICT, CLOCK, PARTIAL }
    class Signal(val productId: Int, val version: Int, val bytes: Int, val encrypted: Boolean) : ScanOutcome
    class Preview(val measurement: S400Weighing, private val zone: ZoneId) : ScanOutcome {
        fun reading(profile: BodyProfile?): ScaleReading {
            val m = measurement
            val metrics = BodyCompositionCalculator.compute(
                m.weightKg, m.heartRateBpm, m.impedance50kOhm, m.impedance250kOhm, profile,
            )
            val time = requireNotNull(m.deviceEpochSeconds)
            // One owner's scale. Keep neither its address nor the household profile number.
            return ScaleReading("s400-$time", Instant.ofEpochSecond(time), zone, ScaleOrigin.DEVICE,
                metrics.mapValues { it.value.value },
                calculated = metrics.filterValues { it.provenance != ValueProvenance.DEVICE }.keys)
        }
    }
}

internal fun scaleAddress(input: String): String? {
    val value = input.trim().uppercase(Locale.ROOT).replace('-', ':')
    return value.takeIf { it.matches(Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")) }
}

/** A single visible 45-second measurement. Takes ownership of the optional one-use key. */
internal class ScaleScan(private val radio: ScaleRadio, private val clock: Clock = Clock.systemDefaultZone()) {
    suspend fun receive(input: String, key: BindKey?): ScanOutcome {
        try {
            val address = scaleAddress(input) ?: return ScanOutcome.Issue.FORMAT
            val mac = MiBeaconParser.parseMac(address) ?: return ScanOutcome.Issue.FORMAT
            val assembler = S400WeighingAssembler()
            val found = withTimeoutOrNull(45_000L) {
                radio.advertisements(address).mapNotNull { bytes ->
                    val frame = (MiBeaconParser.parse(bytes, address) as? MiBeaconParseResult.Parsed)?.frame
                        ?: return@mapNotNull null
                    if (!frame.mac.contentEquals(mac)) return@mapNotNull null
                    if (key == null) return@mapNotNull ScanOutcome.Signal(
                        frame.productId, frame.version, bytes.size, frame.encrypted,
                    )
                    if (!frame.objectIncluded) return@mapNotNull null
                    if (frame.version != 5 || !frame.encrypted || frame.productId !in PublicS400ProductIds.standard) {
                        return@mapNotNull ScanOutcome.Issue.FORMAT
                    }
                    val decoded = when (val result = MiBeaconDecryptor.decrypt(frame, key)) {
                        is MiBeaconDecryptResult.Decrypted -> result
                        MiBeaconDecryptResult.InvalidKey -> return@mapNotNull ScanOutcome.Issue.AUTH
                        else -> return@mapNotNull ScanOutcome.Issue.FORMAT
                    }
                    val events = when (val obj = S400ObjectReader.read(decoded)) {
                        is S400ReadResult.Malformed -> return@mapNotNull ScanOutcome.Issue.FORMAT
                        S400ReadResult.NoWeightObject -> return@mapNotNull null
                        S400ReadResult.SteppedOff -> assembler.steppedOff("owner", frame.productId)
                        is S400ReadResult.Packet -> {
                            val now = clock.instant()
                            val stamp = obj.packet.deviceEpochSeconds ?: return@mapNotNull ScanOutcome.Issue.CLOCK
                            if (Duration.between(Instant.ofEpochSecond(stamp), now).abs() > Duration.ofMinutes(3)) {
                                return@mapNotNull ScanOutcome.Issue.CLOCK
                            }
                            assembler.accept(S400Observation.of("owner", frame, now, obj.packet))
                        }
                    }
                    if (events.any { it is S400Event.Conflict }) return@mapNotNull ScanOutcome.Issue.CONFLICT
                    val m = events.filterIsInstance<S400Event.Weighing>().firstOrNull()?.weighing
                        ?: return@mapNotNull null
                    if (m.status == S400WeighingStatus.PARTIAL) ScanOutcome.Issue.PARTIAL
                    else ScanOutcome.Preview(m, clock.zone)
                }.firstOrNull()
            }
            return found ?: if (assembler.flush().isEmpty()) ScanOutcome.Issue.TIMEOUT else ScanOutcome.Issue.PARTIAL
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            return ScanOutcome.Issue.PERMISSION
        } catch (_: Exception) {
            return ScanOutcome.Issue.UNAVAILABLE
        } finally {
            key?.wipe()
        }
    }
}
