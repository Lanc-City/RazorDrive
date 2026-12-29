package com.razor.drive.data.alerts

import com.razor.drive.model.AlertBounds
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.util.Base64
import java.util.Locale
import kotlin.math.roundToLong

/** Minimal protobuf wire-format writer for Waze app-server messages. */
internal class ProtoWriter {
    private val out = ByteArrayOutputStream()

    val bytes: ByteArray
        get() = out.toByteArray()

    fun writeVarint(fieldNumber: Int, value: Long) {
        rawVarint(((fieldNumber shl 3) or WIRE_VARINT).toLong())
        rawVarint(value)
    }

    fun writeBytes(fieldNumber: Int, value: ByteArray) {
        rawVarint(((fieldNumber shl 3) or WIRE_LENGTH_DELIMITED).toLong())
        rawVarint(value.size.toLong())
        out.write(value)
    }

    fun writeString(fieldNumber: Int, value: String) =
        writeBytes(fieldNumber, value.toByteArray(Charsets.UTF_8))

    private fun rawVarint(value: Long) {
        var remaining = value
        while ((remaining and 0x7FL.inv()) != 0L) {
            out.write(((remaining and 0x7FL) or 0x80L).toInt())
            remaining = remaining ushr 7
        }
        out.write(remaining.toInt())
    }

    private companion object {
        const val WIRE_VARINT = 0
        const val WIRE_LENGTH_DELIMITED = 2
    }
}

/** One field of a protobuf message. [bytes] is set for length-delimited fields, [value] for numbers. */
internal class ProtoField(val number: Int, val value: Long, val bytes: ByteArray?) {
    val text: String?
        get() = bytes?.let { String(it, Charsets.UTF_8) }
}

/** Minimal protobuf wire-format reader. */
internal object ProtoReader {
    private const val WIRE_VARINT = 0
    private const val WIRE_FIXED64 = 1
    private const val WIRE_LENGTH_DELIMITED = 2
    private const val WIRE_FIXED32 = 5

    /** Reads the top-level fields of [data], or null when the bytes are not valid protobuf. */
    fun readFields(data: ByteArray): List<ProtoField>? {
        val fields = ArrayList<ProtoField>()
        var index = 0
        while (index < data.size) {
            val key = readVarint(data, index) ?: return null
            index = key.second
            val number = (key.first ushr 3).toInt()
            when ((key.first and 7L).toInt()) {
                WIRE_VARINT -> {
                    val value = readVarint(data, index) ?: return null
                    index = value.second
                    fields += ProtoField(number, value.first, null)
                }
                WIRE_FIXED64 -> {
                    if (index + 8 > data.size) return null
                    fields += ProtoField(number, readLittleEndian(data, index, 8), null)
                    index += 8
                }
                WIRE_LENGTH_DELIMITED -> {
                    val length = readVarint(data, index) ?: return null
                    index = length.second
                    val size = length.first
                    if (size < 0 || size > data.size - index) return null
                    fields += ProtoField(number, 0L, data.copyOfRange(index, index + size.toInt()))
                    index += size.toInt()
                }
                WIRE_FIXED32 -> {
                    if (index + 4 > data.size) return null
                    fields += ProtoField(number, readLittleEndian(data, index, 4), null)
                    index += 4
                }
                else -> return null
            }
        }
        return fields
    }

    private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int>? {
        var value = 0L
        var shift = 0
        var index = start
        while (index < data.size && shift < 64) {
            val byte = data[index].toInt() and 0xFF
            index++
            value = value or ((byte and 0x7F).toLong() shl shift)
            if (byte < 0x80) return value to index
            shift += 7
        }
        return null
    }

    private fun readLittleEndian(data: ByteArray, start: Int, size: Int): Long {
        var value = 0L
        for (offset in 0 until size) {
            value = value or ((data[start + offset].toLong() and 0xFF) shl (8 * offset))
        }
        return value
    }
}

/** Profile values the Waze app sends when it registers a new anonymous client. */
internal data class RtDevice(
    val manufacturer: String,
    val model: String,
    val osVersion: String,
    val widthPx: Int,
    val heightPx: Int,
)

/** Waze app-server session: session id and secret. */
internal data class RtSession(val id: Long, val secret: String)

/** One error element sent by the Waze app servers. */
internal data class RtError(val code: Int, val text: String)

