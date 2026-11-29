package cz.pnote

class CheckItem(var text: String, var checked: Boolean)

/**
 * Kontrolní seznam se ukládá jako text, řádek = položka:
 * "[ ] mléko" / "[x] chleba". Záloha i sdílení tak zůstanou čitelné.
 */
object Checklist {

    fun parse(body: String): MutableList<CheckItem> =
        body.lines().filter { it.isNotBlank() }.map { line ->
            when {
                line.startsWith("[x] ", ignoreCase = true) -> CheckItem(line.substring(4), true)
                line.startsWith("[ ] ") -> CheckItem(line.substring(4), false)
                else -> CheckItem(line, false)
            }
        }.toMutableList()

    fun serialize(items: List<CheckItem>): String =
        items.filter { it.text.isNotBlank() }
            .joinToString("\n") { (if (it.checked) "[x] " else "[ ] ") + it.text.trim() }

    /** Z běžného textu: každý neprázdný řádek je položka. */
    fun fromText(text: String): MutableList<CheckItem> =
        text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
            when {
                line.startsWith("✓ ") || line.startsWith("☑ ") -> CheckItem(line.substring(2).trim(), true)
                line.startsWith("☐ ") || line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") ->
                    CheckItem(line.substring(2).trim(), false)
                else -> CheckItem(line, false)
            }
        }.toMutableList()

    /** Zpět na text: hotové položky dostanou ✓. */
    fun toText(items: List<CheckItem>): String =
        items.filter { it.text.isNotBlank() }
            .joinToString("\n") { (if (it.checked) "✓ " else "") + it.text.trim() }

    fun share(body: String): String =
        parse(body).joinToString("\n") { (if (it.checked) "☑ " else "☐ ") + it.text.trim() }

    fun preview(body: String, max: Int = 5): String {
        val items = parse(body)
        val open = items.filter { !it.checked }
        val done = items.size - open.size
        val lines = open.take(max).map { "☐ " + it.text.trim() }.toMutableList()
        if (open.size > max) lines.add("… a " + Fmt.items(open.size - max) + " navíc")
        if (done > 0) lines.add("✓ hotovo: $done")
        return lines.joinToString("\n")
    }

    fun counts(body: String): Pair<Int, Int> {
        val items = parse(body)
        return items.size to items.count { it.checked }
    }
}
