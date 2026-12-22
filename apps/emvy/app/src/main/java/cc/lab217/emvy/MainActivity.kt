package cc.lab217.emvy

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/**
 * EMVy Controller for the Clip Total 3: an EMV card reader (contact chip, contactless and
 * magnetic stripe) with application discovery, full TLV explorer, security assessment, flag
 * search, APDU console, chip + NIP, SAM/PSAM probe and EMVy project export.
 *
 * The card sessions live in Lab Master's POSIL agent (see [Agent]); this app is an ordinary
 * (`untrusted_app`) package and reaches 127.0.0.1:9091 over loopback.
 */
class MainActivity : Activity() {
    private lateinit var content: LinearLayout
    private var screen = "home"
    private var bridge: Boolean? = null
    private var shown: Reader.ReadResult? = null
    private var shownSaved: Store.Saved? = null
    private var scanSeq = 0
    private var loadingBridge = false

    // APDU console state (survives screen rebuilds)
    private var consoleTarget: Target = Target.NFC
    private var consoleDraft = ""
    private var consoleOut = ""
    private var consoleStatus = ""
    private var consoleMutations: List<ByteArray> = emptyList()
    private var consoleTranscript: List<Exchange> = emptyList()
    private var consoleAtr: String? = null
    private var consoleAllowPin = false

    // SAM probe output
    private var samOut = ""

    // SIM / USIM screen state
    private var simDump: Sim.Dump? = null
    private var simInfo: Sim.Info? = null
    private var simAids: List<Sim.AidProbe>? = null
    private var simStatus = ""
    private var simFidDraft = ""
    private var simApduDraft = ""
    private var simApduOut = ""
    private var simSource = ""

    // Configuration drafts (kept between screen rebuilds until saved/reset)
    private var cfgLoaded = false
    private var cfgProfileText = ""
    private var cfgAidsText = ""
    private var cfgPresetsText = ""
    private var cfgFlagsText = ""
    private var cfgCaText = ""

