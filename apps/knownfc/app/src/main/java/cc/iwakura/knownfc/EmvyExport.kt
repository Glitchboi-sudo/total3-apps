package cc.iwakura.knownfc

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Capa de compatibilidad con EMVy Controller: escribe lo capturado por Sigint con el formato de
 * archivos de un proyecto EMVy (project.json, captures/<name>.json, sessions/<sid>.json y
 * sessions/sessions.hexlog) para abrirlo tal cual desde EMVy Controller en la computadora.
 *
 * Esquemas portados de EMVy_Controller:
 *  - emvy/session/model.py        CardDump {atr, atr_info, reader, applications[], blobs[]}
 *  - emvy/core/sessionlog.py      LogSession y hexlog PC/SC
 *  - emvy/project/store.py        estructura del proyecto (project.json + directorios)
 * No escribe variables.json: EMVy usa su perfil de terminal por defecto si falta.
 */
object EmvyExport {
    const val READER = "Clip_Total_3"
    const val PROJECT = "emvy-sigint"

    /** Project directory inside the app's external files (adb: Android/data/cc.iwakura.knownfc/files/emvy). */
    fun projectDir(context: Context): File = File(context.getExternalFilesDir(null), "emvy/$PROJECT")

    private fun isoDate(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun isoNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

    private fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02X".format(it) }

    private fun spaced(hex: String): String = hex.uppercase().chunked(2).joinToString(" ")

    private fun toBytes(hex: String): ByteArray {
        val clean = hex.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        if (clean.length % 2 != 0) return ByteArray(0)
        return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    private fun ensureProject(dir: File) {
        dir.mkdirs()
        listOf("captures", "sessions", "logs", "artifacts").forEach { File(dir, it).mkdirs() }
        val manifest = File(dir, "project.json")
        if (!manifest.exists()) {
            manifest.writeText(JSONObject()
                .put("name", PROJECT)
                .put("description", "Capturas de Sigint (Clip Total 3)")
                .put("created", isoDate())
                .put("reader", READER)
                .toString(2))
        }
    }

    // ------------------------------------------------------------------------------ capture -> CardDump

    private fun metaOf(capture: JSONObject): Map<String, String> {
        val out = HashMap<String, String>()
        capture.optJSONObject("capture")?.optJSONArray("meta")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out[o.optString("key")] = o.optString("value")
            }
        }
        return out
    }

    private fun schemeFor(aid: String): String {
        val a = aid.uppercase()
        return when {
            a.startsWith("A000000003") -> "Visa"
            a.startsWith("A000000004") -> "Mastercard"
            a.startsWith("A000000025") -> "Amex"
            a.startsWith("A000000065") -> "JCB"
            a.startsWith("A000000152") -> "Discover"
            a.startsWith("A000000333") -> "UnionPay"
            a.startsWith("A000000724") -> "Carnet"
            else -> ""
        }
    }

    /** Minimal BER-TLV walk: tag -> value (first occurrence), recursing into constructed tags. */
    private fun tlvValues(data: ByteArray, out: MutableMap<String, String>) {
        var p = 0
        while (p + 1 < data.size) {
            val t0 = data[p++].toInt() and 0xff
            val tag = StringBuilder("%02X".format(t0))
            if ((t0 and 0x1F) == 0x1F) {
                while (p < data.size && (data[p].toInt() and 0x80) != 0) {
                    tag.append("%02X".format(data[p].toInt() and 0xff)); p++
                }
                if (p < data.size) { tag.append("%02X".format(data[p].toInt() and 0xff)); p++ }
            }
            if (p >= data.size) break
            var len = data[p++].toInt() and 0xff
            if (len and 0x80 != 0) {
                val n = len and 0x7F
                if (n == 0 || p + n > data.size) break
                len = 0
                repeat(n) { len = (len shl 8) or (data[p++].toInt() and 0xff) }
            }
            if (p + len > data.size) break
            val value = data.copyOfRange(p, p + len)
            val t = tag.toString()
            if ((t0 and 0x20) != 0 && len > 0) tlvValues(value, out)
            if (!out.containsKey(t)) out[t] = hex(value)
            p += len
        }
    }

    /** Value of the first TLV in [data] (EMV_DATA_<TAG> regions store tag + len + value). */
    private fun firstTlvValue(data: ByteArray): ByteArray {
        var p = 0
        if (p >= data.size) return ByteArray(0)
        val t0 = data[p++].toInt() and 0xff
        if ((t0 and 0x1F) == 0x1F) {
            while (p < data.size && (data[p].toInt() and 0x80) != 0) p++
            if (p < data.size) p++
        }
        if (p >= data.size) return ByteArray(0)
        var len = data[p++].toInt() and 0xff
        if (len and 0x80 != 0) {
            val n = len and 0x7F
            if (n == 0 || p + n > data.size) return ByteArray(0)
            len = 0
            repeat(n) { len = (len shl 8) or (data[p++].toInt() and 0xff) }
        }
        if (p + len > data.size) return ByteArray(0)
        return data.copyOfRange(p, p + len)
    }

