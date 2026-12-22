package cc.lab217.emvy

/**
 * Offline Data Authentication inventory and issuer-certificate recovery (RSA), ported from
 * EMVy's `emvy/core/oda.py`. Complete SDA/DDA verification needs the scheme's CA public key; the
 * inventory and weak-key heuristics work without it.
 */
object Oda {
    /** ODA tags (EMV Book 2/3) and their role. */
    val ODA_TAGS: Map<String, String> = linkedMapOf(
        "8F" to "Índice de CA pública",
        "90" to "Certificado de clave pública del emisor",
        "92" to "Resto de clave pública del emisor",
        "9F32" to "Exponente de clave pública del emisor",
        "9F46" to "Certificado de clave pública del ICC",
        "9F47" to "Exponente de clave pública del ICC",
        "9F48" to "Resto de clave pública del ICC",
        "93" to "Signed Static Application Data (SSAD)",
        "9F4A" to "SDA Tag List",
        "9F4B" to "Signed Dynamic Application Data (SDAD)",
    )

    class Report(
        val methodsSupported: List<String>,
        val present: Map<String, String>,
        val missingForSda: List<String>,
        val sdaReady: Boolean,
        val ddaReady: Boolean,
        val caIndex: String?,
        val caKeyBits: Int?,
        val issuerKeyBits: Int?,
        val notes: List<String>,
    )

    private fun bits(v: ByteArray?): Int? = if (v != null && v.isNotEmpty()) v.size * 8 else null

    fun report(tlvs: List<Tlv>): Report {
        val find = { tag: String -> tlvs.firstNotNullOfOrNull { it.find(tag) }?.value }
        val aip = find("82") ?: ByteArray(0)
        val methods = ArrayList<String>()
        if (aip.isNotEmpty()) {
            val b = aip[0].toInt() and 0xFF
            if (b and 0x40 != 0) methods.add("SDA")
            if (b and 0x20 != 0) methods.add("DDA")
            if (b and 0x01 != 0) methods.add("CDA")
        }
        val present = LinkedHashMap<String, String>()
        for ((tag, name) in ODA_TAGS) if (find(tag) != null) present[tag] = name

        val sdaNeeded = listOf("8F", "90", "9F32", "93")
        val missingSda = sdaNeeded.filter { it !in present }
        val sdaReady = missingSda.isEmpty()
        val ddaReady = listOf("8F", "90", "9F32", "9F46", "9F47").all { it in present }
        val caBits = bits(find("90"))
        val issuerBits = bits(find("9F46"))
        val notes = ArrayList<String>()
        for ((label, b) in listOf(
            "clave de CA (por cert emisor)" to caBits,
            "clave del emisor (por cert ICC)" to issuerBits,
        )) {
            if (b != null) {
                if (b < 1024) notes.add("$label: ~$b bits → DÉBIL (rota; esquemas exigen ≥1408)")
                else if (b < 1408) notes.add("$label: ~$b bits → obsoleta/mínima")
            }
        }
        if ("SDA" in methods && !ddaReady) {
            notes.add("Solo SDA (sin DDA/CDA): los datos estáticos son clonables/replayables")
        }
        return Report(
            methodsSupported = methods,
            present = present,
            missingForSda = missingSda,
            sdaReady = sdaReady,
            ddaReady = ddaReady,
            caIndex = find("8F")?.let { Hex.of(it) },
            caKeyBits = caBits,
            issuerKeyBits = issuerBits,
            notes = notes,
        )
    }

    class IssuerPublicKey(
        val headerOk: Boolean, val trailerOk: Boolean, val formatOk: Boolean, val hashOk: Boolean,
        val issuerId: String, val expiry: String, val serial: String,
        val modulus: ByteArray, val exponent: ByteArray,
    ) {
        val valid: Boolean get() = headerOk && trailerOk && formatOk && hashOk
        val keyBits: Int get() = modulus.size * 8
    }