/** Everything found in one response from the Waze app servers. */
internal data class RtBatch(
    val alerts: List<RoadAlert> = emptyList(),
    val removedAlertIds: List<String> = emptyList(),
    val registered: Pair<String, String>? = null,
    val session: RtSession? = null,
    val loginErrorType: Int? = null,
    val errors: List<RtError> = emptyList(),
)

/** Builds the text and protobuf lines of the Waze app-server protocol. */
internal object WazeRtMessages {
    const val PROTOCOL_VERSION = 234L
    const val APP_VERSION = "5.17.1.0"
    const val KEEP_ALIVE_LINE = "SeeMe,1,2,T,T,T,1,-1,1,7"
    const val MOOD_LINE = "SetMood,1"

    private const val FIELD_BATCH_ELEMENT = 1001
    private const val FIELD_CLIENT_HELLO = 2184
    private const val FIELD_REGISTER = 2219
    private const val FIELD_LOGIN_REQUEST = 2744
    private const val FIELD_LOGIN_FINISH = 2108
    private const val MAP_DISPLAYED_MARKER = 67186
    private const val COORDINATE_SCALE = 1_000_000.0

    /** Client hello line with device profile, position, and install id. */
    fun clientHello(
        device: RtDevice,
        installationId: String,
        position: GeoPoint,
        nowMillis: Long,
        sessionId: String,
    ): String {
        val coordinates = ProtoWriter().apply {
            writeVarint(101, (position.longitude * COORDINATE_SCALE).roundToLong())
            writeVarint(102, (position.latitude * COORDINATE_SCALE).roundToLong())
        }
        val display = ProtoWriter().apply {
            writeVarint(1, 2)
            writeVarint(2, device.widthPx.toLong())
            writeVarint(3, device.heightPx.toLong())
        }
        val hello = ProtoWriter().apply {
            writeVarint(1, PROTOCOL_VERSION)
            writeString(3, APP_VERSION)
            writeBytes(4, coordinates.bytes)
            writeString(5, device.manufacturer)
            writeString(6, device.model)
            writeString(11, device.osVersion)
            writeString(16, "en")
            writeString(17, installationId)
            writeVarint(18, 50)
            writeVarint(19, 1)
            writeBytes(24, display.bytes)
            writeString(25, "en")
            writeString(26, sessionId)
            writeVarint(28, nowMillis)
            writeVarint(31, 5)
        }
        return protoLine(FIELD_CLIENT_HELLO, hello.bytes)
    }

    fun registerLine(): String = protoLine(FIELD_REGISTER, ByteArray(0))

    fun loginRequestLine(user: String, pass: String): String {
        val credentials = ProtoWriter().apply {
            writeString(1, user)
            writeString(2, pass)
        }
        val request = ProtoWriter().apply {
            writeBytes(1, credentials.bytes)
            writeVarint(3, 0)
        }
        return protoLine(FIELD_LOGIN_REQUEST, request.bytes)
    }

    fun loginFinishLine(): String = protoLine(FIELD_LOGIN_FINISH, ByteArray(0))

    /** Base64 `uid` header value for a logged-in session. */
    fun sessionHeader(session: RtSession): String {
        val bytes = ProtoWriter().apply {
            writeVarint(1, session.id)
            writeString(2, session.secret)
        }.bytes
        return Base64.getEncoder().encodeToString(bytes)
    }

    fun locationLine(position: GeoPoint): String =
        "Location,${plain(position.longitude)},${plain(position.latitude)}"

    /** `MapDisplayed` command with the four corners, the center, and the map marker of [bounds]. */
    fun mapDisplayedLine(bounds: AlertBounds): String {
        val corners = listOf(
            bounds.west to bounds.north,
            bounds.east to bounds.north,
            bounds.east to bounds.south,
            bounds.west to bounds.south,
        ).joinToString(",") { (longitude, latitude) -> "${format(longitude)},${format(latitude)}" }
        val center = bounds.center
        return "MapDisplayed,$corners,${format(center.longitude)},${format(center.latitude)},$MAP_DISPLAYED_MARKER,$corners"
    }

    private fun protoLine(fieldNumber: Int, payload: ByteArray): String {
        val element = ProtoWriter().apply { writeBytes(fieldNumber, payload) }
        val batch = ProtoWriter().apply { writeBytes(FIELD_BATCH_ELEMENT, element.bytes) }
        return "ProtoBase64," + Base64.getEncoder().encodeToString(batch.bytes)
    }