    private fun ascii(bytes: ByteArray): String =
        String(bytes, Charsets.US_ASCII).filter { it in ' '..'~' }.trim()

    /** Builds the EMVy CardDump JSON (emvy/session/model.py) from a raw Sigint capture JSON. */
    fun cardDump(capture: JSONObject): JSONObject {
        val meta = metaOf(capture)
        val regions = ArrayList<Pair<String, String>>()
        capture.optJSONObject("capture")?.optJSONArray("regions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                regions.add(o.optString("kind") to o.optString("bytes").uppercase())
            }
        }
        val aid = (meta["emv_aid"] ?: "").uppercase()
        val rawAtr = (meta["atr"] ?: meta["ats"] ?: "").uppercase()
        val records = JSONArray()
        val blobs = JSONArray()
        val getData = JSONObject()
        val tlvs = HashMap<String, String>()
        val sfiRegex = Regex("^EMV_SFI_([0-9A-Fa-f]{1,2})_R_(\\d+)$")
        val dataRegex = Regex("^EMV_DATA_([0-9A-Fa-f]{2,4})$")

        for ((kind, bytesHex) in regions) {
            val bytes = toBytes(bytesHex)
            blobs.put(JSONObject().put("source", kind).put("hex", hex(bytes)))
            val sfiMatch = sfiRegex.matchEntire(kind)
            when {
                sfiMatch != null -> {
                    records.put(JSONObject()
                        .put("sfi", sfiMatch.groupValues[1].toInt(16))
                        .put("record", sfiMatch.groupValues[2].toInt())
                        .put("hex", hex(bytes)))
                    tlvValues(bytes, tlvs)
                }
                kind == "EMV_FCI" || kind == "EMV_PPSE" -> tlvValues(bytes, tlvs)
                else -> dataRegex.matchEntire(kind)?.let { dm ->
                    getData.put(dm.groupValues[1].uppercase(), hex(firstTlvValue(bytes)))
                }
            }
            // LOG records are kept as blobs only: EMVy records need an SFI and these carry none.
        }

        val cardholder = JSONObject()
        tlvs["5A"]?.let { pan -> cardholder.put("pan", pan.trimEnd('F')) }
        tlvs["57"]?.let { t2 ->
            cardholder.put("track2", t2)
            if (!cardholder.has("pan")) {
                val digits = t2.takeWhile { it in '0'..'9' }
                if (digits.length >= 13) cardholder.put("pan", digits)
            }
            val d = t2.indexOfFirst { it == 'D' || it == 'd' }
            if (d >= 0 && d + 4 <= t2.length && !cardholder.has("expiry_track2")) {
                cardholder.put("expiry_track2", t2.substring(d + 1, d + 5))
            }
        }
        tlvs["5F24"]?.let { exp -> cardholder.put("expiry", exp) }
        tlvs["5F20"]?.let { name -> ascii(toBytes(name)).takeIf { it.isNotEmpty() }?.let { cardholder.put("cardholder", it) } }
        tlvs["5F34"]?.let { psn -> cardholder.put("pan_seq", psn) }

        val label = tlvs["50"]?.let { ascii(toBytes(it)) } ?: ""
        val aip = tlvs["82"]?.let { it }
        val afl = tlvs["94"]?.let { it }