    /**
     * Recovers and validates the issuer public key from certificate (tag 90) with the CA public
     * key (modulus, exponent) — EMV Book 2 §6.3. Returns null when the inputs are not usable.
     */
    fun recoverIssuerPk(
        cert90: ByteArray, exp9F32: ByteArray, caModulus: ByteArray, caExponent: Int,
        rem92: ByteArray = ByteArray(0),
    ): IssuerPublicKey? {
        val nCa = caModulus.size
        if (cert90.isEmpty() || cert90.size != nCa) return null
        val c = java.math.BigInteger(1, cert90)
        val m = java.math.BigInteger(1, caModulus)
        val recovered = c.modPow(java.math.BigInteger.valueOf(caExponent.toLong()), m).toByteArray()
        // left-pad to the CA modulus length (BigInteger drops leading zeros)
        val full = if (recovered.size < nCa) ByteArray(nCa - recovered.size) + recovered else recovered
            .copyOfRange(maxOf(0, recovered.size - nCa), recovered.size)
        val headerOk = (full[0].toInt() and 0xFF) == 0x6A
        val trailerOk = (full[nCa - 1].toInt() and 0xFF) == 0xBC
        val formatOk = (full[1].toInt() and 0xFF) == 0x02
        val issuerId = Hex.of(full.copyOfRange(2, 6))
        val expiry = Hex.of(full.copyOfRange(6, 8))
        val serial = Hex.of(full.copyOfRange(8, 11))
        val nI = full[13].toInt() and 0xFF
        val leftmost = full.copyOfRange(15, nCa - 21)
        val modulus = if (nI <= leftmost.size) leftmost.copyOfRange(0, nI)
        else leftmost + rem92.copyOfRange(0, minOf(rem92.size, nI - leftmost.size))
        val hashInput = full.copyOfRange(1, nCa - 21) + rem92 + exp9F32
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(hashInput)
        val hashOk = digest.contentEquals(full.copyOfRange(nCa - 21, nCa - 1))
        return IssuerPublicKey(headerOk, trailerOk, formatOk, hashOk, issuerId, expiry, serial, modulus, exp9F32)
    }

    /**
     * Verifies the issuer public key certificate (tags 90 / 9F32 / 92) against a CA public key
     * chosen by RID + index (EMV Book 2 §6.3). Returns a Spanish report line (or null if the card
     * carries no issuer certificate).
     */
    fun verifyIssuerCert(tlvs: List<Tlv>, rid: String, caKeys: List<Settings.CaKey>): String? {
        fun find(tag: String): ByteArray? = tlvs.firstNotNullOfOrNull { it.find(tag) }?.value
        val cert = find("90") ?: return null
        val idx = find("8F")?.let { Hex.of(it) } ?: return "Certificado de emisor presente sin índice de CA (8F)"
        val expB = find("9F32") ?: return "Certificado de emisor presente sin exponente (9F32)"
        val key = caKeys.firstOrNull { it.rid.equals(rid, ignoreCase = true) && it.index.equals(idx, ignoreCase = true) }
            ?: return "Certificado del emisor presente (índice $idx) pero no hay clave CA $rid/$idx en CONFIGURACIÓN"
        val caMod = Hex.bytesOrNull(key.modulusHex) ?: return "La clave CA $rid/$idx tiene un módulo inválido"
        val pk = recoverIssuerPk(cert, expB, caMod, key.exponent, find("92") ?: ByteArray(0))
            ?: return "Certificado del emisor no recuperable con la clave CA $rid/$idx (tamaño no coincide)"
        return buildString {
            append(if (pk.valid) "Certificado del emisor VÁLIDO" else "Certificado del emisor INVÁLIDO")
            append(" (cabecera ${pk.headerOk}, formato ${pk.formatOk}, hash ${pk.hashOk}, cola ${pk.trailerOk})\n")
            append("emisor ${pk.issuerId} · caducidad ${pk.expiry} · serie ${pk.serial} · clave del emisor ~${pk.keyBits} bits")
        }
    }
}
