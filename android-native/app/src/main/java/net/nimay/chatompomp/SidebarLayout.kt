package net.nimay.chatompomp

/**
 * The four drawer layouts on Android (Settings → Layout). Same ids as the
 * desktop app so the two clients talk about the same thing, and the same key in
 * SharedPreferences so an upgrade keeps the choice.
 */
enum class SidebarLayout(val id: String) {
    KLASSISK("klassisk"),
    LISTE("liste"),
    PROSJEKT("prosjekt"),
    ARBEIDSBENK("arbeidsbenk");

    fun title(en: Boolean): String = when (this) {
        KLASSISK -> if (en) "Classic" else "Klassisk"
        LISTE -> if (en) "Calm list" else "Rolig liste"
        PROSJEKT -> if (en) "Projects first" else "Prosjekt først"
        ARBEIDSBENK -> if (en) "Workbench" else "Arbeidsbenk"
    }

    fun hint(en: Boolean): String = when (this) {
        KLASSISK -> if (en) "Projects, chats and tools the way they have always been."
        else "Prosjekter, samtaler og verktøy slik de alltid har vært."
        LISTE -> if (en) "One list by time; the project is a filter on top."
        else "Én liste etter tid; prosjektet er et filter øverst."
        PROSJEKT -> if (en) "The project is the entry point and unfolds with its chats."
        else "Prosjektet er inngangen og folder seg ut med sine samtaler."
        ARBEIDSBENK -> if (en) "Command field, pinned projects and the PC status at the bottom."
        else "Kommandofelt, festede prosjekter og PC-status nederst."
    }

    companion object {
        fun from(id: String?): SidebarLayout =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: KLASSISK
    }
}