        val apps = JSONArray()
        if (aid.isNotEmpty()) {
            apps.put(JSONObject()
                .put("aid", aid)
                .put("label", label)
                .put("scheme", schemeFor(aid))
                .put("source", "sigint")
                .put("aip", aip ?: JSONObject.NULL)
                .put("afl", afl ?: JSONObject.NULL)
                .put("cardholder", cardholder)
                .put("records", records)
                .put("get_data", getData))
        }
        return JSONObject()
            .put("atr", if (rawAtr.isEmpty()) "" else spaced(rawAtr))
            .put("atr_info", JSONObject())
            .put("reader", READER)
            .put("applications", apps)
            .put("blobs", blobs)
    }

    // ------------------------------------------------------------------------------ transcript -> LogSession

    private fun apduObject(command: ByteArray): JSONObject {
        val cla = command.getOrNull(0)?.toInt()?.and(0xff) ?: 0
        val ins = command.getOrNull(1)?.toInt()?.and(0xff) ?: 0
        val p1 = command.getOrNull(2)?.toInt()?.and(0xff) ?: 0
        val p2 = command.getOrNull(3)?.toInt()?.and(0xff) ?: 0
        var data = ""
        var le: Int? = null
        when {
            command.size < 5 -> {}
            command.size == 5 -> le = command[4].toInt() and 0xff
            else -> {
                val lc = command[4].toInt() and 0xff
                if (command.size >= 5 + lc) {
                    data = hex(command.copyOfRange(5, 5 + lc))
                    if (command.size > 5 + lc) le = command[5 + lc].toInt() and 0xff
                } else {
                    data = hex(command.copyOfRange(5, command.size))
                }
            }
        }
        return JSONObject()
            .put("cla", cla).put("ins", ins).put("p1", p1).put("p2", p2)
            .put("data", data)
            .put("le", if (le != null) le else JSONObject.NULL)
    }

    /**
     * Writes the transcript as an EMVy session: sessions/<sid>.json plus its lines appended to
     * sessions/sessions.hexlog. Returns the session id, or "" when there was nothing to write.
     * Only exchanges with a response (at least the status word) are recorded.
     */
    fun writeSession(dir: File, transcript: List<Reader.Exchange>, atrHex: String?): String {
        val exchanges = transcript.filter { it.response != null && it.response.size >= 2 }
        if (exchanges.isEmpty()) return ""
        ensureProject(dir)
        val sid = UUID.randomUUID().toString().replace("-", "").take(8)
        val started = isoNow()
        val arr = JSONArray()
        val log = StringBuilder()
        log.append("# session $sid  started=$started  reader=$READER")
        if (!atrHex.isNullOrEmpty()) log.append("  atr=${atrHex.uppercase()}")
        log.append("\n")
        var cumulative = 0.0
        for (ex in exchanges) {
            val resp = ex.response!!
            val data = resp.copyOfRange(0, resp.size - 2)
            val sw1 = resp[resp.size - 2].toInt() and 0xff
            val sw2 = resp[resp.size - 1].toInt() and 0xff
            arr.put(JSONObject()
                .put("command", apduObject(ex.command))
                .put("response", JSONObject().put("data", hex(data)).put("sw1", sw1).put("sw2", sw2))
                .put("t_ms", ex.tMs.toDouble())
                .put("notes", JSONArray()))
            cumulative += ex.tMs.coerceAtLeast(0).toDouble()
            val t = "%05d".format(Math.round(cumulative))
            log.append("$t  C  [$sid]  ${spaced(hex(ex.command))}\n")
            log.append("$t  R  [$sid]  ${spaced(hex(data) + "%02X%02X".format(sw1, sw2))}\n")
        }
        log.append("# end $sid  closed=$started\n")
        val session = JSONObject()
            .put("sid", sid)
            .put("started", started)
            .put("closed", started)
            .put("reader", READER)
            .put("atr", (atrHex ?: "").uppercase())
            .put("exchanges", arr)
        File(File(dir, "sessions"), "$sid.json").writeText(session.toString(2))
        File(File(dir, "sessions"), "sessions.hexlog").appendText(log.toString())
        return sid
    }

    /** Exports a read card (and its live transcript, when there is one) into the EMVy project. */
    fun exportCard(context: Context, captureFile: File?, transcript: List<Reader.Exchange>): String {
        val dir = projectDir(context)
        ensureProject(dir)
        val out = StringBuilder()
        val stamp = stamp()
        var capture: JSONObject? = null
        if (captureFile != null && captureFile.isFile) {
            capture = runCatching { JSONObject(captureFile.readText()) }.getOrNull()
        }
        if (capture != null) {
            val uid = metaOf(capture)["uid"]?.take(8)?.ifEmpty { null } ?: "card"
            val name = "$stamp-$uid"
            val dump = cardDump(capture)
            val captureOut = File(File(dir, "captures"), "$name.json")
            captureOut.writeText(dump.toString(2))
            out.append("captura  $name.json\n")
            if (captureFile != null && captureFile.isFile) {
                runCatching { captureFile.copyTo(File(File(dir, "artifacts"), "$name-raw.json"), overwrite = true) }
            }
            val atr = metaOf(capture)["atr"] ?: metaOf(capture)["ats"]
            if (transcript.isNotEmpty()) {
                val sid = writeSession(dir, transcript, atr)
                if (sid.isNotEmpty()) out.append("sesión   $sid.json\n")
            }
        } else if (transcript.isNotEmpty()) {
            val sid = writeSession(dir, transcript, null)
            if (sid.isNotEmpty()) out.append("sesión   $sid.json\n")
        }
        if (out.isEmpty()) return ""
        out.append("carpeta  ${dir.absolutePath}")
        return out.toString()
    }

    /** Exports a raw APDU console transcript as an EMVy session. */
    fun exportSession(context: Context, transcript: List<Reader.Exchange>, atrHex: String?): String {
        val dir = projectDir(context)
        val sid = writeSession(dir, transcript, atrHex)
        return if (sid.isEmpty()) "" else "sesión   $sid.json\ncarpeta  ${dir.absolutePath}"
    }
}
