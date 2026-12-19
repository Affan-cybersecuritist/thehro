package app.thehro.core

/** Who Thehro treats as a known person. Scammers say "save my number as SBI Officer", so a contact is trusted only once it is a week old. */
object ContactTrust {
    const val NEW_CONTACT_MS = 7L * 24 * 60 * 60_000

    /**
     * chosen: the user picked this person in Settings or marked their message "Not a scam".
     * saved: the sender is in the address book (or WhatsApp shows a verified name instead of a number).
     * firstSeen: when Thehro first saw them in the address book; 0 = already there when Thehro was set up, null = not in it (a verified business name).
     */
    fun trusted(chosen: Boolean, saved: Boolean, firstSeen: Long?, trustAllContacts: Boolean, now: Long): Boolean =
        chosen || (trustAllContacts && saved && !isNew(firstSeen, now))

    fun isNew(firstSeen: Long?, now: Long) = firstSeen != null && now - firstSeen < NEW_CONTACT_MS
}