    // Chip + NIP state (digits never leave this object; cleared after submitting)
    private var pinDigits = StringBuilder()
    private var pinAid: String? = null
    private var pinResult: Reader.PinResult? = null
    private var pinBusy = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Pal.VOID
        window.navigationBarColor = Pal.VOID
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(40))
        }
        content.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(dp(16), dp(20) + bars.top, dp(16), dp(40) + bars.bottom)
            insets
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Pal.VOID)
            addView(content)
            isFillViewport = true
        })
        /* Debug aids: --ez scan true, --ez console true, --ez pin true */
        when {
            intent?.getBooleanExtra("scan", false) == true -> showScan()
            intent?.getBooleanExtra("console", false) == true -> showApduConsole()
            intent?.getBooleanExtra("pin", false) == true -> showPinPad(null)
            intent?.getBooleanExtra("sim", false) == true -> showSim()
            intent?.getBooleanExtra("config", false) == true -> showConfig()
            else -> showHome()
        }
    }

    override fun onResume() {
        super.onResume()
        if (screen == "home") refreshBridge()
    }

    private fun refreshBridge() {
        if (loadingBridge) return
        loadingBridge = true
        thread(name = "bridge-check") {
            val up = Agent.status()
            runOnUiThread {
                loadingBridge = false
                if (bridge != up) {
                    bridge = up
                    if (screen == "home") showHome()
                }
            }
        }
    }

    // -------------------------------------------------------------------------------------- home

    private fun showHome() {
        scanSeq++
        screen = "home"
        content.removeAllViews()
        content.addView(label("EMVY CONTROLLER", 32f, Pal.TEXT, Weight.BOLD, 0.08f))
        content.addView(label("LECTOR EMV · CLIP TOTAL 3 · LAB217", 10f, Pal.MUTED, Weight.MONO, 0.1f).pad(top = 4))
        if (bridge == null) refreshBridge()

        val accent = when (bridge) {
            true -> Pal.ACCENT
            false -> Pal.DANGER
            null -> Pal.LINE
        }
        val bridgeText = when (bridge) {
            true -> "activo"
            false -> "sin respuesta"
            null -> "comprobando…"
        }
        content.addView(plate(accent) {
            addView(header("PUENTE DE LECTORES"))
            addView(label("Lab Master · agente POSIL 127.0.0.1:9091", 11f, Pal.MUTED, Weight.MONO).pad(top = 8))
            addView(label(bridgeText, 16f, if (bridge == true) Pal.ACCENT else if (bridge == false) Pal.DANGER else Pal.MUTED, Weight.BOLD).pad(top = 4))
            addView(label("La imagen no incluye esta app en posrelay: las lecturas pasan por el puente de Lab Master. Activa su mosaico AGENTE.", 11f, Pal.FAINT).pad(top = 8))
            if (bridge == false) addView(button("ABRIR LAB MASTER", false) { openLabMaster() }, below(10))
        }, below(16))

        content.addView(button("LEER TARJETA", true) { showScan() }, below(12))
        content.addView(button("SIM / USIM", false) { showSim() }, below(10))
        content.addView(button("CONSOLA APDU", false) { showApduConsole() }, below(10))
        content.addView(button("CAPTURAS (${Store.listCaptures(this).size})", false) { showCaptures() }, below(10))
        content.addView(button("SAM / PSAM", false) { showSam() }, below(10))
        content.addView(button("CONFIGURACIÓN", false) { showConfig() }, below(10))
        content.addView(note("Solo tarjetas y equipos propios, en laboratorio. Lector: no abre transacciones ni envía GENERATE AC (bloqueo de tarjetas). EMV + NFC (Calypso, NDEF) + SIM/USIM."), below(16))
    }

    private fun openLabMaster() {
        val intent = packageManager.getLaunchIntentForPackage(Agent.LABMASTER_PACKAGE)
        if (intent != null) startActivity(intent) else toast("Lab Master no está instalado en esta terminal")
    }

    // -------------------------------------------------------------------------------------- scan

    private fun showScan() {
        screen = "scan"
        val gen = ++scanSeq
        content.removeAllViews()
        content.addView(backLink("INICIO") { showHome() })
        content.addView(label("LEYENDO…", 26f, Pal.TEXT, Weight.BOLD, 0.08f))
        val stage = label("Abriendo el lector…", 13f, Pal.ACCENT, Weight.MONO).pad(top = 12)
        content.addView(stage)
        content.addView(label(
            "Primero la ranura del chip; si está vacía, la terminal espera 25 s una tarjeta sin contacto o un deslizamiento de banda, a la vez.",
            12f, Pal.MUTED,
        ).pad(top = 14))
        thread(name = "read") {
            try {
                val settings = Settings.load(applicationContext)
                val result = Reader.scan(settings) { st -> runOnUiThread { if (gen == scanSeq && screen == "scan") stage.text = st } }
                val saved = Store.saveRead(applicationContext, result)
                runOnUiThread {
                    if (gen != scanSeq) return@runOnUiThread
                    shown = result
                    shownSaved = saved
                    showCard(result, saved, null)
                }
            } catch (e: Reader.Failure) {
                runOnUiThread { if (gen == scanSeq) showFailure(e.message ?: "Sin lectura") }
            } catch (e: Exception) {
                runOnUiThread { if (gen == scanSeq) showFailure("Fallo inesperado: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    private fun showFailure(message: String) {
        screen = "failure"
        content.removeAllViews()
        content.addView(backLink("INICIO") { showHome() })
        content.addView(label("SIN LECTURA", 26f, Pal.DANGER, Weight.BOLD, 0.08f))
        content.addView(plate(Pal.DANGER) {
            addView(header("NO SE PUDO LEER"))
            addView(label(message, 14f, Pal.TEXT).pad(top = 10))
        }, below(14))
        content.addView(button("REINTENTAR", true) { showScan() }, below(12))
    }

    // -------------------------------------------------------------------------------------- card

    private fun kindLabel(kind: String): String = when (kind) {
        "chip" -> "CHIP (CONTACTO)"
        "nfc" -> "SIN CONTACTO"
        "banda" -> "BANDA MAGNÉTICA"
        "tarjeta" -> "TARJETA"
        else -> kind.uppercase()
    }

    private fun firstAid(dump: CardDump): String? = dump.applications.firstOrNull()?.aid

    private fun showCard(result: Reader.ReadResult, saved: Store.Saved?, loadedName: String?) {
        scanSeq++
        screen = "card"
        shown = result
        shownSaved = saved
        val settings = Settings.load(this)
        content.removeAllViews()
        content.addView(backLink("INICIO") { showHome() })
        content.addView(label("TARJETA · ${kindLabel(result.kind)}", 24f, Pal.TEXT, Weight.BOLD, 0.06f))
        loadedName?.let { name ->
            content.addView(label("captura guardada  ${name.removeSuffix(".json")}", 11f, Pal.FAINT, Weight.MONO).pad(top = 6))
        }
        if (saved?.capture != null) {
            val s = buildString {
                append("exportada  captures/${saved.capture.name}")
                saved.sessionId?.let { append("\nsesión  sessions/$it.json") }
            }
            content.addView(label(s, 11f, Pal.FAINT, Weight.MONO).pad(top = 6))
        }

        // actions
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (result.kind != "banda") {
            actions.addView(button("AUTORIZAR CON NIP", false) { showPinPad(firstAid(result.dump)) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        }
        actions.addView(button("IMPRIMIR RESUMEN", false) { printSummary(result) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(actions, below(12))

        val dump = result.dump
        // ---- overview
        if (result.kind == "banda") renderSwipe(result) else renderEmvOverview(result)

        // ---- applications
        for ((i, app) in dump.applications.withIndex()) {
            content.addView(plate {
                addView(header("APLICACIÓN ${i + 1} · ${app.scheme.uppercase()}"))
                addView(label(app.label.ifEmpty { "(sin etiqueta)" }, 17f, Pal.TEXT, Weight.BOLD).pad(top = 6))
                addView(label("AID ${app.aid}", 11f, Pal.MUTED, Weight.MONO).pad(top = 4))
                addView(label("origen ${app.source.ifEmpty { "—" }}", 11f, Pal.FAINT, Weight.MONO).pad(top = 2))
                app.aip?.let { hex ->
                    val flags = Hex.bytesOrNull(hex)?.let { Bits.setFlags(Bits.decodeAip(it)).joinToString(", ") } ?: ""
                    addView(field("AIP", "$hex\n$flags"))
                }
                app.afl?.let { addView(field("AFL", it)) }
                addView(field("REGISTROS", app.records.joinToString("  ") { "S${it.sfi}/R${it.record}" }.ifEmpty { "—" }))
                if (app.getData.isNotEmpty()) {
                    val lines = app.getData.entries.joinToString("\n") { (k, v) -> "$k ${Tags.name(k)}: ${interpretTag(k, v)}" }
                    addView(field("GET DATA", lines))
                }
                if (app.cardholder.isNotEmpty()) cardholderBlocks(app.cardholder)
            }, below(12))
        }
        if (dump.applications.isEmpty() && result.kind != "banda") {
            content.addView(plate(Pal.ACCENT) {
                addView(header("SIN APLICACIONES EMV"))
                addView(label("La tarjeta respondió al lector pero no a PPSE/PSE ni a la lista pública de AIDs (ver abajo Calypso / NDEF si los tiene).", 13f, Pal.MUTED).pad(top = 8))
                if (result.kind == "chip") {
                    addView(label("Si es una SIM en la ranura del chip, se puede leer aquí mismo.", 12f, Pal.MUTED).pad(top = 8))
                    addView(button("LEER COMO SIM", false) { showSim(); simChipRead() }, below(10))
                }
            }, below(12))
        }

        // ---- non-EMV NFC: Calypso transport card and NDEF Type 4
        if (result.kind != "banda") {
            renderCalypso(dump)
            renderNdef(dump)
        }

        // ---- full TLV data
        content.addView(sectionTitle("DATOS EMV COMPLETOS"))
        dump.blobHex("PPSE")?.let { hex -> Hex.bytesOrNull(hex)?.let { tlvBlock("PPSE", TlvCodec.parse(it)) } }
        for (app in dump.applications) {
            dump.blobHex("${app.aid}:FCI")?.let { hex -> Hex.bytesOrNull(hex)?.let { tlvBlock("${app.aid} · FCI", TlvCodec.parse(it)) } }
            dump.blobHex("${app.aid}:GPO")?.let { hex -> Hex.bytesOrNull(hex)?.let { tlvBlock("${app.aid} · GPO", TlvCodec.parse(it)) } }
            for (r in app.records) tlvBlock("${app.aid} · SFI ${r.sfi} REC ${r.record}", r.tlvs)
            if (app.getData.isNotEmpty()) {
                tlvBlock("${app.aid} · GET DATA", app.getData.map { Tlv(it.key, Hex.bytesOrNull(it.value) ?: ByteArray(0)) })
            }
        }

        // ---- security
        if (dump.applications.isNotEmpty()) {
            content.addView(sectionTitle("SEGURIDAD"))
            for (app in dump.applications) {
                val a = Analyze.assess(dump.tlvsOf(app), rid = app.aid.take(10), caKeys = settings.caKeys)
                content.addView(plate {
                    addView(header("${app.scheme.uppercase()} · ${app.aid}"))
                    for ((heading, value) in a.report()) {
                        addView(label(heading.uppercase(), 10f, Pal.ACCENT, Weight.SEMIBOLD, 0.12f).pad(top = 10))
                        addView(label(value, 13f, Pal.TEXT).apply { setTextIsSelectable(true) }.pad(top = 2))
                    }
                }, below(12))
            }
            // transaction log
            for (app in dump.applications) {
                val fci = dump.blobHex("${app.aid}:FCI")?.let { Hex.bytesOrNull(it) }?.let { TlvCodec.parse(it) } ?: emptyList()
                val rows = Emv.decodeLog(fci, app.getData, app.records)
                if (rows.isNotEmpty()) {
                    content.addView(plate {
                        addView(header("MOVIMIENTOS · ${app.scheme.uppercase()}"))
                        for (r in rows) {
                            val line = "R${r.record}  " + r.fields.joinToString(" · ") { "${it.tag} ${it.interpret()}" }
                            addView(label(line, 12f, Pal.TEXT, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 6))
                        }
                    }, below(12))
                }
            }
        }

        // ---- flags
        val hits = Search.search(dump.blobs, settings.flagPatternsList())
        content.addView(sectionTitle("FLAGS"))
        content.addView(plate {
            addView(header("BÚSQUEDA SOBRE ${dump.blobs.size} BLOBS"))
            if (hits.isEmpty()) {
                addView(label("Sin coincidencias (flag{…}, ctf{…}, XXX{…}, FLAG-… + patrones de CONFIGURACIÓN).", 12f, Pal.MUTED).pad(top = 8))
            } else {
                for (h in hits) addView(label("• ${h.source} · ${h.match}  [${h.where}]\n  …${h.context}…", 12f, Pal.TEXT, Weight.MONO).pad(top = 6))
            }
        }, below(12))
        content.addView(note("La captura completa (blobs crudos, registros, GET DATA) quedó en el proyecto EMVy de la app."), below(14))
    }

    private fun renderEmvOverview(result: Reader.ReadResult) {
        val dump = result.dump
        val first = dump.applications.firstOrNull()
        val merged = LinkedHashMap<String, String>()
        dump.applications.forEach { app -> app.cardholder.forEach { (k, v) -> if (!merged.containsKey(k)) merged[k] = v } }
        content.addView(plate(Pal.ACCENT) {
            addView(header("RESUMEN"))
            if (merged.isEmpty() && first == null) {
                addView(label("Sin datos de titular en la lectura.", 13f, Pal.MUTED).pad(top = 8))
            }
            if (merged.isNotEmpty()) cardholderBlocks(merged, schemeHint = first?.scheme)
            val lines = ArrayList<Pair<String, String>>()
            lines.add("VÍA" to kindLabel(result.kind))
            if (dump.atr.isNotEmpty()) lines.add("ATR/ATS" to dump.atr)
            dump.atrInfo["uid"]?.let { lines.add("UID" to it) }
            if (dump.atrInfo["atqb"].isNullOrEmpty()) {
                dump.atrInfo["atqa"]?.let { lines.add("ATQA" to it) }
                dump.atrInfo["sak"]?.let { lines.add("SAK" to it) }
            } else {
                dump.atrInfo["atqb"]?.let { lines.add("ATQB (tipo B)" to it) }
            }
            for (app in dump.applications) {
                app.getData["9F7F"]?.let { lines.add("CPLC (chip)" to it) }
            }
            for ((k, v) in lines) addView(field(k, v))
        }, below(12))
    }

    private fun renderSwipe(result: Reader.ReadResult) {
        val tracks = result.tracks
        val t1 = tracks.getOrNull(0)?.let { Track.parseTrack1(it) }
        val t2 = tracks.getOrNull(1)?.let { Track.parseTrack2(it) }
        val t3 = tracks.getOrNull(2)?.let { Track.parseTrack3(it) }
        val pan = t2?.pan ?: t1?.pan ?: t3?.pan
        content.addView(plate(Pal.ACCENT) {
            addView(header("RESUMEN DE BANDA"))
            if (pan != null) {
                addView(field("RED", Aids.panScheme(pan)))
                addView(field("NÚMERO", pan.chunked(4).joinToString(" ")))
            }
            (t2?.expiry ?: t1?.expiry)?.let { if (it.isNotEmpty()) addView(field("CADUCA (YYMM)", it)) }
            t1?.name?.takeIf { it.isNotEmpty() }?.let { addView(field("TITULAR (PISTA 1)", it.replace('/', ' '))) }
            val sc = t2?.serviceCode ?: t1?.serviceCode
            if (!sc.isNullOrEmpty()) addView(field("SERVICE CODE", "$sc · ${Track.serviceCodeText(sc)}"))
            pan?.let { addView(field("LUHN", if (Track.luhn(it)) "válido" else "INVÁLIDO")) }
            addView(field("PISTAS", tracks.mapIndexed { i, t -> if (t.isNotEmpty()) "T${i + 1} (${t.length} B)" else null }.filterNotNull().joinToString(" · ").ifEmpty { "—" }))
        }, below(12))
        for ((i, t) in tracks.withIndex()) {
            if (t.isEmpty()) continue
            content.addView(plate {
                addView(header("PISTA ${i + 1} · CRUDA"))
                addView(label(t, 12f, Pal.TEXT, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 8))
            }, below(12))
        }
    }

    private fun LinearLayout.cardholderBlocks(ch: Map<String, String>, schemeHint: String? = null) {
        val pan = ch["pan"]
        if (pan != null) {
            addView(field("RED", schemeHint?.takeIf { it.isNotEmpty() && it != "Desconocido" } ?: Aids.panScheme(pan)))
            addView(field("NÚMERO", pan.filter { it.isDigit() }.chunked(4).joinToString(" ")))
        }
        (ch["expiry"] ?: ch["expiry_track2"])?.let { addView(field("CADUCA (YYMMDD)", it)) }
        ch["cardholder"]?.takeIf { it.isNotEmpty() }?.let { addView(field("TITULAR", it)) }
        ch["pan_seq"]?.let { addView(field("SERIE (PAN SEQ)", it)) }
        ch["service_code"]?.let { addView(field("SERVICE CODE", "$it · ${Track.serviceCodeText(it)}")) }
        ch["track2"]?.let { addView(field("PISTA 2 EQUIV (57)", it)) }
    }

    private fun renderCalypso(dump: CardDump) {
        val r = Calypso.fromBlobs(dump.blobs) ?: return
        if (r.isEmpty) return
        content.addView(sectionTitle("TRANSPORTE / CALYPSO"))
        content.addView(plate(Pal.ACCENT) {
            addView(header("CALYPSO · TISC (CDMX)"))
            addView(label("Lectura libre por ISO 14443-B: saldo, últimos movimientos y ficheros. Escribir exige el SAM del operador.", 11f, Pal.FAINT).pad(top = 6))
            for ((heading, value) in Calypso.report(r)) {
                addView(label(heading.uppercase(), 10f, Pal.ACCENT, Weight.SEMIBOLD, 0.12f).pad(top = 10))
                addView(label(value, 12f, Pal.TEXT, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 2))
            }
        }, below(12))
    }

    private fun renderNdef(dump: CardDump) {
        val r = Ndef.fromBlobs(dump.blobs) ?: return
        content.addView(sectionTitle("NDEF / NFC FORUM"))
        content.addView(plate(Pal.ACCENT) {
            addView(header("TAG NDEF TYPE 4"))
            r.cc?.let { addView(field("CAPABILITY CONTAINER", Hex.of(it))) }
            if (r.records.isEmpty()) {
                addView(label(r.note.ifEmpty { "Sin registros NDEF." }, 12f, Pal.MUTED).pad(top = 8))
            } else {
                for ((i, rec) in r.records.withIndex()) {
                    addView(label("REGISTRO ${i + 1} · ${Ndef.tnfName(rec.tnf)} · ${rec.type}", 10f, Pal.ACCENT, Weight.SEMIBOLD, 0.12f).pad(top = 10))
                    addView(label(rec.summary, 13f, Pal.TEXT).apply { setTextIsSelectable(true) }.pad(top = 2))
                    addView(label("payload ${Hex.of(rec.payload)}", 11f, Pal.MUTED, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 2))
                }
            }
            if (r.raw.isNotEmpty()) addView(field("NDEF CRUDO", Hex.of(r.raw)))
            if (r.note.isNotEmpty()) addView(label(r.note, 11f, Pal.MUTED).pad(top = 8))
        }, below(12))
    }

    private fun sectionTitle(title: String): View = header(title, Pal.ACCENT).apply {
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(18)
        lp.bottomMargin = dp(8)
        layoutParams = lp
    }

    private fun tlvBlock(title: String, tlvs: List<Tlv>) {
        if (tlvs.isEmpty()) return
        val block = plate {
            addView(header(title))
            for (r in TlvCodec.rows(tlvs)) {
                val indent = "  ".repeat(r.depth)
                addView(label("$indent${r.tag} · ${r.name}", 10f, Pal.MUTED, Weight.MONO).pad(top = 8))
                val value = if (r.interpret.isNotEmpty()) "${r.hex}\n→ ${r.interpret}" else r.hex
                addView(label(value, 12f, Pal.TEXT, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 2))
            }
        }
        content.addView(block, below(10))
    }

    private fun interpretTag(tag: String, hexValue: String): String {
        val b = Hex.bytesOrNull(hexValue) ?: return hexValue
        return when (tag.uppercase()) {
            "9F36", "9F13", "9F17" -> {
                val dec = b.fold(0) { acc, x -> (acc shl 8) or (x.toInt() and 0xFF) }
                "$hexValue ($dec)"
            }
            "9F4F" -> "${TlvCodec.parseDol(b).size} campos: " + TlvCodec.parseDol(b).joinToString(" ") { "${it.first}/${it.second}" }
            else -> Tlv(tag, b).interpret()
        }
    }

    private fun printSummary(result: Reader.ReadResult) {
        thread(name = "print") {
            val text = Reader.receiptText(result)
            val msg = try {
                val r = Agent.print(text)
                if (r.optBoolean("ok")) "Resumen enviado a la impresora" else "La impresora respondió: ${r.optString("error")}"
            } catch (e: Exception) {
                "No se pudo imprimir: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread { toast(msg) }
        }
    }

    // -------------------------------------------------------------------------------------- APDU console

    private fun showApduConsole() {
        scanSeq++
        screen = "console"
        content.removeAllViews()
        content.addView(backLink("INICIO") { showHome() })
        content.addView(label("CONSOLA APDU", 26f, Pal.TEXT, Weight.BOLD, 0.08f))
        content.addView(label("// DESTINO", 10f, Pal.MUTED, Weight.MONO, 0.14f).pad(top = 12))

        val cards = listOf(Target.CHIP, Target.NFC)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((i, t) in cards.withIndex()) {
            row1.addView(targetKey(t), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i < cards.size - 1) marginEnd = dp(8)
            })
        }
        content.addView(row1, below(6))
        val sams = listOf(Target.SAM1, Target.SAM2, Target.SAM3, Target.SAM4)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((i, t) in sams.withIndex()) {
            row2.addView(targetKey(t), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i < sams.size - 1) marginEnd = dp(8)
            })
        }
        content.addView(row2, below(6))
        content.addView(label(
            "${if (consoleAllowPin) "[x]" else "[ ]"}  PERMITIR VERIFY NIP en claro (00 20 00 80 08 …)",
            12f, if (consoleAllowPin) Pal.TEXT else Pal.MUTED, Weight.MONO,
        ).apply {
            background = shape(if (consoleAllowPin) Pal.RAISED else Pal.PANEL, if (consoleAllowPin) Pal.ACCENT else Pal.LINE)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            setOnClickListener { consoleAllowPin = !consoleAllowPin; showApduConsole() }
        }, below(8))

        val input = EditText(this).apply {
            setTextColor(Pal.TEXT)
            setHintTextColor(Pal.FAINT)
            hint = "00A404000E325041592E5359532E444446303100"
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setBackgroundColor(0)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = shape(Pal.VOID, Pal.LINE)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            minLines = 2
            maxLines = 6
            if (consoleDraft.isNotEmpty()) {
                setText(consoleDraft)
                setSelection(consoleDraft.length)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    consoleDraft = s?.toString() ?: ""
                }
            })
        }
        content.addView(input, below(10))

        // preset chips
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((name, hex) in Settings.load(this).presetsList()) {
            strip.addView(chip(name) {
                input.setText(hex)
                input.setSelection(hex.length)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            })
        }
        content.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        }, below(10))

        // actions
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(button("ENVIAR", true) { sendConsole(input.text.toString()) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        actions.addView(button("MUTACIONES", false) {
            if (consoleTarget.isSam) {
                consoleStatus = "Las mutaciones son para tarjetas: elige CHIP o NFC."
                showApduConsole()
                return@button
            }
            val token = input.text.toString().split(Regex("\\s+")).firstOrNull { it.isNotEmpty() }
            val base = token?.let { Hex.bytesOrNull(it) }
            if (base == null || base.size < 4) {
                consoleStatus = "Escribe una APDU hex (mínimo 4 bytes) para mutarla."
                showApduConsole()
                return@button
            }
            consoleMutations = ApduMutations.generate(base, allowPin = consoleAllowPin && consoleTarget.isCard)
            consoleStatus = "${consoleMutations.size} mutaciones generadas (el bloqueo de tarjetas las filtra)."
            showApduConsole()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(actions, below(10))

        if (consoleMutations.isNotEmpty()) {
            content.addView(plate {
                addView(header("MUTACIONES", Pal.MUTED, consoleMutations.size.toString().padStart(2, '0')))
                addView(label("Toca una para cargarla en el campo. Barrido de CLA/INS/P1/P2/Le más 12 al azar.", 11f, Pal.FAINT).pad(top = 6))
                for ((i, m) in consoleMutations.withIndex()) {
                    val hex = Hex.of(m)
                    val row = label("%02d  %s".format(i + 1, hex), 11f, Pal.TEXT, Weight.MONO).apply {
                        background = shape(Pal.RAISED, Pal.LINE_DIM)
                        setPadding(dp(8), dp(6), dp(8), dp(6))
                        isClickable = true
                        setOnClickListener {
                            input.setText(hex)
                            input.setSelection(hex.length)
                        }
                    }
                    addView(row, below(4))
                }
                val rowA = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                rowA.addView(button("ENVIAR TODAS (${consoleMutations.size})", true) {
                    sendConsole(consoleMutations.joinToString(" ") { Hex.of(it) })
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
                rowA.addView(button("LIMPIAR", false) {
                    consoleMutations = emptyList()
                    consoleStatus = ""
                    showApduConsole()
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(rowA, below(10))
            }, below(10))
        }

        if (consoleStatus.isNotEmpty()) {
            content.addView(label(consoleStatus, 12f, Pal.MUTED, Weight.MONO).pad(top = 8))
        }

        if (consoleOut.isNotEmpty()) {
            content.addView(plate(Pal.ACCENT) {
                addView(header("SALIDA", Pal.MUTED))
                addView(label(consoleOut, 12f, Pal.TEXT, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 8))
            }, below(10))
        }

        if (consoleTranscript.isNotEmpty()) {
            content.addView(button("EXPORTAR SESIÓN A EMVY", false) {
                thread(name = "export-session") {
                    val sid = try {
                        Store.saveSession(applicationContext, consoleTranscript, consoleAtr)
                    } catch (e: Exception) {
                        ""
                    }
                    runOnUiThread {
                        consoleStatus = if (sid.isNotEmpty()) "Sesión exportada: sessions/$sid.json" else "No hay intercambios con respuesta para exportar."
                        showApduConsole()
                    }
                }
            }, below(10))
        }
        content.addView(note("APDUs de tarjeta pasan por el bloqueo (PIN y GENERATE AC negados; con PERMITIR VERIFY solo se admite el VERIFY offline en claro 00 20 00 80 08 …). En SAM 1..4 van crudos: una escritura puede cambiar sus claves o su estado. Las mutaciones usan la primera APDU del campo."), below(12))
    }

    private fun targetKey(t: Target): TextView = label(t.label, 12f, if (consoleTarget == t) Pal.ACCENT else Pal.MUTED, Weight.BOLD, 0.08f).apply {
        background = shape(if (consoleTarget == t) Pal.RAISED else Pal.PANEL, if (consoleTarget == t) Pal.ACCENT else Pal.LINE)
        gravity = Gravity.CENTER
        setPadding(dp(6), dp(12), dp(6), dp(12))
        isClickable = true
        setOnClickListener {
            consoleTarget = t
            showApduConsole()
        }
    }

    private fun chip(name: String, action: () -> Unit): TextView = label(name, 11f, Pal.TEXT, Weight.MONO).apply {
        background = shape(Pal.PANEL, Pal.LINE)
        setPadding(dp(10), dp(8), dp(10), dp(8))
        isClickable = true
        setOnClickListener { action() }
    }

    private fun sendConsole(text: String) {
        val commands = text.split(Regex("\\s+")).mapNotNull { tok ->
            val clean = tok.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.uppercase()
            if (clean.length >= 8 && clean.length % 2 == 0) clean else null
        }
        if (commands.isEmpty()) {
            consoleStatus = "Escribe al menos una APDU hex (mínimo 4 bytes)."
            showApduConsole()
            return
        }
        val target = consoleTarget
        consoleStatus = "ENVIANDO ${commands.size}…"
        showApduConsole()
        thread(name = "console") {
            val res = try {
                Reader.raw(target, commands, waitMs = 8_000, allowPin = consoleAllowPin && target.isCard) { st -> runOnUiThread { consoleStatus = st; if (screen == "console") showApduConsole() } }
            } catch (e: Exception) {
                Reader.RawResult(emptyList(), null, null, "Fallo: ${e.message ?: e.javaClass.simpleName}")
            }
            runOnUiThread {
                val sb = StringBuilder()
                for (ex in res.exchanges) {
                    sb.append("> ").append(Hex.ofSpaced(ex.command)).append('\n')
                    if (ex.response.size >= 2) {
                        val data = ex.response.copyOfRange(0, ex.response.size - 2)
                        val sw1 = ex.response[ex.response.size - 2].toInt() and 0xFF
                        val sw2 = ex.response[ex.response.size - 1].toInt() and 0xFF
                        val sw = "%02X%02X".format(sw1, sw2)
                        sb.append("< ")
                        if (data.isNotEmpty()) sb.append(Hex.ofSpaced(data)).append(' ')
                        sb.append(sw).append("  ").append(ApduCommands.statusWord(sw1, sw2)).append('\n')
                    } else {
                        sb.append("< (sin respuesta)\n")
                    }
                }
                res.problem?.let { sb.append("! ").append(it).append('\n') }
                res.atr?.let { sb.append("ATR ").append(it).append('\n') }
                res.uid?.let { sb.append("UID ").append(it).append('\n') }
                consoleOut = sb.toString().trimEnd()
                if (res.exchanges.isNotEmpty()) {
                    consoleTranscript = consoleTranscript + res.exchanges
                    consoleAtr = res.atr ?: consoleAtr
                }
                consoleStatus = ""
                if (screen == "console") showApduConsole()
            }
        }
    }

    // -------------------------------------------------------------------------------------- SAM

    private fun showSam() {
        scanSeq++
        screen = "sam"
        content.removeAllViews()
        content.addView(backLink("INICIO") { showHome() })
        content.addView(label("SAM / PSAM", 26f, Pal.TEXT, Weight.BOLD, 0.08f))
        content.addView(label("// SOCKETS 1..4 · SELECT_SLOT + DETECT + OPEN", 10f, Pal.MUTED, Weight.MONO, 0.12f).pad(top = 6))
        content.addView(button("PROBAR SAM 1..4", true) {
            samOut = "Probando…"
            showSam()
            thread(name = "sam-probe") {
                val out = try {
                    Reader.samProbe().joinToString("\n") { "slot ${it.slot}: ${it.note}" }
                } catch (e: Exception) {
                    "La prueba falló: ${e.message ?: e.javaClass.simpleName}"
                }
                runOnUiThread {
                    samOut = out
                    if (screen == "sam") showSam()
                }
            }
        }, below(14))
        content.addView(plate {
            addView(header("SALIDA"))
            addView(label(samOut.ifEmpty { "Sin probar todavía." }, 12f, Pal.TEXT, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 8))
        }, below(12))
        content.addView(button("CONSOLA APDU → SAM", false) {
            consoleTarget = Target.SAM1
            consoleDraft = ""
            showApduConsole()
        }, below(10))
        content.addView(note("Probar solo detecta y, si abre, lee el ATR: no manda APDUs. En esta unidad los slots 1 y 2 detectan pero el SP responde 0xF7C4 (sin SAM física el DETECT es falso positivo)."), below(10))
    }

    // -------------------------------------------------------------------------------------- captures

    private fun showCaptures() {
        scanSeq++
        screen = "captures"
        content.removeAllViews()
        content.addView(backLink("INICIO") { showHome() })
        content.addView(label("CAPTURAS", 26f, Pal.TEXT, Weight.BOLD, 0.08f))
        content.addView(label("// PROYECTO EMVY · ${Store.PROJECT}", 10f, Pal.MUTED, Weight.MONO, 0.12f).pad(top = 6))
        val files = Store.listCaptures(this)
        if (files.isEmpty()) {
            content.addView(label("Sin capturas todavía.", 13f, Pal.MUTED).pad(top = 14))
        }
        for (f in files) {
            content.addView(label(f.name.removeSuffix(".json"), 14f, Pal.TEXT, Weight.MONO).apply {
                background = shape(Pal.PANEL, Pal.LINE)
                setPadding(dp(12), dp(14), dp(12), dp(14))
                isClickable = true
                setOnClickListener { openCapture(f) }
            }, below(8))
        }
        content.addView(note("Toca una captura para abrirla. Cada archivo es un CardDump de EMVy Controller (se copia con adb pull desde Android/data/cc.lab217.emvy/files/emvy/${Store.PROJECT}/captures)."), below(14))
    }

    private fun openCapture(file: File) {
        content.removeAllViews()
        content.addView(label("ABRIENDO…", 16f, Pal.MUTED, Weight.MONO))
        thread(name = "open-capture") {
            val dump = Store.loadCapture(file)
            runOnUiThread {
                if (dump == null) {
                    showFailure("La captura ${file.name} no se pudo leer.")
                    return@runOnUiThread
                }
                val kind = dump.atrInfo["via"] ?: if (dump.applications.isEmpty() && dump.swipeTracks().any { it.isNotEmpty() }) "banda" else "tarjeta"
                val tracks = if (kind == "banda") dump.swipeTracks() else emptyList()
                val result = Reader.ReadResult(
                    kind = kind, atr = dump.atr, uid = dump.atrInfo["uid"] ?: "",
                    atqa = dump.atrInfo["atqa"] ?: "", atqb = dump.atrInfo["atqb"] ?: "",
                    sak = null, ats = dump.atrInfo["ats"] ?: "",
                    dump = dump, tracks = tracks,
                )
                showCard(result, null, file.name)
            }
        }
    }

    // -------------------------------------------------------------------------------------- chip + NIP

    private fun showPinPad(aid: String?) {
        scanSeq++
        screen = "pin"
        pinAid = aid
        pinResult = null
        pinBusy = ""
        pinDigits = StringBuilder()
        renderPin()
    }

    private fun renderPin() {
        content.removeAllViews()
        content.addView(backLink("TARJETA") { shown?.let { showCard(it, shownSaved, null) } ?: showHome() })
        content.addView(label("AUTORIZAR CON NIP", 26f, Pal.TEXT, Weight.BOLD, 0.08f))
        content.addView(label(
            "VERIFY offline en claro (00 20 00 80 08) a la app de pago del chip o sin contacto. Si el NIP es correcto se relee la app en profundidad en la misma sesión: GPO, registros + barrido completo, GET DATA ampliado, log y GET CHALLENGE. Solo lectura. Cada fallo resta un intento: 3 fallos bloquean el PIN. El NIP no se guarda ni se registra.",
            11f, Pal.MUTED,
        ).pad(top = 6))
        val busy = pinBusy
        if (busy.isNotEmpty()) {
            content.addView(label(busy, 16f, Pal.ACCENT, Weight.MONO).pad(top = 20))
            content.addView(label("Si es sin contacto: acerca la tarjeta y déjala en el lector hasta que termine.", 12f, Pal.MUTED).pad(top = 10))
        } else {
            val dots = "•".repeat(pinDigits.length) + "_".repeat(maxOf(0, 4 - pinDigits.length))
            content.addView(label(dots, 30f, Pal.ACCENT, Weight.BOLD, 0.3f).apply { gravity = Gravity.CENTER }.pad(top = 20))
        }
        val result = pinResult
        if (result != null && busy.isEmpty()) {
            content.addView(plate(if (result.ok) Pal.ACCENT else Pal.DANGER) {
                addView(header(if (result.ok) "AUTORIZADO" else "NO AUTORIZADO"))
                addView(label(result.message, 14f, Pal.TEXT).apply { setTextIsSelectable(true) }.pad(top = 8))
                result.aid?.let { addView(label("AID $it", 11f, Pal.MUTED, Weight.MONO).pad(top = 6)) }
                result.sw?.let { addView(label("SW $it", 11f, Pal.MUTED, Weight.MONO).pad(top = 2)) }
            }, below(14))
            content.addView(button("PROBAR OTRO NIP", false) {
                pinResult = null
                pinDigits = StringBuilder()
                renderPin()
            }, below(10))
        }
        if (busy.isNotEmpty()) return
        val keys = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("⌫", "0", "OK"),
        )
        for (row in keys) {
            val rowView = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((i, k) in row.withIndex()) {
                val isOk = k == "OK"
                val key = label(k, 18f, if (isOk) Pal.VOID else Pal.TEXT, Weight.BOLD).apply {
                    background = shape(if (isOk) Pal.ACCENT else Pal.PANEL, if (isOk) Pal.ACCENT else Pal.LINE)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(16), 0, dp(16))
                    isClickable = true
                    setOnClickListener { onPinKey(k) }
                }
                rowView.addView(key, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i < row.size - 1) marginEnd = dp(8)
                })
            }
            content.addView(rowView, below(8))
        }
    }

    private fun onPinKey(k: String) {
        if (pinResult != null || pinBusy.isNotEmpty()) return
        when (k) {
            "⌫" -> if (pinDigits.isNotEmpty()) pinDigits.deleteCharAt(pinDigits.length - 1)
            "OK" -> {
                if (pinDigits.length < 4) return
                val prev = shown?.dump
                if (prev == null) {
                    pinResult = Reader.PinResult(false, "No hay una lectura de tarjeta en pantalla: vuelve a leer la tarjeta antes de autorizar.", null, null)
                    renderPin()
                    return
                }
                val pin = pinDigits.toString().toCharArray()
                pinDigits = StringBuilder()
                pinResult = null
                pinBusy = "SONDEANDO CHIP…"
                renderPin()
                thread(name = "pin") {
                    var err: String? = null
                    var out: Reader.AuthOutcome? = null
                    try {
                        out = Reader.authorizeWithPin(prev, pin, Settings.load(applicationContext)) { st ->
                            runOnUiThread {
                                pinBusy = st
                                if (screen == "pin") renderPin()
                            }
                        }
                    } catch (e: Reader.Failure) {
                        err = e.message
                    } catch (e: Exception) {
                        err = "Fallo: ${e.message ?: e.javaClass.simpleName}"
                    }
                    runOnUiThread {
                        pinBusy = ""
                        val o = out
                        if (o == null) {
                            pinResult = Reader.PinResult(false, err ?: "Sin respuesta de la tarjeta.", null, null)
                            if (screen == "pin") renderPin()
                            return@runOnUiThread
                        }
                        if (o.verified) {
                            val saved = try { Store.saveRead(applicationContext, o.result) } catch (_: Exception) { null }
                            shown = o.result
                            shownSaved = saved
                            showCard(o.result, saved, null)
                            toast("NIP correcto: relectura ampliada")
                        } else {
                            pinResult = Reader.PinResult(false, o.lines.joinToString("\n").ifEmpty { "El NIP no fue aceptado." }, null, null)
                            if (screen == "pin") renderPin()
                        }
                    }
                }
                return
            }
            else -> if (pinDigits.length < 4) pinDigits.append(k)
        }
        renderPin()
    }

    // -------------------------------------------------------------------------------------- SIM

    private fun showSim() {
        scanSeq++
        screen = "sim"
        content.removeAllViews()
        content.addView(backLink("INICIO") { showHome() })
        content.addView(label("SIM / USIM", 26f, Pal.TEXT, Weight.BOLD, 0.08f))
        content.addView(label("// ROOTD + SimHelper · TelephonyManager + canal lógico USIM (TS 31.102)", 10f, Pal.MUTED, Weight.MONO, 0.12f).pad(top = 6))

        content.addView(button("LEER SIM (INFO + FICHEROS)", true) {
            simRun("dump") { o ->
                val d = Sim.parseDump(o)
                simDump = d
                simInfo = d.info
                simAids = d.aids
                simSource = "rootd · Telefonía (SIM de la terminal) · TelephonyManager + canal lógico USIM"
                val saved = try { Store.saveSim(applicationContext, o.toString()) } catch (_: Exception) { null }
                simStatus = if (saved != null) "guardado sim/${saved.name}" else ""
            }
        }, below(10))
        content.addView(button("LEER SIM EN RANURA DE CHIP (Chip & NIP)", false) { simChipRead() }, below(10))

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(button("INFO", false) {
            simRun("info") { o -> simInfo = Sim.parseInfoResponse(o); simStatus = "info" }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        row2.addView(button("AIDs DE LA SIM", false) {
            simRun("aids") { o -> simAids = Sim.parseAidsResponse(o); simStatus = "AIDs" }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(row2, below(10))

        if (simStatus.isNotEmpty()) content.addView(label(simStatus, 11f, Pal.MUTED, Weight.MONO).pad(top = 8))
        if (simSource.isNotEmpty()) content.addView(label("fuente: $simSource", 11f, Pal.ACCENT, Weight.MONO).pad(top = 4))

        simInfo?.let { inf ->
            content.addView(plate(Pal.ACCENT) {
                addView(header("SIM"))
                addView(field("ESTADO", "${inf.stateName} (${inf.state})"))
                if (inf.iccid.isNotEmpty()) addView(field("ICCID", inf.iccid))
                if (inf.imsi.isNotEmpty()) addView(field("IMSI", inf.imsi))
                if (inf.number.isNotEmpty()) addView(field("NÚMERO (MSISDN)", inf.number))
                if (inf.operator.isNotEmpty()) addView(field("OPERADOR", "${inf.operator} · ${inf.operatorName} · ${inf.country}"))
                if (inf.cards.isNotEmpty()) addView(field("TARJETAS UICC", inf.cards.joinToString("\n") { "slot ${it.first}: ${it.second.ifEmpty { "(vacío)" }}" }))
                if (inf.subs.isNotEmpty()) addView(field("SUSCRIPCIONES", inf.subs.joinToString("\n")))
            }, below(12))
        }

        val d = simDump
        if (d != null) {
            if (d.usimError != null) content.addView(label("USIM: ${d.usimError}", 12f, Pal.DANGER).pad(top = 8))
            for (f in d.allFiles) {
                val decoded = Sim.describe(f)
                val recs = f.records.filterNot { r -> r.all { c -> c == 'F' } }   // FF-only records are empty slots
                content.addView(plate {
                    addView(header("${f.name} · ${f.fid}"))
                    if (decoded.isNotEmpty()) addView(label(decoded, 14f, Pal.TEXT, Weight.BOLD).apply { setTextIsSelectable(true) }.pad(top = 8))
                    when {
                        recs.isNotEmpty() -> addView(label(recs.joinToString("\n"), 10f, Pal.TEXT, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 6))
                        f.kind == "records" -> addView(label("(sin entradas)", 11f, Pal.FAINT).pad(top = 6))
                        f.dataHex.isNotEmpty() -> addView(label(f.dataHex, 11f, Pal.TEXT, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 6))
                        else -> addView(label("(vacío / no legible)", 11f, Pal.FAINT).pad(top = 6))
                    }
                }, below(8))
            }
        }

        simAids?.let { aids ->
            if (aids.isNotEmpty()) content.addView(plate {
                addView(header("AIDs / APPLETS DE LA SIM"))
                for (a in aids) {
                    val mark = if (a.open) "SI" else "NO"
                    addView(label("$mark  ${a.aid}  ${a.name}  (status ${a.status})", 11f, if (a.open) Pal.TEXT else Pal.MUTED, Weight.MONO).pad(top = 6))
                }
            }, below(10))
        }

        content.addView(sectionTitle("LEER EF · CONSOLA USIM"))
        content.addView(label("FID de 4 hex; 2Fxx se busca bajo el MF y el resto bajo ADF USIM. Los datos salen por el canal lógico como root.", 11f, Pal.MUTED))
        content.addView(editField("FID (p.ej. 6F07 o 2FE2)", simFidDraft) { simFidDraft = it }, below(8))
        content.addView(button("LEER EF", false) {
            val fid = Sim.normFid(simFidDraft)
            if (fid == null) { simStatus = "FID inválido (4 hex)"; showSim(); return@button }
            simRun("read $fid") { o ->
                val f = Sim.parseReadResponse(o)
                if (f == null) {
                    simStatus = "EF $fid: ${o.optString("error").ifEmpty { "no existe o no selecciona" }}"
                } else {
                    val base = simDump ?: Sim.Dump(null, emptyList(), emptyList(), emptyList(), null)
                    simDump = Sim.Dump(base.info, base.files.filter { it.fid != f.fid } + f, base.mf, base.aids, base.usimError)
                    simStatus = "EF $fid leído"
                }
            }
        }, below(10))

        content.addView(label("APDU cruda en el canal USIM (hex; p.ej. 00A4000C027FFF o 00B0000009 tras seleccionar EF).", 11f, Pal.MUTED).pad(top = 6))
        content.addView(editField("APDU (mínimo 4 bytes)", simApduDraft) { simApduDraft = it }, below(8))
        content.addView(button("ENVIAR APDU USIM", false) {
            val cmd = simApduDraft.uppercase().filter { it in "0123456789ABCDEF" }
            if (cmd.length < 8 || cmd.length % 2 != 0) { simStatus = "APDU inválida (mínimo 4 bytes hex)"; showSim(); return@button }
            simRun("apdu $cmd") { o ->
                simApduOut = if (o.optBoolean("ok")) "> $cmd\n< ${o.optString("rsp")}" else "! ${o.optString("error")}"
            }
        }, below(8))
        if (simApduOut.isNotEmpty()) content.addView(plate(Pal.ACCENT) {
            addView(header("SALIDA"))
            addView(label(simApduOut, 12f, Pal.TEXT, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 8))
        }, below(8))

        content.addView(note("La SIM se lee como root: el agente de Lab Master (mosaico AGENTE) reenvía al daemon labrootd (127.0.0.1:9092, arrancado con lab.sh rootd) y este ejecuta SimHelper por app_process. Los datos pasan por loopback y el volcado se guarda en sim/ del proyecto. Solo lectura: no se escriben ficheros ni applets."), below(12))
    }

    /** Reads a SIM/USIM placed in the contact card slot (the Chip + NIP reader). */
    private fun simChipRead() {
        simStatus = "SIM por chip: abriendo la ranura…"
        showSim()
        thread(name = "chip-sim") {
            val r = try {
                Reader.readChipSim { st -> runOnUiThread { simStatus = st; if (screen == "sim") showSim() } }
            } catch (e: Reader.Failure) {
                runOnUiThread { simStatus = "SIM por chip: ${e.message}"; if (screen == "sim") showSim() }
                return@thread
            } catch (e: Exception) {
                runOnUiThread { simStatus = "SIM por chip: fallo (${e.message ?: e.javaClass.simpleName})"; if (screen == "sim") showSim() }
                return@thread
            }
            runOnUiThread {
                simDump = Sim.Dump(null, r.files, r.mf, r.aids, r.note.ifEmpty { null })
                simAids = r.aids
                simSource = "ranura de chip (Chip & NIP) · ATR ${r.atr.ifEmpty { "—" }}"
                simStatus = if (r.isEmpty) "SIM por chip: ${r.note}" else "SIM por chip leída: ${r.files.size + r.mf.size} ficheros"
                if (screen == "sim") showSim()
            }
        }
    }

    private fun simRun(cmd: String, done: (JSONObject) -> Unit) {
        simStatus = "SIM: $cmd…"
        showSim()
        thread(name = "sim") {
            val r = try { Agent.sim(cmd) } catch (e: Exception) {
                JSONObject().put("ok", false).put("error", e.message ?: "sin agente")
            }
            runOnUiThread {
                if (!r.optBoolean("ok")) simStatus = "SIM falló: ${r.optString("error")}" else done(r)
                if (screen == "sim") showSim()
            }
        }
    }

    // -------------------------------------------------------------------------------------- config

    private fun showConfig() {
        scanSeq++
        screen = "config"
        val s = Settings.load(this)
        if (!cfgLoaded) {
            cfgProfileText = Settings.textProfile(s.profileLines())
            cfgAidsText = Settings.textAids(s.customAids)
            cfgPresetsText = Settings.textPresets(s.presets)
            cfgFlagsText = s.flagPatterns.joinToString("\n")
            cfgCaText = Settings.textCaKeys(s.caKeys)
            cfgLoaded = true
        }
        content.removeAllViews()
        content.addView(backLink("INICIO") { showHome() })
        content.addView(label("CONFIGURACIÓN", 26f, Pal.TEXT, Weight.BOLD, 0.08f))
        content.addView(label("// PERSONALIZACIÓN · GUARDADA EN LA APP", 10f, Pal.MUTED, Weight.MONO, 0.12f).pad(top = 6))

        content.addView(sectionTitle("OPCIONES DE LECTURA"))
        val toggleDefs = listOf(
            Triple("bruteForce", "Barrido de AIDs públicos", s.bruteForce),
            Triple("sweepRecords", "Barrido de registros fuera del AFL (SFI 1..31 × 16)", s.sweepRecords),
            Triple("getDataSweep", "GET DATA (ATC, PIN tries, CPLC, 0101, BF0C…)", s.getDataSweep),
            Triple("readLog", "Log de transacciones (9F4F / 9F4D)", s.readLog),
            Triple("readCalypso", "Calypso: tarjeta de movilidad (saldo, movimientos)", s.readCalypso),
            Triple("readNdef", "NDEF Type 4 (NFC Forum)", s.readNdef),
        )
        for ((key, title, on) in toggleDefs) {
            content.addView(label("${if (on) "[x]" else "[ ]"}  $title", 13f, if (on) Pal.TEXT else Pal.MUTED, Weight.MONO).apply {
                background = shape(if (on) Pal.RAISED else Pal.PANEL, if (on) Pal.ACCENT else Pal.LINE)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                isClickable = true
                setOnClickListener {
                    Settings.save(this@MainActivity, s.withToggle(key, !on))
                    showConfig()
                }
            }, below(6))
        }

        content.addView(sectionTitle("PERFIL DE TERMINAL (DOLs)"))
        content.addView(label("${Settings.AUTO_TAGS_HINT}. Un tag por línea: 9F02 = 000000000100; AUTO o vacío = por defecto. Los valores van en hex (9F1E/9F4E/9F16/9F1C son texto ASCII en hex: 454D5679… = EMVy…).", 11f, Pal.MUTED).pad(top = 2))
        content.addView(textArea(cfgProfileText, 7) { cfgProfileText = it }, below(8))

        content.addView(sectionTitle("AIDs PERSONALIZADOS"))
        content.addView(label("Un AID por línea: A0000000031010 = Visa. Se añaden al barrido (el ISD de GlobalPlatform sigue excluido).", 11f, Pal.MUTED))
        content.addView(textArea(cfgAidsText, 3) { cfgAidsText = it }, below(8))

        content.addView(sectionTitle("PRESETS DE CONSOLA APDU"))
        content.addView(label("NOMBRE = HEX por línea; se añaden a la barra de presets de la consola.", 11f, Pal.MUTED))
        content.addView(textArea(cfgPresetsText, 3) { cfgPresetsText = it }, below(8))

        content.addView(sectionTitle("PATRONES DE FLAGS"))
        content.addView(label("Una expresión regular por línea; se buscan ADEMÁS de las de fábrica (flag{…}, ctf{…}, …).", 11f, Pal.MUTED))
        content.addView(textArea(cfgFlagsText, 2) { cfgFlagsText = it }, below(8))

        content.addView(sectionTitle("CLAVES CA PÚBLICAS PARA ODA"))
        content.addView(label("RID ÍNDICE MÓDULO_HEX EXPONENTE [etiqueta]. Verifica el certificado del emisor (tag 90) de las tarjetas con esa RID e índice (8F).", 11f, Pal.MUTED))
        content.addView(textArea(cfgCaText, 3) { cfgCaText = it }, below(8))

        val save = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        save.addView(button("GUARDAR", true) {
            val next = Settings(
                profile = Settings.parseProfile(cfgProfileText),
                bruteForce = s.bruteForce, sweepRecords = s.sweepRecords, getDataSweep = s.getDataSweep,
                readLog = s.readLog, readCalypso = s.readCalypso, readNdef = s.readNdef,
                customAids = Settings.parseAids(cfgAidsText),
                presets = Settings.parsePresets(cfgPresetsText),
                flagPatterns = Settings.parsePatterns(cfgFlagsText),
                caKeys = Settings.parseCaKeys(cfgCaText),
            )
            Settings.save(this@MainActivity, next)
            cfgLoaded = false
            toast("Configuración guardada")
            showConfig()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        save.addView(button("RESTABLECER", false) {
            AlertDialog.Builder(this)
                .setTitle("¿Restablecer?")
                .setMessage("Vuelve a los valores de fábrica: perfil, opciones, AIDs, presets, patrones y claves CA.")
                .setNegativeButton("CANCELAR", null)
                .setPositiveButton("RESTABLECER") { _, _ ->
                    Settings.save(this@MainActivity, Settings())
                    cfgLoaded = false
                    showConfig()
                }.show()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(save, below(12))

        content.addView(sectionTitle("PROYECTO EMVY"))
        content.addView(plate {
            addView(header("PROYECTO EMVY"))
            addView(label(Store.projectDir(this@MainActivity).absolutePath, 12f, Pal.TEXT, Weight.MONO).apply { setTextIsSelectable(true) }.pad(top = 8))
            addView(label(Store.summary(this@MainActivity), 12f, Pal.MUTED, Weight.MONO).pad(top = 6))
        }, below(12))
        content.addView(button("BORRAR CAPTURAS Y SESIONES", false) {
            AlertDialog.Builder(this)
                .setTitle("¿Borrar capturas?")
                .setMessage("Se borran todas las capturas y sesiones del proyecto de la app. No se puede deshacer.")
                .setNegativeButton("CANCELAR", null)
                .setPositiveButton("BORRAR") { _, _ ->
                    Store.deleteAll(this)
                    showConfig()
                }
                .show()
        }, below(12))
        content.addView(plate {
            addView(header("ACERCA DE"))
            addView(label("EMVy Controller TPV 0.2.0 · Lab217", 13f, Pal.TEXT).pad(top = 8))
            addView(label("Lector EMV/NFC/SIM para la Clip Total 3: chip, sin contacto y banda; exploración estilo EMVy Controller (PPSE/PSE/AID, SELECT+GPO+READ RECORD, barrido de registros, GET DATA, log, TLV, CVM/AIP/ODA con claves CA propias, flags con patrones propios, consola APDU con presets y mutaciones, chip+NIP, SAM/PSAM, Calypso/TISC, NDEF Type 4, SIM/USIM vía rootd) y export CardDump/LogSession.", 12f, Pal.MUTED).pad(top = 6))
            addView(label("Puentes: agente POSIL de Lab Master en 127.0.0.1:9091 (mosaico AGENTE) y labrootd en 127.0.0.1:9092 (lab.sh rootd) para la SIM.", 12f, Pal.MUTED).pad(top = 6))
        }, below(14))
    }

    // -------------------------------------------------------------------------------------- pieces

    private fun textArea(initial: String, lines: Int, onChange: (String) -> Unit): EditText =
        EditText(this).apply {
            setTextColor(Pal.TEXT)
            setHintTextColor(Pal.FAINT)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setBackgroundColor(0)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = shape(Pal.VOID, Pal.LINE)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            minLines = lines
            maxLines = maxOf(lines + 2, 6)
            if (initial.isNotEmpty()) {
                setText(initial)
                setSelection(initial.length)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
            })
        }

    private fun editField(hintText: String, initial: String, onChange: (String) -> Unit): EditText =
        EditText(this).apply {
            setTextColor(Pal.TEXT)
            setHintTextColor(Pal.FAINT)
            hint = hintText
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setBackgroundColor(0)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = shape(Pal.VOID, Pal.LINE)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            if (initial.isNotEmpty()) {
                setText(initial)
                setSelection(initial.length)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
            })
        }

    private fun typeface(weight: Weight): Typeface = when (weight) {
        Weight.REGULAR -> resources.getFont(R.font.chakra_petch_regular)
        Weight.SEMIBOLD -> resources.getFont(R.font.chakra_petch_semibold)
        Weight.BOLD -> resources.getFont(R.font.chakra_petch_bold)
        Weight.MONO -> Typeface.MONOSPACE
    }

    private fun shape(fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 0f
        setColor(fill)
        setStroke(dp(1), stroke)
    }

    private fun label(value: String, size: Float, color: Int, weight: Weight = Weight.REGULAR, spacing: Float = 0f): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = typeface(weight)
            if (spacing > 0f) letterSpacing = spacing
            setLineSpacing(0f, 1.15f)
        }

    private fun button(title: String, filled: Boolean, action: () -> Unit): TextView =
        label(title, 14f, if (filled) Pal.VOID else Pal.TEXT, Weight.BOLD, 0.1f).apply {
            background = if (filled) shape(Pal.ACCENT, Pal.ACCENT) else shape(Pal.PANEL, Pal.LINE)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(14), dp(10), dp(14))
            isClickable = true
            setOnClickListener { action() }
        }

    private fun header(title: String, color: Int = Pal.MUTED, count: String? = null): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(label("// $title", 10f, color, Weight.MONO, 0.12f))
        addView(View(context).apply { setBackgroundColor(Pal.LINE) },
            LinearLayout.LayoutParams(0, dp(1), 1f).apply { marginStart = dp(8); marginEnd = if (count != null) dp(8) else 0 })
        if (count != null) addView(label(count, 10f, Pal.MUTED, Weight.MONO))
    }

    private fun plate(accent: Int = Pal.LINE, build: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(Pal.PANEL, accent)
            setPadding(dp(14), dp(12), dp(14), dp(14))
            build()
        }

    private fun field(name: String, value: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(name.uppercase(), 10f, Pal.FAINT, Weight.SEMIBOLD, 0.12f).pad(top = 10))
        addView(label(value, 14f, Pal.TEXT, if (looksMonospace(value)) Weight.MONO else Weight.REGULAR).apply {
            setTextIsSelectable(true)
        }.pad(top = 3))
    }

    private fun looksMonospace(value: String): Boolean =
        value.length >= 8 && value.all { it.isDigit() || it in 'A'..'F' || it == ' ' || it == '\n' || it == '·' || it == '.' }

    private fun note(text: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(View(context).apply { setBackgroundColor(Pal.ACCENT) },
            LinearLayout.LayoutParams(dp(2), LinearLayout.LayoutParams.MATCH_PARENT))
        addView(label(text, 12f, Pal.MUTED).apply { setPadding(dp(10), dp(2), 0, dp(2)) })
    }

    private fun backLink(where: String, go: () -> Unit): TextView = label("‹ $where", 12f, Pal.ACCENT, Weight.MONO, 0.08f).apply {
        setPadding(0, dp(4), dp(24), dp(14))
        isClickable = true
        setOnClickListener { go() }
    }

    private fun TextView.pad(top: Int) = apply { setPadding(paddingLeft, dp(top), paddingRight, paddingBottom) }

    private fun below(space: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(space) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (screen) {
            "home" -> super.onBackPressed()
            "pin" -> shown?.let { showCard(it, shownSaved, null) } ?: showHome()
            else -> showHome()
        }
    }
}
