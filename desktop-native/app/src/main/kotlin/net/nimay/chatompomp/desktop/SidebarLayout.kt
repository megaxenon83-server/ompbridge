package net.nimay.chatompomp.desktop

/**
 * The four sidebar layouts a user can pick under Settings → Layout. The choice
 * is remembered in settings.json, so it survives restarts and upgrades.
 */
enum class SidebarLayout(val id: String) {
    KLASSISK("klassisk"),
    LISTE("liste"),
    PROSJEKT("prosjekt"),
    ARBEIDSBENK("arbeidsbenk");

    fun title(lang: AppLang): String {
        val en = lang == AppLang.EN
        return when (this) {
            KLASSISK -> if (en) "Classic" else "Klassisk"
            LISTE -> if (en) "Calm list" else "Rolig liste"
            PROSJEKT -> if (en) "Projects first" else "Prosjekt først"
            ARBEIDSBENK -> if (en) "Workbench" else "Arbeidsbenk"
        }
    }

    fun hint(lang: AppLang): String {
        val en = lang == AppLang.EN
        return when (this) {
            KLASSISK -> if (en) "Projects, chats and tools the way they have always been." else "Prosjekter, samtaler og verktøy slik de alltid har vært."
            LISTE -> if (en) "One list by time; the project is a filter on top." else "Én liste etter tid; prosjektet er et filter øverst."
            PROSJEKT -> if (en) "The project is the entry point and unfolds with its chats." else "Prosjektet er inngangen og folder seg ut med sine samtaler."
            ARBEIDSBENK -> if (en) "Command field, pinned projects and bridge status at the bottom." else "Kommandofelt, festede prosjekter og bridge-status nederst."
        }
    }

    companion object {
        fun from(id: String?): SidebarLayout =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: KLASSISK
    }
}