    private fun format(value: Double): String = String.format(Locale.US, "%.6f", value)

    private fun plain(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
}

/** Decodes responses from the Waze app servers: registration, login, alerts, removals, and errors. */
internal object WazeRtParser {
    private const val FIELD_BATCH_ELEMENT = 1001
    private const val FIELD_OLD_COMMAND = 2001
    private const val FIELD_ERROR = 2003
    private const val FIELD_REGISTERED = 2220
    private const val FIELD_LOGIN_ERROR = 2224
    private const val FIELD_LOGIN_RESULT = 2745
    private const val FIELD_ALERT = 2708

    private const val FIELD_ALERT_NUMERIC_ID = 1
    private const val FIELD_ALERT_INFO = 2
    private const val FIELD_ALERT_REPORT = 3
    private const val FIELD_ALERT_UUID = 6

    private const val FIELD_INFO_TYPE = 1
    private const val FIELD_INFO_SUBTYPE = 2
    private const val FIELD_INFO_POSITION = 3
    private const val FIELD_POSITION_LONGITUDE = 101
    private const val FIELD_POSITION_LATITUDE = 102

    private const val FIELD_REPORT_DESCRIPTION = 3
    private const val FIELD_REPORT_PUBLISHED_SECONDS = 4
    private const val FIELD_REPORT_ADDRESS = 8
    private const val FIELD_ADDRESS_STREET = 2
    private const val FIELD_ALERT_WRAPPER = 1

    private const val FIELD_ERROR_CODE = 10101
    private const val FIELD_ERROR_TEXT = 10102

    private const val FIELD_REGISTERED_USER = 1
    private const val FIELD_REGISTERED_PASS = 2

    private const val FIELD_LOGIN_SESSION = 1
    private const val FIELD_LOGIN_FAILURE = 2
    private const val FIELD_SESSION_ID = 1
    private const val FIELD_SESSION_SECRET = 3
    private const val FIELD_LOGIN_ERROR_TYPE = 2

    private const val REMOVE_ALERT_PREFIX = "RmAlert,"
    private const val COORDINATE_SCALE = 1_000_000.0
    private const val MILLIS_PER_SECOND = 1000L

    /** Parses one response body. Bad bytes give an empty batch. */
    fun parse(data: ByteArray): RtBatch {
        val alerts = ArrayList<RoadAlert>()
        val removedAlertIds = ArrayList<String>()
        var registered: Pair<String, String>? = null
        var session: RtSession? = null
        var loginErrorType: Int? = null
        val errors = ArrayList<RtError>()

        val topLevel = ProtoReader.readFields(data) ?: return RtBatch()
        for (batchField in topLevel) {
            if (batchField.number != FIELD_BATCH_ELEMENT) continue
            val elementBytes = batchField.bytes ?: continue
            val element = ProtoReader.readFields(elementBytes) ?: continue
            for (field in element) {
                when (field.number) {
                    FIELD_OLD_COMMAND -> {
                        val command = field.text?.trim().orEmpty()
                        if (command.startsWith(REMOVE_ALERT_PREFIX)) {
                            removedAlertIds += command.removePrefix(REMOVE_ALERT_PREFIX).trim()
                        }
                    }
                    FIELD_ERROR -> {
                        val inner = field.bytes?.let(ProtoReader::readFields).orEmpty()
                        val code = inner.firstOrNull { it.number == FIELD_ERROR_CODE }?.value?.toInt() ?: 0
                        val text = inner.firstOrNull { it.number == FIELD_ERROR_TEXT }?.text.orEmpty()
                        errors += RtError(code, text)
                    }
                    FIELD_REGISTERED -> {
                        val inner = field.bytes?.let(ProtoReader::readFields).orEmpty()
                        val user = inner.firstOrNull { it.number == FIELD_REGISTERED_USER }?.text.orEmpty()
                        val pass = inner.firstOrNull { it.number == FIELD_REGISTERED_PASS }?.text.orEmpty()
                        if (user.isNotEmpty() && pass.isNotEmpty()) registered = user to pass
                    }
                    FIELD_LOGIN_ERROR -> {
                        val inner = field.bytes?.let(ProtoReader::readFields).orEmpty()
                        inner.firstOrNull { it.number == FIELD_LOGIN_ERROR_TYPE }?.let { loginErrorType = it.value.toInt() }
                    }
                    FIELD_LOGIN_RESULT -> {
                        val results = field.bytes?.let(ProtoReader::readFields).orEmpty()
                        for (result in results) {
                            val inner = result.bytes?.let(ProtoReader::readFields) ?: continue
                            if (result.number == FIELD_LOGIN_SESSION) {
                                val id = inner.firstOrNull { it.number == FIELD_SESSION_ID }?.value ?: 0L
                                val secret = inner.firstOrNull { it.number == FIELD_SESSION_SECRET }?.text.orEmpty()
                                if (id != 0L && secret.isNotEmpty()) session = RtSession(id, secret)
                            } else if (result.number == FIELD_LOGIN_FAILURE) {
                                inner.firstOrNull { it.number == FIELD_LOGIN_ERROR_TYPE }?.let { loginErrorType = it.value.toInt() }
                            }
                        }
                    }
                    FIELD_ALERT -> {
                        val wrapper = field.bytes?.let(ProtoReader::readFields).orEmpty()
                        val alertBytes = wrapper.firstOrNull { it.number == FIELD_ALERT_WRAPPER }?.bytes
                        if (alertBytes != null) parseAlert(alertBytes)?.let { alerts += it }
                    }
                }
            }
        }
        return RtBatch(
            alerts = alerts,
            removedAlertIds = removedAlertIds,
            registered = registered,
            session = session,
            loginErrorType = if (session == null) loginErrorType else null,
            errors = errors,
        )
    }

