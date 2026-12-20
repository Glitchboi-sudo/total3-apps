package cc.iwakura.knownfc

/** The Rust core (apps/knownfc/core): knowNFC's decoders, shared with the desktop app. */
object Core {
    init {
        System.loadLibrary("knownfc_core")
    }

    /** The card as the core reaches it: one command APDU in, the answer with its status word out. */
    fun interface Transceiver {
        /** `null` when the card stays silent. The core zeroes the returned array after copying it. */
        fun transceive(command: ByteArray): ByteArray?
    }

    /**
     * Reads a knowNFC backup (or an nfcprobe FeliCa dump) and returns JSON:
     * `{"title", "complete", "sections": [{"title", "rows": [[label, value]]}]}` or `{"error"}`.
     */
    external fun describeBackup(path: String): String

    /**
     * Reads the contactless card the reader selected, saves the capture in [backupDir] and
     * returns the same JSON as [describeBackup] plus `"saved"` (path) or `"save_error"`.
     * Card numbers are truncated before anything is returned or saved. [sak] is -1 when unknown.
     */
    external fun readContactless(
        type: Int, uid: ByteArray, atqa: ByteArray?, sak: Int, ats: ByteArray?,
        transceiver: Transceiver, backupDir: String,
    ): String

    /** As [readContactless], for the chip in the contact slot, already powered. */
    external fun readContact(atr: ByteArray, transceiver: Transceiver, backupDir: String): String
}
