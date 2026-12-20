package cc.iwakura.knownfc

/** The Rust core (apps/knownfc/core): knowNFC's decoders, shared with the desktop app. */
object Core {
    init {
        System.loadLibrary("knownfc_core")
    }

    /**
     * Reads a knowNFC backup (or an nfcprobe FeliCa dump) and returns JSON:
     * `{"title", "complete", "sections": [{"title", "rows": [[label, value]]}]}` or `{"error"}`.
     */
    external fun describeBackup(path: String): String
}