    private fun parseAlert(data: ByteArray): RoadAlert? {
        val fields = ProtoReader.readFields(data) ?: return null
        val info = fields.firstOrNull { it.number == FIELD_ALERT_INFO }?.bytes?.let(ProtoReader::readFields) ?: return null
        val typeId = info.firstOrNull { it.number == FIELD_INFO_TYPE }?.value?.toInt() ?: 0
        val subtypeId = info.firstOrNull { it.number == FIELD_INFO_SUBTYPE }?.value?.toInt() ?: 0
        val category = WazeAlertRules.categoryForIds(typeId, subtypeId) ?: return null
        val position = info.firstOrNull { it.number == FIELD_INFO_POSITION }?.bytes?.let(ProtoReader::readFields) ?: return null
        // int32 coordinates arrive sign-extended in 64-bit varints; toInt() restores the sign.
        val longitudeRaw = position.firstOrNull { it.number == FIELD_POSITION_LONGITUDE }?.value ?: return null
        val latitudeRaw = position.firstOrNull { it.number == FIELD_POSITION_LATITUDE }?.value ?: return null
        val latitude = latitudeRaw.toInt() / COORDINATE_SCALE
        val longitude = longitudeRaw.toInt() / COORDINATE_SCALE
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null

        val report = fields.firstOrNull { it.number == FIELD_ALERT_REPORT }?.bytes?.let(ProtoReader::readFields).orEmpty()
        val address = report.firstOrNull { it.number == FIELD_REPORT_ADDRESS }?.bytes?.let(ProtoReader::readFields).orEmpty()
        val description = report.firstOrNull { it.number == FIELD_REPORT_DESCRIPTION }?.text?.trim()?.takeIf { it.isNotEmpty() }
        val roadName = address.firstOrNull { it.number == FIELD_ADDRESS_STREET }?.text?.trim()?.takeIf { it.isNotEmpty() }
        val publishedSeconds = report.firstOrNull { it.number == FIELD_REPORT_PUBLISHED_SECONDS }?.value ?: 0L
        val uuid = fields.firstOrNull { it.number == FIELD_ALERT_UUID }?.text?.trim()?.takeIf { it.isNotEmpty() }
        val numericId = fields.firstOrNull { it.number == FIELD_ALERT_NUMERIC_ID }?.value ?: 0L
        return RoadAlert(
            id = uuid ?: "rt$numericId",
            category = category,
            location = GeoPoint(latitude = latitude, longitude = longitude),
            roadName = roadName,
            description = description,
            reportedAtMillis = if (publishedSeconds > 0L) publishedSeconds * MILLIS_PER_SECOND else null,
        )
    }
}
